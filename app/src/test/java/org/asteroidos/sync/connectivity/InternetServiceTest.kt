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
import android.app.Application
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Looper
import org.asteroidos.sync.asteroid.IAsteroidDevice
import org.asteroidos.sync.internet.DNS
import org.asteroidos.sync.internet.Watch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowBluetoothDevice
import org.robolectric.shadows.ShadowBluetoothSocket
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowNetworkCapabilities
import org.robolectric.shadows.ShadowPowerManager
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.lang.reflect.Proxy
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, shadows = [InternetServiceTest.Device::class, InternetServiceTest.Socket::class])
class InternetServiceTest {
    /** The sockets in the order in which they are made */
    @Implements(BluetoothDevice::class)
    class Device : ShadowBluetoothDevice() {
        @Implementation
        override fun createInsecureL2capChannel(psm: Int): BluetoothSocket {
            val socket = Shadow.newInstanceOf(BluetoothSocket::class.java)
            val shadow = Shadow.extract<Socket>(socket)
            sockets.add(shadow)
            onSocket(shadow)
            return socket
        }
    }

    @Implements(BluetoothSocket::class)
    class Socket : ShadowBluetoothSocket() {
        val toPhone = PipedOutputStream()
        private val input = PipedInputStream(toPhone, 1 shl 16)
        @Volatile var connectError: RuntimeException? = null
        @Volatile var streamError: IOException? = null
        @Volatile var closed = false
        var hold: CountDownLatch? = null

        @Implementation
        override fun connect() {
            connectError?.let { throw it }
        }

        @Implementation
        override fun getInputStream(): InputStream = streamError?.let { throw it } ?: input

        @Implementation
        override fun getOutputStream(): OutputStream = OutputStream.nullOutputStream()

        @Implementation
        fun getMaxTransmitPacketSize() = 1024

        @Implementation
        fun getMaxReceivePacketSize() = 1024

        @Implementation
        override fun close() {
            hold?.await(10, TimeUnit.SECONDS)
            closed = true
            toPhone.close()
        }
    }

    private val app = RuntimeEnvironment.getApplication()
    private val connectivity = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val priority = CopyOnWriteArrayList<Boolean>()
    private val uncaught = CopyOnWriteArrayList<Throwable>()
    private val before = Thread.getDefaultUncaughtExceptionHandler()
    private lateinit var told: IServiceCallback
    private lateinit var service: InternetService

