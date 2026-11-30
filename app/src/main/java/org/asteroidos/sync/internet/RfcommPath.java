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

package org.asteroidos.sync.internet;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothServerSocket;
import android.bluetooth.BluetoothSocket;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.PowerManager;
import android.util.Log;

import java.io.IOException;
import java.lang.reflect.Field;
import java.util.UUID;

/**
 * An RFCOMM service that exists while the watch is expected to connect.
 *
 * It asks for no security of its own, so that Android pairs with nobody because
 * of it. The watch insists on the encryption of the bond when it connects, and
 * proves with a token from the LE connection that it is the watch.
 */
public class RfcommPath implements FastPath {
    /** Off: LE only */
    public static final String PREF_FAST = "classic";
    public static final boolean PREF_FAST_DEFAULT = true;
    public static final UUID SERVICE = UUID.fromString("00004002-0000-0000-0000-00A57E401D05");

    private static final String TAG = "RfcommPath";
    private static final String NAME = "AsteroidOS internet";

    private final BluetoothDevice mDevice;
    private final SharedPreferences mPrefs;
    private final PowerManager mPower;
    private BluetoothServerSocket mServer;

    public RfcommPath(Context ctx, BluetoothDevice device, SharedPreferences prefs) {
        mDevice = device;
        mPrefs = prefs;
        mPower = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
    }

    @Override
    public boolean isAllowed() {
        return mPrefs.getBoolean(PREF_FAST, PREF_FAST_DEFAULT);
    }

    @Override
    public boolean isPowerSaving() {
        return mPower.isPowerSaveMode();
    }

    @Override
    public synchronized boolean open(Listener listener) {
        close();
        try {
            if (mDevice.getBondState() != BluetoothDevice.BOND_BONDED) return false;
            BluetoothServerSocket server =
                    BluetoothAdapter.getDefaultAdapter().listenUsingInsecureRfcommWithServiceRecord(NAME, SERVICE);
            mServer = server;
            Log.d(TAG, "waiting on channel " + channel() + " for device of type " + mDevice.getType());
            new Thread(() -> accept(server, listener), "internet-rfcomm").start();
            return true;
        } catch (IOException | SecurityException e) {
            Log.w(TAG, e);
            return false;
        }
    }

    private void accept(BluetoothServerSocket server, Listener listener) {
        try {
            while (true) {
                BluetoothSocket socket = server.accept();
                if (socket.getRemoteDevice().getAddress().equals(mDevice.getAddress()))
                    listener.onAccepted(new BluetoothTransport(socket));
                else
                    socket.close();
            }
        } catch (IOException ignored) {
            // closed
        }
    }

    /** Android knows, but has no public way to ask. What it calls unsupported use is open to all apps. */
    @Override
    public synchronized int channel() {
        try {
            Field socket = BluetoothServerSocket.class.getDeclaredField("mSocket");
            Field port = BluetoothSocket.class.getDeclaredField("mPort");
            socket.setAccessible(true);
            port.setAccessible(true);
            int channel = port.getInt(socket.get(mServer));
            return channel >= 1 && channel <= 30 ? channel : 0;
        } catch (ReflectiveOperationException | RuntimeException e) {
            Log.d(TAG, "channel not known, the watch looks it up: " + e);
            return 0;
        }
    }

    @Override
    public synchronized void close() {
        if (mServer == null) return;
        try {
            mServer.close();
        } catch (IOException ignored) {
        }
        mServer = null;
    }
}
