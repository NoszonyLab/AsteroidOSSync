/*
 * AsteroidOSSync
 * Copyright (c) 2026 AsteroidOS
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

package org.asteroidos.sync.connectivity;

import android.Manifest;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Log;


import androidx.core.content.ContextCompat;

import org.asteroidos.sync.asteroid.IAsteroidDevice;
import org.asteroidos.sync.internet.AddressPolicy;
import org.asteroidos.sync.internet.InternetProxy;
import org.asteroidos.sync.internet.BluetoothTransport;
import org.asteroidos.sync.internet.PhoneUplink;
import org.asteroidos.sync.internet.RfcommPath;
import org.asteroidos.sync.utils.AsteroidUUIDS;

import java.io.IOException;
import java.util.HashMap;
import java.util.UUID;

/**
 * Lets the watch use the phone's internet connection. The watch tells over GATT
 * which L2CAP channel it listens on; the channel is opened next to GATT on the
 * connection that the device already has and stays open while that lasts.
 * Nothing is sent over it unless the watch wants something.
 */
public class InternetService implements IConnectivityService, SharedPreferences.OnSharedPreferenceChangeListener {
    public static final String PREFS_NAME = "InternetPreference";
    public static final String PREF_ENABLED = "enabled";
    public static final boolean PREF_ENABLED_DEFAULT = false;
    /** For adb: extras "test" (down, up, ping), "bytes". The results are logged. */
    public static final String TEST_INTENT = "org.asteroidos.sync.INTERNET_TEST";

    private static final String TAG = "InternetService";
    private static final int RETRY_MIN_MS = 2000;
    private static final int RETRY_MAX_MS = 15 * 60 * 1000;
    private static final int WAKE_MAX_MS = 10 * 60 * 1000;

    private final Context mCtx;
    private final IAsteroidDevice mDevice;
    private final SharedPreferences mPrefs;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final Runnable mRetry = this::connect;
    private final PowerManager mPower;
    private final PowerManager.WakeLock mWakeLock;

    // Main thread only
    private int mPsm;
    private int mRetryMs = RETRY_MIN_MS;
    private Link mLink;
    private TestReceiver mTestReceiver;

    public InternetService(Context ctx, IAsteroidDevice device) {
        mCtx = ctx;
        mDevice = device;
        mPrefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        mPrefs.registerOnSharedPreferenceChangeListener(this);
        mPower = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
        mWakeLock = mPower.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AsteroidOSSync:internet");
        mWakeLock.setReferenceCounted(false);
        device.registerCallback(AsteroidUUIDS.INTERNET_PSM_CHAR, data -> mHandler.post(() -> setPsm(data)));
    }