    private val watch = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(IAsteroidDevice::class.java)) { _, method, args ->
        when (method.name) {
            "getBluetoothDevice" -> ShadowBluetoothDevice.newInstance("00:00:00:00:00:01").also {
                shadowOf(it).setBondState(BluetoothDevice.BOND_BONDED)
            }
            "registerCallback" -> null.also { told = args[1] as IServiceCallback }
            "requestHighPriority" -> null.also { priority.add(args.last() as Boolean) }
            else -> null
        }
    } as IAsteroidDevice

    @Before
    fun start() {
        sockets.clear()
        onSocket = {}
        Thread.setDefaultUncaughtExceptionHandler { _, e -> uncaught.add(e) }
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        app.getSharedPreferences(InternetService.PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(InternetService.PREF_ENABLED, true).commit()
        service = InternetService(app, watch)
    }

    @After
    fun stop() {
        for (s in sockets) s.hold?.countDown()
        service.unsync()
        until { sockets.all { it.closed } }
        Thread.setDefaultUncaughtExceptionHandler(before)
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    /** With the clock of the main thread running, if something is to come later */
    private fun until(millis: Long = 0, what: () -> Boolean) {
        val end = System.nanoTime() + 5_000_000_000L
        while (true) {
            shadowOf(Looper.getMainLooper()).idleFor(millis, TimeUnit.MILLISECONDS)
            if (what()) return
            if (System.nanoTime() > end) throw TimeoutException("${sockets.size} sockets, ${callbacks().size} callbacks, $uncaught")
            Thread.sleep(10)
        }
    }

    /** The watch listens on this channel */
    private fun psm(psm: Int) {
        told.call(byteArrayOf(psm.toByte(), 0))
        idle()
    }

    private fun callbacks() = shadowOf(connectivity).networkCallbacks

    /** The watch's side of a channel */
    private inner class Link(private val socket: Socket) {
        private val records = Watch()

        init {
            records.hello(65536, 32)
            send()
        }

        fun send() = synchronized(socket) {
            socket.toPhone.write(records.record())
            socket.toPhone.flush()
        }

        /** Something that counts as traffic */
        fun ask(size: Int = 30) {
            records.frame(DNS, 1, *ByteArray(size))
            send()
        }
    }

    private fun isAwake() = ShadowPowerManager.getLatestWakeLock().isHeld

    /** What could not be begun leaves nothing behind */
    @Test
    fun noProxy() {
        onSocket = { it.streamError = IOException("gone") }
        psm(1)
        until { sockets.size == 1 && sockets[0].closed }
        until { callbacks().isEmpty() }
        // and it is tried again
        onSocket = {}
        until(500) { sockets.size == 2 && callbacks().size == 1 }
    }

    @Test
    fun stoppedBeforeTheSocketIsKnown() {
        val made = CountDownLatch(1)
        val go = CountDownLatch(1)
        onSocket = {
            made.countDown()
            go.await(5, TimeUnit.SECONDS)
        }
        psm(1)
        assertTrue(made.await(5, TimeUnit.SECONDS))
        service.unsync()
        go.countDown()
        until { sockets[0].closed }
    }

    @Test
    fun anythingThrown() {
        onSocket = { it.connectError = NullPointerException("a socket of some phones") }
        psm(1)
        until { sockets.size == 1 && (sockets[0].closed || uncaught.isNotEmpty()) }
        assertEquals(emptyList<Throwable>(), uncaught)
        onSocket = {}
        until(500) { sockets.size == 2 && callbacks().size == 1 }
    }

    /** The end of the old link comes when the new one already transfers something */
    @Test
    fun lateEnd() {
        val hold = CountDownLatch(1)
        onSocket = { if (sockets.size == 1) it.hold = hold }
        psm(1)
        until { callbacks().size == 1 }
        Link(sockets[0]).ask()
        until { isAwake() }
        psm(2)
        until { sockets.size == 2 && callbacks().size == 2 }
        Link(sockets[1]).ask()
        until { priority.size == 2 }
        hold.countDown()
        until { callbacks().size == 1 }
        idle()
        assertTrue(isAwake())
        assertEquals(listOf(true, true), priority)
        // the last one lets go
        psm(0)
        until { callbacks().isEmpty() }
        idle()
        assertFalse(isAwake())
        assertFalse(priority.last())
    }

    /** Nothing is transferred by the new link, so the old one lets go */
    @Test
    fun lateEndOfTheOnlyOne() {
        val hold = CountDownLatch(1)
        onSocket = { if (sockets.size == 1) it.hold = hold }
        psm(1)
        until { callbacks().size == 1 }
        Link(sockets[0]).ask()
        until { isAwake() }
        psm(2)
        until { callbacks().size == 2 }
        hold.countDown()
        until { callbacks().size == 1 && !isAwake() }
        assertEquals(listOf(true, false), priority)
    }

    private fun metered() = callbacks().forEach {
        it.onCapabilitiesChanged(ShadowNetwork.newInstance(1), ShadowNetworkCapabilities.newInstance().apply {
            shadowOf(this).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            shadowOf(this).removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        })
    }

    /** What both links have used is counted, although the old one ends after the new one has begun */
    @Test
    fun counts() {
        val prefs = app.getSharedPreferences(InternetService.PREFS_NAME, Context.MODE_PRIVATE)
        val hold = CountDownLatch(1)
        onSocket = { if (sockets.size == 1) it.hold = hold }
        psm(1)
        until { callbacks().size == 1 }
        metered()
        Link(sockets[0]).ask(1000)
        until { priority.size == 1 }
        psm(2)
        until { callbacks().size == 2 }
        metered()
        hold.countDown()
        until { prefs.getLong("meteredUsed", 0) >= 1000 }
        Link(sockets[1]).ask(500)
        until { priority.lastOrNull() == true && priority.size >= 3 }
        psm(0)
        until { callbacks().isEmpty() }
        assertEquals(1500, prefs.getLong("meteredUsed", 0))
    }

    companion object {
        private val sockets = CopyOnWriteArrayList<Socket>()
        @Volatile private var onSocket: (Socket) -> Unit = {}
    }
}
