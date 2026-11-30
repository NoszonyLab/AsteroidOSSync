/*
 * AsteroidOSSync
 * Copyright (c) 2023 AsteroidOS
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */

package org.asteroidos.sync.asteroid;

import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattService;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.asteroidos.sync.connectivity.IConnectivityService;
import org.asteroidos.sync.connectivity.IServiceCallback;
import org.asteroidos.sync.services.SynchronizationService;
import org.asteroidos.sync.utils.AsteroidUUIDS;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import no.nordicsemi.android.ble.BleManager;
import no.nordicsemi.android.ble.ConnectionPriorityRequest;
import no.nordicsemi.android.ble.PhyRequest;
import no.nordicsemi.android.ble.data.Data;
import no.nordicsemi.android.ble.data.DataSplitter;

public class AsteroidBleManager extends BleManager {
    // Android's BluetoothGatt.writeCharacteristic() rejects any value longer
    // than the maximum GATT attribute length (512 bytes) since Android 13,
    // throwing IllegalArgumentException. The default MTU-based splitter chunks
    // at MTU - 3 bytes, which is 514 when the system negotiates the maximum MTU
    // of 517 (as on the Pixel 8), exceeding the limit and crashing the app on
    // the first long notification. Cap each chunk at 512 bytes regardless of
    // the negotiated MTU. The watch reassembles the message from the chunks, so
    // a smaller chunk size has no effect other than splitting into more writes.
    private static final int MAX_ATTRIBUTE_LENGTH = 512;

    // Request the largest ATT_MTU the BLE spec allows (517 bytes) at connection
    // time. A bigger MTU means fewer, larger GATT writes and notifications, so
    // syncs (notifications, screenshots, weather) transfer faster. This is only
    // safe because CAPPED_SPLITTER above clamps every write to the 512-byte
    // attribute limit no matter what MTU the system negotiates; the peer always
    // falls back to a smaller MTU if it can't support the maximum.
    private static final int GATT_MAX_MTU = 517;

    private static final DataSplitter CAPPED_SPLITTER = (message, index, maxLength) -> {
        final int size = Math.min(maxLength, MAX_ATTRIBUTE_LENGTH);
        final int offset = index * size;
        if (offset >= message.length)
            return null;
        final int length = Math.min(size, message.length - offset);
        final byte[] chunk = new byte[length];
        System.arraycopy(message, offset, chunk, 0, length);
        return chunk;
    };

    /** 15 ms in units of 1.25 ms */
    private static final int MAX_SHORT_INTERVAL = 12;
    private static final int PRIORITY_AGAIN_MS = 2500;
    private static final int PRIORITY_TRIES = 3;

    public static final String TAG = AsteroidBleManager.class.toString();
    @Nullable
    public BluetoothGattCharacteristic batteryCharacteristic;
    final SynchronizationService mSynchronizationService;
    final ArrayList<BluetoothGattService> mGattServices;
    public final HashMap<UUID, IServiceCallback> recvCallbacks;
    public HashMap<UUID, BluetoothGattCharacteristic> sendingCharacteristics;
    private final HashMap<UUID, BluetoothGattCharacteristic> mReceivingCharacteristics;
    private boolean mIs2M;
    private boolean mIsShort;
    private int mPriorityTries;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final Runnable mPriorityAgain = this::askHighPriority;

    public AsteroidBleManager(@NonNull final Context context, SynchronizationService syncService) {
        super(context);
        mSynchronizationService = syncService;
        mGattServices = new ArrayList<>();
        recvCallbacks = new HashMap<>();
        mReceivingCharacteristics = new HashMap<>();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            setConnectionParametersListener((device, interval, latency, timeout) -> {
                Log.d(TAG, "connection interval " + interval * 1.25 + " ms, latency " + latency + ", timeout "
                        + timeout * 10 + " ms");
                mIsShort = interval <= MAX_SHORT_INTERVAL && latency == 0;
            });
    }

