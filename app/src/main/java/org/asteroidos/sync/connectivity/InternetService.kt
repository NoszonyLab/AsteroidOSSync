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

package org.asteroidos.sync.connectivity

import android.Manifest
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import androidx.core.content.ContextCompat
import org.asteroidos.sync.asteroid.IAsteroidDevice
import org.asteroidos.sync.connectivity.IConnectivityService.Direction
import org.asteroidos.sync.internet.AddressPolicy
import org.asteroidos.sync.internet.BluetoothTransport
import org.asteroidos.sync.internet.InternetProxy
import org.asteroidos.sync.internet.MeteredUse
import org.asteroidos.sync.internet.PhoneUplink
import org.asteroidos.sync.internet.RfcommPath
import org.asteroidos.sync.utils.AsteroidUUIDS
import java.io.IOException
import java.util.UUID
import kotlin.math.min

/**
 * Lets the watch use the phone's internet connection. The watch tells over GATT
 * which L2CAP channel it listens on; the channel is opened next to GATT on the
 * connection that the device already has and stays open while that lasts.
 * Nothing is sent over it unless the watch wants something.
 */
class InternetService(private val ctx: Context, private val device: IAsteroidDevice) :
    IConnectivityService, SharedPreferences.OnSharedPreferenceChangeListener {
    private val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val use = MeteredUse(prefs)
    private val handler = Handler(Looper.getMainLooper())
    private val retry = Runnable { connect() }
    private val power = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
    private val wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AsteroidOSSync:internet")

    // Main thread only
    private var psm = 0
    private var retryMs = RETRY_MIN_MS
    private var link: Link? = null
    private var testReceiver: TestReceiver? = null

    private val isEnabled: Boolean
        get() = isSupported() && prefs.getBoolean(PREF_ENABLED, PREF_ENABLED_DEFAULT)

    init {
        prefs.registerOnSharedPreferenceChangeListener(this)
        wakeLock.setReferenceCounted(false)
        device.registerCallback(AsteroidUUIDS.INTERNET_PSM_CHAR) { data -> handler.post { setPsm(data) } }
    }

    override fun sync() {
        // also called while the connection is being set up, when nothing may be read yet
        if (!isEnabled || device.bluetoothDevice == null) return
        if (testReceiver == null) {
            val receiver = TestReceiver()
            testReceiver = receiver
            ContextCompat.registerReceiver(ctx, receiver, IntentFilter(TEST_INTENT), Manifest.permission.DUMP, handler,
                ContextCompat.RECEIVER_EXPORTED)
        }
        device.read(AsteroidUUIDS.INTERNET_PSM_CHAR) { data -> handler.post { setPsm(data) } }
    }

    override fun unsync() {
        psm = 0
        stop()
        testReceiver?.let { ctx.unregisterReceiver(it) }
        testReceiver = null
    }

    override fun onSharedPreferenceChanged(prefs: SharedPreferences?, key: String?) {
        if (key != PREF_ENABLED) return
        if (isEnabled) sync() else unsync()
    }

    private fun setPsm(data: ByteArray?) {
        val told = if (data != null && data.size >= 2)
            (data[0].toInt() and 255) or ((data[1].toInt() and 255) shl 8) else 0
        if (told != psm) stop()
        psm = told
        retryMs = RETRY_MIN_MS
        connect()
    }

    private fun stop() {
        handler.removeCallbacks(retry)
        link?.stop()
        link = null
    }

    private fun connect() {
        handler.removeCallbacks(retry)
        if (link != null || psm == 0 || !isEnabled) return
        val target = device.bluetoothDevice ?: return
        try {
            // The watch accepts nobody else; pairing is not the business of this service.
            if (target.bondState != BluetoothDevice.BOND_BONDED) return
        } catch (e: SecurityException) {
            Log.w(TAG, e)
            return
        }
        link = Link(target, psm).apply { start() }
    }

    private fun ended(ended: Link, cause: Throwable?) {
        if (ended !== link) return
        Log.d(TAG, "channel ended: $cause")
        link = null
        // unsync() follows if the connection is gone
        handler.postDelayed(retry, retryMs.toLong())
        retryMs = min(retryMs * 2, RETRY_MAX_MS)
    }

    private fun setActive(of: Link, active: Boolean) {
        if (of !== link && active) return
        of.active = active
        // the end of an old one can come when the new one has something to do
        if (of !== link && link?.active == true) return
        if (active) wakeLock.acquire(WAKE_MAX_MS) else if (wakeLock.isHeld) wakeLock.release()
        device.requestHighPriority(active && !of.fast)
    }

    private fun setFast(of: Link, fast: Boolean) {
        of.fast = fast
        // the LE connection has nothing to do meanwhile
        if (of === link && of.active) device.requestHighPriority(!fast)
    }

    /** One channel, from connecting to its end */
    private inner class Link(private val target: BluetoothDevice, private val channel: Int) : InternetProxy.Listener {
        private val uplink = PhoneUplink(ctx, prefs, use)

        // main thread
        var active = false
        var fast = false

        // all under this
        private var stopped = false
        private var socket: BluetoothSocket? = null
        private var proxy: InternetProxy? = null

        fun start() = Thread({ open() }, "internet-connect").start()

        private fun open() {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
            var opened: BluetoothSocket? = null
            try {
                // "Insecure" means that Android does not start to pair. The watch
                // requires the encryption of the bond and refuses without it.
                opened = target.createInsecureL2capChannel(channel)
                synchronized(this) {
                    if (stopped) {
                        close(opened)
                        return
                    }
                    socket = opened
                }
                opened.connect()
                synchronized(this) {
                    if (stopped) return
                    uplink.start()
                    val created = try {
                        Log.d(TAG, "L2CAP MTU ${opened.maxTransmitPacketSize} out, ${opened.maxReceivePacketSize} in")
                        InternetProxy(BluetoothTransport(opened), uplink, AddressPolicy(uplink),
                            RfcommPath(ctx, target, prefs), this)
                    } catch (e: Exception) {
                        uplink.stop()
                        throw e
                    }
                    proxy = created
                    created.start()
                }
            } catch (e: IOException) {
                failed(opened, e)
            } catch (e: RuntimeException) {
                // not only what is declared: sockets of some phones throw others
                failed(opened, e)
            }
        }

        private fun failed(opened: BluetoothSocket?, e: Exception) {
            close(opened)
            handler.post { ended(this, e) }
        }

        private fun close(socket: BluetoothSocket?) {
            try {
                socket?.close()
            } catch (_: IOException) {
            }
        }

        @Synchronized
        fun stop() {
            stopped = true
            val proxy = proxy
            if (proxy != null) proxy.stop() else close(socket)
        }

        @Synchronized
        fun proxy(): InternetProxy? = proxy

        override fun onOnline() {
            Log.d(TAG, "channel open")
            handler.post { if (link === this) retryMs = RETRY_MIN_MS }
        }

        override fun onActive(active: Boolean) {
            handler.post { setActive(this, active) }
            if (!active) uplink.save()
        }

        override fun onFast(fast: Boolean) {
            Log.d(TAG, if (fast) "fast path open" else "fast path closed")
            handler.post { setFast(this, fast) }
        }

        override fun onStats(text: String) {
            Log.d(TAG, text + (if (power.isInteractive) ", screen on" else ", screen off") +
                    (if (power.isDeviceIdleMode) ", dozing" else ""))
            handler.post(device::logSignal)
        }

        override fun onEnded(cause: Throwable?) {
            uplink.save()
            uplink.stop()
            handler.post { ended(this, cause) }
        }
    }

    private inner class TestReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val proxy = link?.proxy()
            val test = intent.getStringExtra("test").toString()
            if (proxy == null) {
                Log.i(TAG, "test: no channel")
                return
            }
            if (test == "ping")
                proxy.ping { micros -> Log.i(TAG, "test: ping ${micros / 1000.0} ms") }
            else
                proxy.speed(test == "down", intent.getIntExtra("bytes", 100000)) { bytes, millis ->
                    Log.i(TAG, "test: $test $bytes bytes in $millis ms" +
                            if (millis > 0) ", ${bytes / millis} kB/s" else "")
                }
        }
    }

    override fun getCharacteristicUUIDs(): HashMap<UUID, Direction> =
        hashMapOf(AsteroidUUIDS.INTERNET_PSM_CHAR to Direction.FROM_WATCH)

    override fun getServiceUUID(): UUID = AsteroidUUIDS.INTERNET_SERVICE_UUID

    companion object {
        const val PREFS_NAME = "InternetPreference"
        const val PREF_ENABLED = "enabled"
        const val PREF_ENABLED_DEFAULT = false

        /** For adb: extras "test" (down, up, ping), "bytes". The results are logged. */
        const val TEST_INTENT = "org.asteroidos.sync.INTERNET_TEST"

        private const val TAG = "InternetService"
        private const val RETRY_MIN_MS = 2000
        private const val RETRY_MAX_MS = 15 * 60 * 1000
        private const val WAKE_MAX_MS = 10 * 60 * 1000L

        fun isSupported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
    }
}
