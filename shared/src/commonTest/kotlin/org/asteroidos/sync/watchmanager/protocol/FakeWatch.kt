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
@file:OptIn(ExperimentalCoroutinesApi::class)

package org.asteroidos.sync.watchmanager.protocol

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import java.security.MessageDigest

/** The queue of the BLE manager and the air: one value after the other */
class FakeRadio(private val scope: TestScope) {
    private class Entry(val name: String, val deliver: () -> Unit, val done: CompletableDeferred<Unit>)

    private val queue = Channel<Entry>(Channel.UNLIMITED)
    private val waiting = ArrayList<String>()
    val sent = ArrayList<String>()
    var most = 0
    var msPerValue = 6L

    init {
        scope.backgroundScope.launch {
            for (entry in queue) {
                delay(msPerValue)
                waiting.remove(entry.name)
                sent += entry.name
                entry.deliver()
                entry.done.complete(Unit)
            }
        }
    }

    /** How many values of this name wait before one that is put in now */
    fun ahead(name: String) = waiting.count { it == name }

    suspend fun write(name: String, deliver: () -> Unit) {
        val done = CompletableDeferred<Unit>()
        waiting += name
        most = maxOf(most, ahead("data"))
        queue.send(Entry(name, deliver, done))
        done.await()
    }
}

/** What both services of the watch have in common */
abstract class FakeService(protected val scope: TestScope, val radio: FakeRadio) {
    /** From the phone, after [connect] */
    var client: WatchClient? = null
    var mtu = 517
    var greeted = false
    var open = 0
    var mostOpen = 0
    val requests = ArrayList<Pair<Int, Map<String, Any?>>>()
    var loseNotification: (ByteArray) -> Boolean = { false }
    var latencyMs = 20L

    /** The next request of this type is carried out and its reply lost */
    var loseReplyOf = -1

    /** Answers never */
    var deaf = false
    private var assembler = Assembler(Message.MAX_TO_WATCH) { scope.currentTime }
    private val notifications = Channel<Pair<WatchClient, ByteArray>>(Channel.UNLIMITED)

    init {
        scope.backgroundScope.launch {
            for ((to, chunk) in notifications) {
                delay(1)
                if (to === client && !loseNotification(chunk)) to.received(chunk)
            }
        }
    }

    fun connect(): WatchClient {
        val link = object : Link {
            private var mine: WatchClient? = null
            private fun connected() = client != null && (mine ?: client.also { mine = it }) === client
            override val chunkSize get() = Message.chunkSize(mtu)

            override suspend fun writeRequest(value: ByteArray) {
                if (!connected()) throw LinkException("not connected")
                check(value.size <= chunkSize)
                radio.write("request") { if (connected()) take(value) }
            }

            override suspend fun writeData(value: ByteArray) {
                if (!connected()) throw LinkException("not connected")
                check(value.size <= chunkSize)
                radio.write("data") { if (connected()) data(value) }
            }
        }
        assembler = Assembler(Message.MAX_TO_WATCH) { scope.currentTime }
        greeted = false
        open = 0
        return WatchClient(scope.backgroundScope, link) { scope.currentTime }.also { client = it }
    }

    open fun disconnect() {
        client?.close()
        client = null
        greeted = false
    }

    /** The connection stays, the state of the process is gone */
    open fun restart() {
        greeted = false
        open = 0
        assembler.reset()
    }

    fun event(type: Int, body: Map<String, Any?>) {
        if (greeted) notify(type, 0, body)
    }

    private fun notify(type: Int, id: Int, body: Map<String, Any?>) {
        val to = client ?: return
        Message(type, id, Cbor.encode(body)).chunks(Message.chunkSize(mtu)).forEach { notifications.trySend(to to it) }
    }

    private fun take(value: ByteArray) {
        val message = assembler.add(value) ?: return
        val body = Cbor.decode(message.body)
        requests += message.type to body
        if (deaf) return
        if (message.type == Type.HELLO) {
            open = 0
            greeted = true
        }
        val to = client
        if (++open > WatchClient.MAX_OPEN) {
            open--
            notify(Type.ERROR, message.id, mapOf("code" to "busy"))
            return
        }
        mostOpen = maxOf(mostOpen, open)
        val (type, reply) = try {
            if (!greeted) throw WatchException("hello")
            message.type + Type.REPLY to handle(message.type, body)
        } catch (e: WatchException) {
            Type.ERROR to mapOf("code" to e.code) + e.body
        }
        if (loseReplyOf == message.type) {
            loseReplyOf = -1
            open--
            return
        }
        scope.backgroundScope.launch {
            delay(latencyMs)
            if (to === client) {
                open = maxOf(0, open - 1)
                notify(type, message.id, reply)
            }
        }
    }

