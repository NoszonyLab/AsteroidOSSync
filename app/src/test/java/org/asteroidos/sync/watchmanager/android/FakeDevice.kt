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
import java.util.UUID

/** A watch that answers what it is asked for at once */
class FakeDevice(var schema: Map<String, Any?> = mapOf("pages" to emptyList<Any>())) : IAsteroidDevice {
    var ready = false
    var services = setOf(AsteroidUUIDS.SETTINGS_REQUEST_CHAR)
    val written = ArrayList<Pair<Int, Boolean>>()
    private val callbacks = HashMap<UUID, IServiceCallback>()
    private val assemblers = HashMap<UUID, Assembler>()

    private fun items(prefix: String) = mapOf("items" to List(60) { mapOf("id" to "$prefix$it", "label" to "$prefix $it") }, "more" to false)

    private fun reply(type: Int, body: Map<String, Any?>): Map<String, Any?> = when (type) {
        Type.HELLO -> mapOf("v" to 1, "max_package" to 1000, "max_wallpaper" to 1000, "free" to 1000)
        Type.SCHEMA -> schema
        Type.ITEMS -> items(body["list"] as String)
        Type.LIST -> mapOf("packages" to List(40) { mapOf("name" to "app%02d".format(it), "version" to "1", "title" to "App $it", "size" to 1, "removable" to true) }, "more" to false)
        Type.SET -> mapOf("key" to body["key"], "value" to body["value"])
        else -> emptyMap()
    }

    override fun write(characteristic: UUID, value: ByteArray, response: Boolean, done: Runnable, fail: Runnable) {
        Handler(Looper.getMainLooper()).post {
            done.run()
            val request = assemblers.getOrPut(characteristic) { Assembler(Message.MAX_TO_WATCH) { 0 } }.add(value) ?: return@post
            written += request.type to response
            val to = if (characteristic == AsteroidUUIDS.FILES_REQUEST_CHAR) AsteroidUUIDS.FILES_RESPONSE_CHAR else AsteroidUUIDS.SETTINGS_RESPONSE_CHAR
            Message(request.type + Type.REPLY, request.id, Cbor.encode(reply(request.type, Cbor.decode(request.body)))).chunks(100)
                .forEach { callbacks[to]!!.call(it) }
        }
    }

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
}
