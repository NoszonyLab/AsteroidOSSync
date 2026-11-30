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
package org.asteroidos.sync.watchmanager.model

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.asteroidos.sync.watchmanager.protocol.Item
import org.asteroidos.sync.watchmanager.protocol.NoReplyException
import org.asteroidos.sync.watchmanager.protocol.Preview
import org.asteroidos.sync.watchmanager.protocol.Schema
import org.asteroidos.sync.watchmanager.protocol.SettingsClient

/** The settings of the watch, over every connection */
class Settings(private val scope: CoroutineScope, private val connections: StateFlow<SettingsClient?>) {
    private val mutableSchema = MutableStateFlow<Schema?>(null)
    private val mutableFailures = MutableSharedFlow<Failure>(extraBufferCapacity = 8)
    private val lists = HashMap<String, MutableStateFlow<List<Item>?>>()
    private val previews = object : LinkedHashMap<String, Preview>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<String, Preview>) = size > MAX_PREVIEWS
    }

    /** null while there is no connection */
    val schema: StateFlow<Schema?> = mutableSchema.asStateFlow()
    val failures: SharedFlow<Failure> = mutableFailures.asSharedFlow()

    init {
        scope.launch { connections.collectLatest { client -> if (client == null) mutableSchema.value = null else client.schema.collect { mutableSchema.value = it } } }
        scope.launch {
            connections.collectLatest { client ->
                if (client == null) return@collectLatest
                lists.keys.toList().forEach { load(it) }
                client.changedLists.collect { if (it in lists) load(it) }
            }
        }
    }

    fun set(key: String, value: Any) = attempt { it.set(key, value) }

    /** What changes all the time is not told by the watch */
    fun refresh() = attempt { it.load() }

    fun act(key: String, arguments: Map<String, Any?> = emptyMap()) = attempt { it.act(key, arguments) }

    /** null until it is there; loaded when first asked for, and when it changes on the watch */
    fun items(list: String): StateFlow<List<Item>?> = lists.getOrPut(list) {
        MutableStateFlow<List<Item>?>(null).also { load(list) }
    }.asStateFlow()

    fun reload(list: String) {
        if (list in lists) load(list)
    }

    private fun load(list: String) = attempt { client ->
        var wait = RETRY_MS
        while (true) {
            try {
                val items = client.items(list)
                if (connections.value === client) lists[list]?.value = items
                return@attempt
            } catch (e: NoReplyException) {
                if (wait > RETRY_MAX_MS) throw e
            }
            delay(wait)
            wait *= 2
        }
    }

    /** Another watch has other things */
    fun forget() {
        previews.clear()
        lists.values.forEach { it.value = null }
    }

    suspend fun preview(list: String, id: String): Preview? {
        val key = "$list/$id"
        previews[key]?.let { return it }
        return try {
            connections.value?.preview(list, id, { previews[key] }) { previews[key] = it }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    private fun attempt(block: suspend (SettingsClient) -> Unit) {
        scope.launch {
            try {
                connections.value?.let { block(it) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                mutableFailures.tryEmit(Failure.of(e))
            }
        }
    }

    private companion object {
        const val MAX_PREVIEWS = 150
        const val RETRY_MS = 5_000L
        const val RETRY_MAX_MS = 20_000L
    }
}
