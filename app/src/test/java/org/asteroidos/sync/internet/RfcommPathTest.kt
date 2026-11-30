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

import android.Manifest
import android.app.Application
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.Context
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
import org.robolectric.shadows.ShadowBluetoothServerSocket
import org.robolectric.shadows.ShadowBluetoothSocket
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class,
    shadows = [RfcommPathTest.Device::class, RfcommPathTest.Server::class, RfcommPathTest.Socket::class])
class RfcommPathTest {
    @Implements(BluetoothDevice::class)
    class Device : ShadowBluetoothDevice() {
        @Implementation
        override fun getType(): Int = typeError?.let { throw it } ?: BluetoothDevice.DEVICE_TYPE_DUAL
    }

    /** Accepts what the test has put there, or throws it */
    @Implements(BluetoothServerSocket::class)
    class Server : ShadowBluetoothServerSocket() {
        @Volatile var closed = false

        init {
            servers.add(this)
        }

        @Implementation
        override fun accept(timeout: Int): BluetoothSocket = when (val next = next.take()) {
            is Exception -> throw next
            else -> next as BluetoothSocket
        }

        @Implementation
        override fun close() {
            closed = true
            next.add(IOException("closed"))
        }
    }

    @Implements(BluetoothSocket::class)
    class Socket : ShadowBluetoothSocket() {
        var remote: () -> BluetoothDevice = { throw SecurityException("not allowed any more") }
        var streamError: IOException? = null
        @Volatile var closed = false

        @Implementation
        fun getRemoteDevice(): BluetoothDevice = remote()

        @Implementation
        override fun getInputStream(): InputStream = streamError?.let { throw it } ?: InputStream.nullInputStream()

        @Implementation
        override fun close() {
            closed = true
        }
    }

    private val app = RuntimeEnvironment.getApplication()
    private val uncaught = LinkedBlockingQueue<Throwable>()
    private val before = Thread.getDefaultUncaughtExceptionHandler()
    private val accepted = LinkedBlockingQueue<Transport>()
    private val device = ShadowBluetoothDevice.newInstance("00:00:00:00:00:01")
    private val path = RfcommPath(app, device, app.getSharedPreferences("test", Context.MODE_PRIVATE))

    @Before
    fun start() {
        servers.clear()
        next.clear()
        typeError = null
        Thread.setDefaultUncaughtExceptionHandler { _, e -> uncaught.add(e) }
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        shadowOf(device).setBondState(BluetoothDevice.BOND_BONDED)
    }

    @After
    fun stop() {
        path.close()
        Thread.setDefaultUncaughtExceptionHandler(before)
    }

    private fun socket(prepare: Socket.() -> Unit): Socket {
        val socket = Shadow.newInstanceOf(BluetoothSocket::class.java)
        return Shadow.extract<Socket>(socket).apply(prepare).also { next.add(socket) }
    }

    /** Refused, so nobody is going to close it */
    @Test
    fun notAllowedAnyMore() {
        typeError = SecurityException("not allowed any more")
        assertFalse(path.open { accepted.add(it) })
        assertEquals(1, servers.size)
        assertTrue(servers[0].closed)
        assertTrue(uncaught.isEmpty())
    }

    /** One that breaks at once is not the end for the next one */
    @Test
    fun brokenOnes() {
        assertTrue(path.open { accepted.add(it) })
        val broken = socket {
            remote = { device }
            streamError = IOException("gone")
        }
        val odd = socket { }
        socket { remote = { device } }
        assertNotNull(accepted.poll(5, TimeUnit.SECONDS))
        assertTrue(broken.closed)
        assertTrue(odd.closed)
        assertTrue(uncaught.isEmpty())
        path.close()
        assertTrue(servers[0].closed)
    }

    @Test
    fun strangers() {
        assertTrue(path.open { accepted.add(it) })
        val stranger = socket { remote = { ShadowBluetoothDevice.newInstance("00:00:00:00:00:02") } }
        val watch = socket { remote = { device } }
        assertNotNull(accepted.poll(5, TimeUnit.SECONDS))
        assertTrue(stranger.closed)
        assertFalse(watch.closed)
        assertTrue(accepted.isEmpty())
    }

    /** The end of the server, however it says so */
    @Test
    fun serverThrows() {
        val error = IllegalStateException("turned off")
        assertTrue(path.open { accepted.add(it) })
        next.add(error)
        assertEquals(null, uncaught.poll(1, TimeUnit.SECONDS))
    }

    companion object {
        private val servers = CopyOnWriteArrayList<Server>()
        private val next = LinkedBlockingQueue<Any>()
        @Volatile private var typeError: SecurityException? = null
    }
}
