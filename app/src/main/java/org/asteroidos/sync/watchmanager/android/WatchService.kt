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

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import org.asteroidos.sync.asteroid.IAsteroidDevice
import org.asteroidos.sync.connectivity.IConnectivityService
import org.asteroidos.sync.connectivity.IConnectivityService.Direction
import org.asteroidos.sync.watchmanager.protocol.BadReplyException
import org.asteroidos.sync.watchmanager.protocol.Link
import org.asteroidos.sync.watchmanager.protocol.LinkException
import org.asteroidos.sync.watchmanager.protocol.NoReplyException
import org.asteroidos.sync.watchmanager.protocol.WatchClient
import org.asteroidos.sync.watchmanager.protocol.WatchException
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** One service of the watch manager; main thread only */
class WatchService<T : Any>(
    private val device: IAsteroidDevice,
    private val scope: CoroutineScope,
    private val service: UUID,
    private val request: UUID,
    private val response: UUID,
    private val data: UUID?,
    private val available: MutableStateFlow<Boolean>,
    private val connection: MutableStateFlow<T?>,
    private val onWatch: (String) -> Unit,
    private val start: suspend (WatchClient) -> T,
) : IConnectivityService {
    private val main = Handler(Looper.getMainLooper())
    private var client: WatchClient? = null
    private var starting: Job? = null
    private var mine: T? = null

    init {
        device.registerCallback(response) { value -> if (value != null) client?.received(value) }
    }

    private val link = object : Link {
        override val chunkSize get() = device.chunkSize
        override suspend fun writeRequest(value: ByteArray) = write(request, value, true)
        override suspend fun writeData(value: ByteArray) = write(data ?: throw LinkException("no data"), value, false)
    }

    private suspend fun write(characteristic: UUID, value: ByteArray, withResponse: Boolean) = suspendCancellableCoroutine { waiting ->
        device.write(
            characteristic, value, withResponse,
            { if (waiting.isActive) waiting.resume(Unit) },
            { if (waiting.isActive) waiting.resumeWithException(LinkException("write failed")) },
        )
    }

    // Up to Android 8.0 the library calls from a thread of the Bluetooth stack
    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
    }

    override fun sync() = onMain(::begin)

    override fun unsync() = onMain(::stop)

    private fun begin() {
        // Also called before the watch can be talked to
        val watch = device.bluetoothDevice ?: return
        stop()
        onWatch(watch.address)
        available.value = device.has(request) && (data == null || device.has(data))
        if (!available.value) return
        val client = WatchClient(scope, link, SystemClock::elapsedRealtime).also { client = it }
        starting = scope.launch {
            var wait = RETRY_MIN_MS
            while (!client.isClosed) {
                try {
                    mine = start(client).also { connection.value = it }
                    return@launch
                } catch (e: WatchException) {
                    Log.w(TAG, "$service: $e")
                    if (e.code == "version") {
                        available.value = false
                        return@launch
                    }
                } catch (e: LinkException) {
                    Log.w(TAG, "$service: $e")
                } catch (e: NoReplyException) {
                    Log.w(TAG, "$service: $e")
                } catch (e: BadReplyException) {
                    Log.w(TAG, "$service: $e")
                }
                delay(wait)
                wait = minOf(2 * wait, RETRY_MAX_MS)
            }
        }
    }

    private fun stop() {
        starting?.cancel()
        starting = null
        // A newer instance can have its own already
        if (connection.value === mine) connection.value = null
        mine = null
        client?.close()
        client = null
    }

    override fun getCharacteristicUUIDs() = HashMap<UUID, Direction>().apply {
        put(request, Direction.TO_WATCH)
        put(response, Direction.FROM_WATCH)
        data?.let { put(it, Direction.TO_WATCH) }
    }

    override fun getServiceUUID() = service

    private companion object {
        const val TAG = "WatchService"
        const val RETRY_MIN_MS = 5_000L
        const val RETRY_MAX_MS = 5 * 60_000L
    }
}