    public static boolean isSupported() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q;
    }

    private boolean isEnabled() {
        return isSupported() && mPrefs.getBoolean(PREF_ENABLED, PREF_ENABLED_DEFAULT);
    }

    @Override
    public void sync() {
        // also called while the connection is being set up, when nothing may be read yet
        if (!isEnabled() || mDevice.getBluetoothDevice() == null) return;
        if (mTestReceiver == null) {
            mTestReceiver = new TestReceiver();
            ContextCompat.registerReceiver(mCtx, mTestReceiver, new IntentFilter(TEST_INTENT),
                    Manifest.permission.DUMP, mHandler, ContextCompat.RECEIVER_EXPORTED);
        }
        mDevice.read(AsteroidUUIDS.INTERNET_PSM_CHAR, data -> mHandler.post(() -> setPsm(data)));
    }

    @Override
    public void unsync() {
        mPsm = 0;
        stop();
        if (mTestReceiver != null) {
            mCtx.unregisterReceiver(mTestReceiver);
            mTestReceiver = null;
        }
    }

    @Override
    public void onSharedPreferenceChanged(SharedPreferences prefs, String key) {
        if (!PREF_ENABLED.equals(key)) return;
        if (isEnabled()) sync();
        else unsync();
    }

    private void setPsm(byte[] data) {
        int psm = data != null && data.length >= 2 ? (data[0] & 255) | (data[1] & 255) << 8 : 0;
        if (psm != mPsm) stop();
        mPsm = psm;
        mRetryMs = RETRY_MIN_MS;
        connect();
    }

    private void stop() {
        mHandler.removeCallbacks(mRetry);
        if (mLink != null) {
            mLink.stop();
            mLink = null;
        }
    }

    private void connect() {
        mHandler.removeCallbacks(mRetry);
        if (mLink != null || mPsm == 0 || !isEnabled()) return;
        BluetoothDevice device = mDevice.getBluetoothDevice();
        if (device == null) return;
        try {
            // The watch accepts nobody else; pairing is not the business of this service.
            if (device.getBondState() != BluetoothDevice.BOND_BONDED) return;
        } catch (SecurityException e) {
            Log.w(TAG, e);
            return;
        }
        mLink = new Link(device, mPsm);
        mLink.start();
    }

    private void ended(Link link, Throwable cause) {
        if (link != mLink) return;
        Log.d(TAG, "channel ended: " + cause);
        mLink = null;
        // unsync() follows if the connection is gone
        mHandler.postDelayed(mRetry, mRetryMs);
        mRetryMs = Math.min(mRetryMs * 2, RETRY_MAX_MS);
    }

    private void setActive(Link link, boolean active) {
        if (link != mLink && active) return;
        if (active) mWakeLock.acquire(WAKE_MAX_MS);
        else if (mWakeLock.isHeld()) mWakeLock.release();
        link.active = active;
        mDevice.requestHighPriority(active && !link.fast);
    }

    private void setFast(Link link, boolean fast) {
        link.fast = fast;
        // the LE connection has nothing to do meanwhile
        if (link == mLink && link.active) mDevice.requestHighPriority(!fast);
    }

    /** One channel, from connecting to its end */
    private final class Link implements InternetProxy.Listener {
        private final BluetoothDevice mTarget;
        private final int mChannel;
        private final PhoneUplink mUplink = new PhoneUplink(mCtx, mPrefs);
        // main thread
        boolean active;
        boolean fast;
        // both under this
        private boolean mStopped;
        private BluetoothSocket mSocket;
        private InternetProxy mProxy;

        Link(BluetoothDevice target, int psm) {
            mTarget = target;
            mChannel = psm;
        }

        void start() {
            new Thread(this::open, "internet-connect").start();
        }

        private void open() {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return;
            BluetoothSocket socket = null;
            try {
                // "Insecure" means that Android does not start to pair. The watch
                // requires the encryption of the bond and refuses without it.
                socket = mTarget.createInsecureL2capChannel(mChannel);
                synchronized (this) {
                    if (mStopped) return;
                    mSocket = socket;
                }
                socket.connect();
                synchronized (this) {
                    if (mStopped) return;
                    mUplink.start();
                    mProxy = new InternetProxy(new BluetoothTransport(socket), mUplink, new AddressPolicy(mUplink),
                            new RfcommPath(mCtx, mTarget, mPrefs), this);
                    Log.d(TAG, "L2CAP MTU " + socket.getMaxTransmitPacketSize() + " out, "
                            + socket.getMaxReceivePacketSize() + " in");
                    mProxy.start();
                }
            } catch (IOException | SecurityException | IllegalArgumentException e) {
                close(socket);
                mHandler.post(() -> ended(this, e));
            }
        }

        private void close(BluetoothSocket socket) {
            try {
                if (socket != null) socket.close();
            } catch (IOException ignored) {
            }
        }

        void stop() {
            synchronized (this) {
                mStopped = true;
                if (mProxy != null) mProxy.stop();
                else close(mSocket);
            }
        }

        synchronized InternetProxy proxy() {
            return mProxy;
        }

        @Override
        public void onOnline() {
            Log.d(TAG, "channel open");
            mHandler.post(() -> {
                if (mLink == this) mRetryMs = RETRY_MIN_MS;
            });
        }

        @Override
        public void onActive(boolean active) {
            mHandler.post(() -> setActive(this, active));
            if (!active) mUplink.save();
        }

        @Override
        public void onFast(boolean fast) {
            Log.d(TAG, fast ? "fast path open" : "fast path closed");
            mHandler.post(() -> setFast(this, fast));
        }

        @Override
        public void onStats(String text) {
            Log.d(TAG, text + (mPower.isInteractive() ? ", screen on" : ", screen off")
                    + (mPower.isDeviceIdleMode() ? ", dozing" : ""));
            mHandler.post(mDevice::logSignal);
        }

        @Override
        public void onEnded(Throwable cause) {
            mUplink.save();
            mUplink.stop();
            mHandler.post(() -> ended(this, cause));
        }
    }

    private final class TestReceiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context context, Intent intent) {
            InternetProxy proxy = mLink != null ? mLink.proxy() : null;
            String test = String.valueOf(intent.getStringExtra("test"));
            if (proxy == null) {
                Log.i(TAG, "test: no channel");
                return;
            }
            if (test.equals("ping"))
                proxy.ping(micros -> Log.i(TAG, "test: ping " + micros / 1000.0 + " ms"));
            else
                proxy.speed(test.equals("down"), intent.getIntExtra("bytes", 100000), (bytes, millis) ->
                        Log.i(TAG, "test: " + test + " " + bytes + " bytes in " + millis + " ms"
                                + (millis > 0 ? ", " + bytes / millis + " kB/s" : "")));
        }
    }

    @Override
    public HashMap<UUID, Direction> getCharacteristicUUIDs() {
        HashMap<UUID, Direction> chars = new HashMap<>();
        chars.put(AsteroidUUIDS.INTERNET_PSM_CHAR, Direction.FROM_WATCH);
        return chars;
    }

    @Override
    public UUID getServiceUUID() {
        return AsteroidUUIDS.INTERNET_SERVICE_UUID;
    }
}