    public final void send(UUID characteristic, byte[] data) {
        if (sendingCharacteristics == null)
            return;
        BluetoothGattCharacteristic gattCharacteristic = sendingCharacteristics.get(characteristic);
        if (gattCharacteristic == null) {
            Log.w(TAG, "No writable characteristic for " + characteristic + "; dropping write");
            return;
        }
        writeCharacteristic(gattCharacteristic, data, gattCharacteristic.getWriteType()).split(CAPPED_SPLITTER).enqueue();
    }

    public final void write(UUID characteristic, byte[] value, boolean response, Runnable done, Runnable fail) {
        BluetoothGattCharacteristic c = sendingCharacteristics == null ? null : sendingCharacteristics.get(characteristic);
        if (c == null) {
            fail.run();
            return;
        }
        writeCharacteristic(c, value, response ? BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                : BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE)
                .done(device -> done.run())
                .fail((device, status) -> fail.run())
                .invalid(fail::run)
                .enqueue();
    }

    public final int getChunkSize() {
        return Math.min(getMtu() - 3, MAX_ATTRIBUTE_LENGTH);
    }

    public final boolean has(UUID characteristic) {
        return sendingCharacteristics != null && sendingCharacteristics.containsKey(characteristic);
    }

    public final void read(UUID characteristic, IServiceCallback callback) {
        BluetoothGattCharacteristic c = mReceivingCharacteristics.get(characteristic);
        if (c != null)
            readCharacteristic(c).with((device, data) -> callback.call(data.getValue())).enqueue();
    }

    /** Also the 2M PHY, which the watch's controller may not have been asked for before */
    public final void requestHighPriority(boolean high) {
        mHandler.removeCallbacks(mPriorityAgain);
        mPriorityTries = 0;
        if (high)
            askHighPriority();
        else
            requestConnectionPriority(ConnectionPriorityRequest.CONNECTION_PRIORITY_BALANCED).enqueue();
        if (high && !mIs2M)
            setPreferredPhy(PhyRequest.PHY_LE_2M_MASK, PhyRequest.PHY_LE_2M_MASK, PhyRequest.PHY_OPTION_NO_PREFERRED)
                    .with((device, txPhy, rxPhy) -> {
                        mIs2M = txPhy == PhyRequest.PHY_LE_2M_MASK && rxPhy == PhyRequest.PHY_LE_2M_MASK;
                        Log.d(TAG, "PHY " + txPhy + "/" + rxPhy + " (1: 1M, 2: 2M)");
                    })
                    .fail((device, status) -> Log.d(TAG, "PHY not changed: " + status))
                    .enqueue();
    }

    /** Phones grant it, take it back, or put a latency into it: look whether it is true */
    private void askHighPriority() {
        if (!isReady() || (mPriorityTries > 0 && mIsShort)) return;
        if (mPriorityTries >= PRIORITY_TRIES) {
            Log.w(TAG, "no short connection interval without latency");
            return;
        }
        mPriorityTries++;
        requestConnectionPriority(ConnectionPriorityRequest.CONNECTION_PRIORITY_HIGH)
                .fail((device, status) -> Log.w(TAG, "high priority refused: " + status)).enqueue();
        mHandler.postDelayed(mPriorityAgain, PRIORITY_AGAIN_MS);
    }

    public final void logSignal() {
        readRssi().with((device, rssi) -> Log.d(TAG, "RSSI " + rssi)).enqueue();
        readPhy().with((device, txPhy, rxPhy) -> Log.d(TAG, "PHY " + txPhy + "/" + rxPhy + " (1: 1M, 2: 2M)")).enqueue();
    }

    @NonNull
    @Override
    protected final BleManagerGattCallback getGattCallback() {
        return new AsteroidBleManagerGattCallback() {
            @Override
            protected void onServicesInvalidated() {
                mSynchronizationService.unsyncServices();
                batteryCharacteristic = null;
                mGattServices.clear();
                mReceivingCharacteristics.clear();
                if (sendingCharacteristics != null)
                    sendingCharacteristics.clear();
                mIs2M = mIsShort = false;
                mHandler.removeCallbacks(mPriorityAgain);
            }
        };
    }

    public final void abort() {
        cancelQueue();
    }

    public final void setBatteryLevel(Data data) {
        BatteryLevelEvent batteryLevelEvent = new BatteryLevelEvent();
        batteryLevelEvent.battery = Objects.requireNonNull(data.getByte(0)).intValue();
        mSynchronizationService.handleUpdateBatteryPercentage(batteryLevelEvent);
    }

