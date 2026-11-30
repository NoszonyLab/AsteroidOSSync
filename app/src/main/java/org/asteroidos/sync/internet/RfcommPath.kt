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

package org.asteroidos.sync.internet

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.SharedPreferences
import android.os.PowerManager
import android.util.Log
import java.io.IOException
import java.util.UUID

/**
 * An RFCOMM service that exists while the watch is expected to connect.
 *
 * It asks for no security of its own, so that Android pairs with nobody because
 * of it. The watch insists on the encryption of the bond when it connects, and
 * proves with a token from the LE connection that it is the watch.
 */
class RfcommPath(ctx: Context, private val device: BluetoothDevice, private val prefs: SharedPreferences) : FastPath {
    private val power = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
    private var server: BluetoothServerSocket? = null

    override val isAllowed: Boolean
        get() = prefs.getBoolean(PREF_FAST, PREF_FAST_DEFAULT)

    override val isPowerSaving: Boolean
        get() = power.isPowerSaveMode

    @Synchronized
    override fun open(listener: FastPath.Listener): Boolean {
        close()
        try {
            if (device.bondState != BluetoothDevice.BOND_BONDED) return false
            val opened = BluetoothAdapter.getDefaultAdapter().listenUsingInsecureRfcommWithServiceRecord(NAME, SERVICE)
            server = opened
            Log.d(TAG, "waiting on channel ${channel()} for device of type ${device.type}")
            Thread({ accept(opened, listener) }, "internet-rfcomm").start()
            return true
        } catch (e: IOException) {
            Log.w(TAG, e)
        } catch (e: SecurityException) {
            Log.w(TAG, e)
        }
        close()
        return false
    }

    private fun accept(server: BluetoothServerSocket, listener: FastPath.Listener) {
        while (true) {
            val socket = try {
                server.accept()
            } catch (_: IOException) {
                return // closed
            } catch (e: RuntimeException) {
                Log.w(TAG, e)
                return
            }
            try {
                if (socket.remoteDevice.address == device.address) listener.onAccepted(BluetoothTransport(socket))
                else socket.close()
            } catch (e: IOException) {
                broken(socket, e)
            } catch (e: RuntimeException) {
                broken(socket, e)
            }
        }
    }

    /** The next one may be better */
    private fun broken(socket: BluetoothSocket, e: Exception) {
        Log.w(TAG, e)
        try {
            socket.close()
        } catch (_: IOException) {
        }
    }

    /** Android knows, but has no public way to ask. What it calls unsupported use is open to all apps. */
    @Synchronized
    override fun channel(): Int {
        try {
            val socket = BluetoothServerSocket::class.java.getDeclaredField("mSocket")
            val port = BluetoothSocket::class.java.getDeclaredField("mPort")
            socket.isAccessible = true
            port.isAccessible = true
            val channel = port.getInt(socket.get(server))
            return if (channel in 1..30) channel else 0
        } catch (e: ReflectiveOperationException) {
            return unknown(e)
        } catch (e: RuntimeException) {
            return unknown(e)
        }
    }

    private fun unknown(e: Exception): Int {
        Log.d(TAG, "channel not known, the watch looks it up: $e")
        return 0
    }

    @Synchronized
    override fun close() {
        try {
            server?.close()
        } catch (_: IOException) {
        }
        server = null
    }

    companion object {
        /** Off: LE only */
        const val PREF_FAST = "classic"
        const val PREF_FAST_DEFAULT = true

        val SERVICE: UUID = UUID.fromString("00004002-0000-0000-0000-00A57E401D05")

        private const val TAG = "RfcommPath"
        private const val NAME = "AsteroidOS internet"
    }
}
