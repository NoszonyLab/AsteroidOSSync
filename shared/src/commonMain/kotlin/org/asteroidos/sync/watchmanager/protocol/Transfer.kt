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
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** A file that does not change while it is sent */
interface FileSource {
    val name: String
    val size: Long
    val sha256: ByteArray

    /** [length] bytes from [offset] on; [length] is at most [BLOCK] */
    suspend fun read(offset: Long, length: Int): ByteArray

    companion object {
        const val BLOCK = 16 * 1024
    }
}

/** The transfer did not get on and was given up; it can be continued later */
class StalledException : Exception("no progress")

/**
 * Sends one file, over as many connections as it takes. Only few chunks are ever in the queue of the
 * BLE manager, so that everything else the watch gets waits for those at most.
 */
class Transfer(
    private val connections: StateFlow<FilesClient?>,
    private val clock: () -> Long,
    private val highPriority: (Boolean) -> Unit,
) {
    /** The reply to END. Cancelling tells the watch to forget the file. */
    suspend fun send(kind: FileKind, source: FileSource, progress: (Long) -> Unit): Map<String, Any?> {
        var failures = 0
        var checksums = 0
        var current: Pair<FilesClient, Long>? = null
        var high = false
        try {
            while (true) {
                val files = withTimeoutOrNull(OFFLINE_MS) { connections.first { it?.client?.isClosed == false } }
                    ?: throw LinkException("the watch does not come back")
                var moved = false
                try {
                    val begin = files.client.request(
                        Type.BEGIN,
                        mapOf("kind" to kind.id, "name" to source.name.limited(MAX_NAME), "size" to source.size, "sha256" to source.sha256),
                    )
                    val run = Run(files.client, source, begin) {
                        moved = true
                        progress(it)
                    }
                    current = files to run.transfer
                    progress(run.acked)
                    if (run.acked < source.size) {
                        high = true
                        highPriority(true)
                    }
                    return run.complete()
                } catch (e: WatchException) {
                    when (e.code) {
                        // The transfer ended with the daemon
                        "not_found" -> {}
                        "bad_checksum" -> if (++checksums > 1) throw e
                        else -> throw e
                    }
                    current = null
                } catch (e: LinkException) {
                    current = null
                    // Until the connection is seen to be closed
                    if (!files.client.isClosed) {
                        if (failures >= MAX_ATTEMPTS) throw e
                        delay(AGAIN_MS)
                    }
                } catch (e: NoReplyException) {
                    if (failures >= MAX_ATTEMPTS) throw e
                }
                if (moved) failures = 0
                if (++failures > MAX_ATTEMPTS) throw StalledException()
            }
        } catch (e: CancellationException) {
            current?.let { (files, transfer) -> withContext(NonCancellable) { abort(files, transfer) } }
            throw e
        } finally {
            if (high) highPriority(false)
        }
    }

    private suspend fun abort(files: FilesClient, transfer: Long) {
        runCatchingWatch { files.client.request(Type.ABORT, mapOf("transfer" to transfer)) }
    }

    /** One transfer number: go-back-N within the window of the watch */
    private inner class Run(
        private val client: WatchClient,
        private val source: FileSource,
        begin: Body,
        private val moved: (Long) -> Unit,
    ) {
        val transfer = begin.int("transfer")
        var acked = begin.int("offset")
            private set
        private val window = begin.int("window")
        private var next = acked
        private var highest = acked
        private var gap = false
        private var rewoundTo = -1L
        private var attempts = 0
        private var incomplete = 0
        private var lastActivity = clock()
        private val wake = Channel<Unit>(Channel.CONFLATED)
        private var block = ByteArray(0)
        private var blockAt = 0L

        init {
            if (transfer !in 1..0xFFFFFFFFL || acked !in 0..source.size || window < 1) throw BadReplyException("BEGIN")
        }

        suspend fun complete(): Map<String, Any?> {
            while (true) {
                if (acked < source.size) data()
                try {
                    return end()
                } catch (e: WatchException) {
                    val offset = e.body["offset"] as? Long
                    if (e.code != "incomplete" || offset == null || offset !in 0 until source.size) throw e
                    if (++incomplete > MAX_ATTEMPTS) throw StalledException()
                    acked = offset
                    next = offset
                }
            }
        }

        private suspend fun end(): Map<String, Any?> {
            val body = mapOf("transfer" to transfer)
            return try {
                client.request(Type.END, body, WatchClient.END_MS)
            } catch (_: NoReplyException) {
                client.request(Type.END, body, WatchClient.END_MS)
            }
        }

        private suspend fun data() = coroutineScope {
            val slots = Semaphore(MAX_QUEUED)
            val acks = launch(start = CoroutineStart.UNDISPATCHED) {
                client.events.collect { if (it.type == Type.ACK && it.body["transfer"] == transfer) ack(it.body) }
            }
            lastActivity = clock()
            while (acked < source.size) {
                if (client.isClosed) throw LinkException("connection lost")
                if (gap) {
                    gap = false
                    rewind()
                }
                if (next < minOf(source.size, acked + window)) {
                    slots.acquire()
                    // The ACKs that came meanwhile
                    if (gap || next < acked || next >= minOf(source.size, acked + window)) {
                        next = maxOf(next, acked)
                        slots.release()
                        continue
                    }
                    val at = next
                    val chunk = chunk()
                    if (chunk == null) {
                        slots.release()
                        continue
                    }
                    launch {
                        try {
                            client.writeData(chunk)
                        } catch (_: LinkException) {
                            // Seen above when it is closed; otherwise the watch reports a gap
                        } finally {
                            lastActivity = clock()
                            if (rewoundTo == at) rewoundTo = -1
                            slots.release()
                            wake.trySend(Unit)
                        }
                    }
                } else {
                    val left = lastActivity + STALL_MS - clock()
                    if (left > 0) withTimeoutOrNull(left) { wake.receive() }
                    else if (slots.availablePermits == MAX_QUEUED) stalled()
                    else wake.receive()
                }
            }
            acks.cancel()
        }

        private suspend fun chunk(): ByteArray? {
            val at = next
            val length = minOf((client.chunkSize - HEADER).toLong(), source.size - at, acked + window - at).toInt()
            if (length < 1) throw LinkException("MTU")
            val data = read(at, length)
            // Reading gives way to an ACK that can have moved the start
            if (next != at || gap) return null
            next += length
            highest = maxOf(highest, next)
            return ByteArray(HEADER + length).also {
                for (i in 0..3) {
                    it[i] = (transfer ushr 8 * i).toByte()
                    it[4 + i] = (at ushr 8 * i).toByte()
                }
                data.copyInto(it, HEADER)
            }
        }

        private suspend fun read(at: Long, length: Int): ByteArray {
            if (at < blockAt || at + length > blockAt + block.size) {
                block = source.read(at, minOf(FileSource.BLOCK.toLong(), source.size - at).toInt())
                blockAt = at
            }
            val from = (at - blockAt).toInt()
            return block.copyOfRange(from, from + length)
        }

        private fun ack(body: Body) {
            val offset = body["offset"] as? Long ?: return
            if (offset < acked || offset > highest) return
            accept(offset)
            // What fills a gap that is known already may still be in the queue
            if (body.bool("gap") && rewoundTo != acked) gap = true
            wake.trySend(Unit)
        }

        private fun accept(offset: Long) {
            if (offset <= acked) return
            acked = offset
            if (next < acked) next = acked
            attempts = 0
            lastActivity = clock()
            moved(acked)
        }

        private suspend fun stalled() {
            rewind()
            try {
                val reply = client.request(Type.STATUS, mapOf("transfer" to transfer))
                val offset = reply.int("offset")
                if (offset in acked..highest) accept(offset)
            } catch (_: NoReplyException) {
                // Going on from the last offset is all there is
            }
            lastActivity = clock()
        }

        private fun rewind() {
            if (++attempts > MAX_ATTEMPTS) throw StalledException()
            next = acked
            rewoundTo = acked
        }
    }

    companion object {
        const val MAX_QUEUED = 4
        const val MAX_ATTEMPTS = 5
        const val STALL_MS = 2_000L
        const val OFFLINE_MS = 10 * 60_000L
        private const val AGAIN_MS = 1_000L
        private const val HEADER = 8
        private const val MAX_NAME = 128

        /** At most [bytes] of UTF-8, without half a character */
        internal fun String.limited(bytes: Int): String {
            // Without halves of characters
            var text = String(toByteArray()).filter { it != '\u0000' }
            while (text.toByteArray().size > bytes) text = text.dropLast(if (text.last().isLowSurrogate()) 2 else 1)
            return text
        }
    }
}