    protected abstract fun handle(type: Int, body: Map<String, Any?>): Map<String, Any?>

    protected open fun data(value: ByteArray) = Unit
}

class FakeFiles(scope: TestScope, radio: FakeRadio) : FakeService(scope, radio) {
    private class Partial(val kind: String, val size: Long, val sha256: ByteArray, var data: ByteArray = ByteArray(0)) {
        fun matches(body: Map<String, Any?>) =
            kind == body["kind"] && size == body["size"] && sha256.contentEquals(body["sha256"] as ByteArray)
    }

    val connections = MutableStateFlow<FilesClient?>(null)
    var window = 16384
    var ack = 4096
    var loseData: (Long) -> Boolean = { false }
    var corrupt = false
    var begins = 0
    var dataValues = 0
    val screen = listOf(450, 450)
    var freeSpace: Any = 1000000
    var job: Map<String, Any?>? = null
    var result: Map<String, Any?>? = null
    var packages = List(3) { mapOf("name" to "asteroid-$it", "version" to "1", "title" to "App $it", "size" to 1000, "removable" to true) }
    val saved = ArrayList<ByteArray>()
    val done = HashMap<String, Map<String, Any?>>()
    private var partial: Partial? = null
    private var transfer = 0L
    private var lastTransfer = 0L
    private var gapAt = -1L
    private var gapTime = 0L
    private var belowTime = -10_000L
    private var ackedAt = 0L

    val received get() = partial?.data?.size ?: 0

    suspend fun connectFiles(): FilesClient {
        val files = FilesClient(connect())
        files.start()
        connections.value = files
        return files
    }

    override fun disconnect() {
        super.disconnect()
        connections.value = null
    }

    override fun restart() {
        super.restart()
        transfer = 0
    }

    override fun handle(type: Int, body: Map<String, Any?>): Map<String, Any?> = when (type) {
        Type.HELLO -> mapOf(
            "v" to 1, "max_package" to (64 shl 20), "max_wallpaper" to (8 shl 20), "free" to freeSpace, "arch" to listOf("all"), "screen" to screen,
        ) + listOfNotNull(job?.let { "job" to it }, result?.let { "result" to it })
        Type.BEGIN -> begin(body)
        Type.STATUS -> {
            running(body)
            mapOf("transfer" to transfer, "offset" to received)
        }
        Type.END -> end(body)
        Type.ABORT -> {
            if (body["transfer"] == transfer) {
                partial = null
                transfer = 0
            }
            emptyMap()
        }
        Type.LIST -> {
            val rest = packages.filter { (it["name"] as String) > (body["after"] as? String ?: "") }
            mapOf("packages" to rest.take(2), "more" to (rest.size > 2))
        }
        Type.INSTALL, Type.REMOVE -> {
            job?.let { throw WatchException("busy", mapOf("job" to it)) }
            job = mapOf("job" to 7, "op" to if (type == Type.INSTALL) "install" else "remove", "name" to "asteroid-ride")
            result = null
            mapOf("job" to 7)
        }
        Type.RESULT_ACK -> {
            if (result?.get("job") == (body["job"] as Long).toInt()) result = null
            emptyMap()
        }
        else -> throw WatchException("unknown_type")
    }

    fun finish(ok: Boolean) {
        result = job!! + mapOf("ok" to ok) + if (ok) emptyMap() else mapOf("error" to mapOf("code" to "opkg", "exit" to 255, "log" to "x"))
        job = null
        event(Type.RESULT, result!!)
    }

    private fun running(body: Map<String, Any?>) = partial.takeIf { transfer != 0L && body["transfer"] == transfer } ?: throw WatchException("not_found")

    private fun begin(body: Map<String, Any?>): Map<String, Any?> {
        begins++
        check((body["name"] as String).toByteArray().size <= 128)
        val file = partial?.takeIf { it.matches(body) }
            ?: Partial(body["kind"] as String, body["size"] as Long, body["sha256"] as ByteArray).also { partial = it }
        if (file.sha256.hex() in done && file.data.isEmpty()) file.data = ByteArray(file.size.toInt())
        transfer = ++lastTransfer
        gapAt = -1
        ackedAt = file.data.size.toLong()
        return mapOf("transfer" to transfer, "offset" to file.data.size, "window" to window, "ack" to ack)
    }