    public static class BatteryLevelEvent {
        public int battery = 0;
    }

    public final void readCharacteristics() {
        readCharacteristic(batteryCharacteristic).with(((device, data) -> setBatteryLevel(data))).enqueue();
    }

    private abstract class AsteroidBleManagerGattCallback extends BleManagerGattCallback {

        /* It is a constraint of the Bluetooth library that it is required to initialize
          the characteristics in the isRequiredServiceSupported() function. */
        @Override
        public final boolean isRequiredServiceSupported(@NonNull final BluetoothGatt gatt) {
            final BluetoothGattService batteryService = gatt.getService(AsteroidUUIDS.BATTERY_SERVICE_UUID);


            boolean notify = false;
            if (batteryService != null) {
                batteryCharacteristic = batteryService.getCharacteristic(AsteroidUUIDS.BATTERY_UUID);

                if (batteryCharacteristic != null) {
                    final int properties = batteryCharacteristic.getProperties();
                    notify = (properties & BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0;
                }
            }
            if (sendingCharacteristics == null)
                sendingCharacteristics = new HashMap<>();

            for (IConnectivityService service : mSynchronizationService.getServices().values()) {
                BluetoothGattService bluetoothGattService = gatt.getService(service.getServiceUUID());
                // A flaky reconnect can return a partial GATT table. Skipping a
                // missing service avoids a NullPointerException here that would
                // abort the whole connection and trap us in a retry loop.
                if (bluetoothGattService == null) {
                    Log.w(TAG, "Service not exposed by watch, skipping: " + service.getServiceUUID());
                    continue;
                }
                List<UUID> sendUuids = new ArrayList<>();
                service.getCharacteristicUUIDs().forEach((uuid, direction) -> {
                    if (direction == IConnectivityService.Direction.TO_WATCH)
                        sendUuids.add(uuid);
                    else
                        mReceivingCharacteristics.put(uuid, bluetoothGattService.getCharacteristic(uuid));
                });
                Log.d(TAG, "UUID " + sendUuids);

                for (UUID uuid : sendUuids) {
                    BluetoothGattCharacteristic characteristic = bluetoothGattService.getCharacteristic(uuid);
                    if (characteristic != null)
                        sendingCharacteristics.put(uuid, characteristic);
                }
                recvCallbacks.forEach((characteristic, callback) -> {
                    BluetoothGattCharacteristic characteristic1 = bluetoothGattService.getCharacteristic(characteristic);
                    if (characteristic1 == null)
                        return;
                    removeNotificationCallback(characteristic1);
                    setNotificationCallback(characteristic1).with((device, data) -> callback.call(data.getValue()));
                    enableNotifications(characteristic1).enqueue();
                });
            }

            return (batteryCharacteristic != null && notify);
        }

        @Override
        protected final void initialize() {
            beginAtomicRequestQueue()
                    .add(requestMtu(GATT_MAX_MTU)
                            .with((device, mtu) -> log(Log.INFO, "MTU set to " + mtu))
                            .fail((device, status) -> log(Log.WARN, "Requested MTU not supported: " + status)))
                    .done(device -> log(Log.INFO, "Target initialized"))
                    .fail((device, status) -> Log.e("Init", device.getAddress() + " not initialized with error: " + status))
                    .enqueue();

            setNotificationCallback(batteryCharacteristic).with(((device, data) -> setBatteryLevel(data)));
            // Do not call readCharacteristic(batteryCharacteristic) here.
            // Otherwise, on Android 12 and later, the BLE bond to the watch
            // is lost, and communication no longer works. Arguably, reading
            // and writing should not be done in initialize(), since it is
            // part of the BLE manager's connect() request. Instead, do those
            // IO operations _after_ that request finishes (-> read the
            // characteristic in the SynchronizationService class, which is
            // where the BLE manager's connect() function is called).
            enableNotifications(batteryCharacteristic).enqueue();

            // Let all services know that we are connected.
            try {
                mSynchronizationService.syncServices();
            } catch (Exception e) {
                e.printStackTrace();
            }
        }
    }
}