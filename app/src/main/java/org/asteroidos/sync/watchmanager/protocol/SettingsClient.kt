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
package org.asteroidos.sync.watchmanager.protocol

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The settings of the watch over one connection */
class SettingsClient(private val client: WatchClient) {
    private val scope = client.scope
    private val mutableSchema = MutableStateFlow<Schema?>(null)
    private val mutableChangedLists = MutableSharedFlow<String>(extraBufferCapacity = 16)
    private val previewing = Mutex()
    private val loading = Mutex()
    private val sets = HashMap<String, Set>()

    /** With the values now in effect */
    val schema: StateFlow<Schema?> = mutableSchema.asStateFlow()

    /** Lists whose items changed */
    val changedLists: SharedFlow<String> = mutableChangedLists.asSharedFlow()

    private class Set(val confirmed: Any?) {
        val running = Mutex()
        var wanted: Any? = null
        var waiting = 0
        var last: Any? = confirmed
    }

    val isClosed get() = client.isClosed

    suspend fun start() {
        val events = scope.launch(start = CoroutineStart.UNDISPATCHED) { client.events.collect(::event) }
        var started = false
        try {
            // After a restart of the service the values can be others
            client.hello { if (started) scope.launch { runCatchingWatch { load() } } }
            load()
            started = true
        } finally {
            if (!started) events.cancel()
        }
    }

    suspend fun load() = loading.withLock {
        mutableSchema.value = Schema.of(client.request(Type.SCHEMA))
        sets.forEach { (key, set) ->
            set.last = mutableSchema.value?.field(key)?.value
            set.wanted?.let { show(key, it) }
        }
    }

    private fun event(event: WatchClient.Event) {
        if (event.type != Type.CHANGED) return
        val key = event.body["key"] as? String
        if (key != null) {
            if ("value" !in event.body) return
            val value = event.body["value"]
            val running = sets[key]
            // What the user wants now is shown until the watch has answered
            if (running != null) running.last = value else show(key, value)
        }
        (event.body["list"] as? String)?.let { mutableChangedLists.tryEmit(it) }
        if (event.body.bool("schema")) scope.launch { runCatchingWatch { load() } }
    }

    private fun show(key: String, value: Any?) {
        val old = mutableSchema.value ?: return
        val field = old.field(key) ?: return
        // A value makes a field that could not be set for the moment usable again
        val new = field.with(value).let { if (it.value != null && !it.readOnly) it.copy(available = true) else it }
        if (new == field) return
        mutableSchema.value = Schema(old.pages.map { page -> page.copy(fields = page.fields.map { if (it.key == key) new else it }) })
    }

    /**
     * Sets a value and shows it at once. While one SET of a key runs, only the last of the values that
     * come in is sent after it. When the watch refuses, the old value is back and the exception is thrown.
     */
    suspend fun set(key: String, value: Any) {
        val field = mutableSchema.value?.field(key) ?: throw WatchException("unknown_key", mapOf("key" to key))
        require(field.type !is Schema.FieldType.Action)
        val set = sets.getOrPut(key) { Set(field.value) }
        set.wanted = value
        set.waiting++
        show(key, value)
        try {
            set.running.withLock {
                // Another call has sent the last value meanwhile
                val wanted = set.wanted ?: return@withLock
                set.wanted = null
                val reply = client.request(Type.SET, mapOf("key" to key, "value" to wanted))
                set.last = if ("value" in reply) reply["value"] else wanted
            }
        } finally {
            if (--set.waiting == 0) {
                sets.remove(key)
                show(key, set.last)
            }
        }
    }

    /** Is never sent twice: a lost reply is a [NoReplyException] */
    suspend fun act(key: String, arguments: Map<String, Any?> = emptyMap()) {
        client.request(Type.SET, mapOf("key" to key, "value" to arguments), repeat = false)
    }

    suspend fun items(list: String): List<Item> {
        val items = LinkedHashMap<String, Item>()
        var after: String? = null
        while (true) {
            val body = if (after == null) mapOf("list" to list) else mapOf("list" to list, "after" to after)
            val reply = client.request(Type.ITEMS, body)
            val page = reply.list("items").map { Item.of(it.map() ?: throw BadReplyException("no item")) }
            val before = items.size
            page.forEach { items.putIfAbsent(it.id, it) }
            if (!reply.more()) return items.values.toList()
            if (items.size == before || items.size > MAX_ITEMS) throw BadReplyException("the list does not end")
            after = page.last().id
        }
    }

    /**
     * One at a time, as the watch wants it. Who waits can be cancelled; what was asked for is still
     * waited for, and goes to [loaded].
     */
    suspend fun preview(list: String, id: String, known: () -> Preview? = { null }, loaded: (Preview) -> Unit = {}): Preview {
        previewing.lock()
        // Begins at once, so that it also ends
        val request = scope.async(start = CoroutineStart.UNDISPATCHED) {
            try {
                known() ?: load(list, id).also(loaded)
            } finally {
                previewing.unlock()
            }
        }
        return try {
            request.await()
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            throw LinkException(e.message ?: "closed")
        }
    }

    private suspend fun load(list: String, id: String): Preview {
        val reply = client.request(Type.PREVIEW, mapOf("list" to list, "id" to id))
        return Preview(reply.text("mime"), reply["data"] as? ByteArray ?: throw BadReplyException("no data"))
    }

    private companion object {
        const val MAX_ITEMS = 5000
    }
}