    private fun end(body: Map<String, Any?>): Map<String, Any?> {
        val file = running(body)
        done[file.sha256.hex()]?.let { return it }
        if (file.data.size < file.size) throw WatchException("incomplete", mapOf("offset" to file.data.size))
        if (!MessageDigest.getInstance("SHA-256").digest(file.data).contentEquals(file.sha256)) {
            partial = null
            transfer = 0
            throw WatchException("bad_checksum")
        }
        saved += file.data
        val reply = if (file.kind == "package") emptyMap() else mapOf("id" to "user/x.jpg")
        done[file.sha256.hex()] = reply
        return reply
    }

    override fun data(value: ByteArray) {
        dataValues++
        fun number(at: Int) = (0..3).sumOf { (value[at + it].toLong() and 0xFF) shl 8 * it }
        val offset = number(4)
        if (loseData(offset)) return
        val file = partial ?: return
        if (transfer == 0L || number(0) != transfer) return
        val here = file.data.size.toLong()
        check(offset + value.size - 8 <= ackedAt + window || offset < here) { "beyond the window" }
        if (offset + value.size - 8 > file.size) return
        if (offset > here) {
            if (gapAt != here || scope.currentTime - gapTime >= 1000) {
                gapAt = here
                gapTime = scope.currentTime
                sendAck(true)
            }
        } else if (offset < here) {
            if (scope.currentTime - belowTime >= 1000) {
                belowTime = scope.currentTime
                sendAck(false)
            }
        } else {
            file.data += value.copyOfRange(8, value.size)
            if (corrupt) file.data[0] = (file.data[0] + 1).toByte()
            corrupt = false
            val now = file.data.size.toLong()
            if (now == file.size || now / ack > here / ack) sendAck(false)
        }
    }

    private fun sendAck(gap: Boolean) {
        ackedAt = received.toLong()
        event(Type.ACK, mapOf("transfer" to transfer, "offset" to received) + if (gap) mapOf("gap" to true) else emptyMap())
    }
}

class FakeSettings(scope: TestScope, radio: FakeRadio) : FakeService(scope, radio) {
    val values = linkedMapOf<String, Any?>("display.aod" to true, "display.brightness" to 60)
    var refuse: String? = null
    var schema: () -> Map<String, Any?> = {
        mapOf(
            "pages" to listOf(
                mapOf(
                    "id" to "display", "label" to "Display", "fields" to listOf(
                        mapOf("key" to "display.aod", "type" to "bool", "label" to "Always on", "value" to values["display.aod"]),
                        mapOf(
                            "key" to "display.brightness", "type" to "int", "label" to "Brightness", "value" to values["display.brightness"],
                            "min" to 0, "max" to 100, "step" to 10, "unit" to "%",
                        ),
                        mapOf("key" to "display.hologram", "type" to "hologram", "label" to "?", "value" to 1),
                        mapOf("key" to "power.reboot", "type" to "action", "label" to "Restart", "value" to null, "confirm" to true),
                    ),
                ),
            ),
        )
    }
    val zones = List(250) { "Zone/%03d".format(it) }
    var endless = false

    override fun handle(type: Int, body: Map<String, Any?>): Map<String, Any?> = when (type) {
        Type.HELLO -> mapOf("v" to 1)
        Type.SCHEMA -> schema()
        Type.SET -> {
            val key = body["key"] as String
            refuse?.let { throw WatchException(it, mapOf("key" to key)) }
            if (key in values) {
                values[key] = body["value"]
                event(Type.CHANGED, mapOf("key" to key, "value" to body["value"]))
                mapOf("key" to key, "value" to body["value"])
            } else mapOf("key" to key, "value" to null)
        }
        Type.ITEMS -> {
            val rest = zones.filter { it > (body["after"] as? String ?: "") }
            mapOf("items" to (if (endless) zones else rest).take(100).map { mapOf("id" to it, "label" to it) }, "more" to (endless || rest.size > 100))
        }
        Type.PREVIEW -> mapOf("id" to body["id"], "mime" to "image/webp", "data" to ByteArray(26000) { it.toByte() })
        else -> throw WatchException("unknown_type")
    }
}
