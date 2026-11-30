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
import android.os.Looper
import org.asteroidos.sync.asteroid.IAsteroidDevice
import org.junit.After
import org.junit.Assert.assertEquals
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
            closed = true
            toPhone.close()
        }
    }

    private val app = RuntimeEnvironment.getApplication()
    private val connectivity = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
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

    companion object {
        private val sockets = CopyOnWriteArrayList<Socket>()
        @Volatile private var onSocket: (Socket) -> Unit = {}
    }
}
