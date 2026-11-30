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
package org.asteroidos.sync.watchmanager.android

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.os.Handler
import android.os.Looper
import org.asteroidos.sync.asteroid.IAsteroidDevice
import org.asteroidos.sync.connectivity.IConnectivityService
import org.asteroidos.sync.connectivity.IServiceCallback
import org.asteroidos.sync.utils.AsteroidUUIDS
import org.asteroidos.sync.watchmanager.protocol.Assembler
import org.asteroidos.sync.watchmanager.protocol.Cbor
import org.asteroidos.sync.watchmanager.protocol.Message
import org.asteroidos.sync.watchmanager.protocol.Type
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WatchServiceTest {
    /** Answers HELLO and SCHEMA of the settings */
    private class Device : IAsteroidDevice {
        var ready = false
        var services = setOf(AsteroidUUIDS.SETTINGS_REQUEST_CHAR)
        val callbacks = HashMap<UUID, IServiceCallback>()
        val written = ArrayList<Pair<Int, Boolean>>()
        private val assembler = Assembler(Message.MAX_TO_WATCH) { 0 }

        override fun getConnectionState() = IAsteroidDevice.ConnectionState.STATUS_CONNECTED
        override fun getBluetoothDevice(): BluetoothDevice? =
            if (ready) BluetoothAdapter.getDefaultAdapter().getRemoteDevice("00:00:00:00:00:01") else null

        override fun send(characteristic: UUID, data: ByteArray, service: IConnectivityService) = throw IllegalStateException()
        override fun read(characteristic: UUID, callback: IServiceCallback) = throw IllegalStateException()
        override fun requestHighPriority(high: Boolean) = throw IllegalStateException()
        override fun requestHighPriority(owner: Any, high: Boolean) = Unit
        override fun getChunkSize() = 100
        override fun has(characteristic: UUID) = characteristic in services
        override fun logSignal() = Unit
        override fun registerBleService(service: IConnectivityService) = Unit
        override fun unregisterBleService(serviceUUID: UUID) = Unit
        override fun registerCallback(characteristicUUID: UUID, callback: IServiceCallback) {
            callbacks[characteristicUUID] = callback
        }

        override fun unregisterCallback(characteristicUUID: UUID) = Unit
        override fun getServiceByUUID(uuid: UUID): IConnectivityService? = null
        override fun getServices() = HashMap<UUID, IConnectivityService>()

        override fun write(characteristic: UUID, value: ByteArray, response: Boolean, done: Runnable, fail: Runnable) {
            assertEquals(AsteroidUUIDS.SETTINGS_REQUEST_CHAR, characteristic)
            Handler(Looper.getMainLooper()).post {
                done.run()
                val request = assembler.add(value) ?: return@post
                written += request.type to response
                val reply = if (request.type == Type.HELLO) mapOf("v" to 1) else mapOf("pages" to emptyList<Any>())
                Message(request.type + Type.REPLY, request.id, Cbor.encode(reply)).chunks(100)
                    .forEach { callbacks[AsteroidUUIDS.SETTINGS_RESPONSE_CHAR]!!.call(it) }
            }
        }
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    @Test
    fun aServiceIsThereWhenTheWatchHasIt() {
        val manager = WatchManager.of(RuntimeEnvironment.getApplication())
        val device = Device()
        val (settings, files) = manager.services(device)
        // Before the connection is ready nothing is written
        settings.sync()
        idle()
        assertTrue(device.written.isEmpty())
        assertFalse(manager.hasSettings.value)

        device.ready = true
        settings.sync()
        files.sync()
        idle()
        assertEquals(listOf(Type.HELLO to true, Type.SCHEMA to true), device.written)
        assertTrue(manager.hasSettings.value)
        assertFalse(manager.hasFiles.value)
        assertNotNull(manager.settings.schema.value)

        settings.unsync()
        idle()
        assertNull(manager.settings.schema.value)

        // A watch without the service
        device.services = emptySet()
        settings.sync()
        idle()
        assertFalse(manager.hasSettings.value)
    }

    @Test
    fun callsFromAnotherThreadWaitForTheMainOne() {
        val manager = WatchManager.of(RuntimeEnvironment.getApplication())
        val device = Device().also { it.ready = true }
        val settings = manager.services(device)[0]
        Thread { settings.sync() }.apply { start() }.join()
        assertTrue(device.written.isEmpty())
        idle()
        assertNotNull(manager.settings.schema.value)
        Thread { settings.unsync() }.apply { start() }.join()
        assertNotNull(manager.settings.schema.value)
        idle()
        assertNull(manager.settings.schema.value)
    }

    @Test
    fun theOldServiceDoesNotEndTheNewOne() {
        val manager = WatchManager.of(RuntimeEnvironment.getApplication())
        val old = Device().also { it.ready = true }
        val oldSettings = manager.services(old)[0]
        oldSettings.sync()
        idle()
        val new = Device().also { it.ready = true }
        manager.services(new)[0].sync()
        idle()
        oldSettings.unsync()
        idle()
        assertNotNull(manager.settings.schema.value)
    }
}
