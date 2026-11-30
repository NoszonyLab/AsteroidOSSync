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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeout

/** The characteristics of one service over one connection */
interface Link {
    /** The largest value of a characteristic now */
    val chunkSize: Int

    /** Writes to the request characteristic; returns when the watch has it */
    suspend fun writeRequest(value: ByteArray)

    /** Writes to the data characteristic; returns when the value has left the queue */
    suspend fun writeData(value: ByteArray)
}

/**
 * One connection to a service of the watch: requests, replies and events. Everything, [received] and
 * [close] too, happens on the single thread of [scope].
 */
class WatchClient(scope: CoroutineScope, private val link: Link, private val clock: () -> Long) {
    private val job = SupervisorJob(scope.coroutineContext[kotlinx.coroutines.Job])
    /** Ends with the connection */
    val scope = CoroutineScope(scope.coroutineContext + job)
    private val assembler = Assembler(Message.MAX_TO_PHONE, clock)
    private val open = Semaphore(MAX_OPEN)
    private val writing = Mutex()
    private val greeting = Mutex()
    private val pending = HashMap<Int, Pending>()
    private val mutableEvents = MutableSharedFlow<Event>(extraBufferCapacity = EVENT_BUFFER)
    private var lastId = 0
    private var session = 0
    private var helloReply: Map<String, Any?>? = null
    private var onHello: (Map<String, Any?>) -> Unit = {}

    var isClosed = false
        private set

    val events: SharedFlow<Event> = mutableEvents.asSharedFlow()
    val chunkSize get() = link.chunkSize

    class Event(val type: Int, val body: Map<String, Any?>)

    private class ReplacedException : Exception()

    private class Pending(val type: Int, val reply: CompletableDeferred<Map<String, Any?>>)

    /** Starts the session; [greeted] is called with every reply to HELLO, also when the watch wants it again */
    suspend fun hello(greeted: (Map<String, Any?>) -> Unit = {}): Map<String, Any?> {
        onHello = greeted
        return greet(session)
    }

    /** Asks for the state of the session again */
    suspend fun refresh(): Map<String, Any?> = greet(session)

    private suspend fun greet(old: Int): Map<String, Any?> = greeting.withLock {
        helloReply?.takeIf { session != old }?.let { return@withLock it }
        // The watch forgets the open requests now; whether it carried them out is not known
        val lost = pending.values.toList()
        pending.clear()
        lost.forEach { it.reply.completeExceptionally(ReplacedException()) }
        val reply = exchange(Type.HELLO, mapOf("v" to VERSION), REPLY_MS)
        if (reply["v"] != VERSION.toLong()) throw WatchException("version", reply)
        onHello(reply)
        session++
        helloReply = reply
        reply
    }

    /**
     * The body of the reply. A request that was begun goes on when the caller is cancelled. [repeat] is
     * false for what must not be done twice.
     */
    suspend fun request(
        type: Int,
        body: Map<String, Any?> = emptyMap(),
        timeoutMs: Long = REPLY_MS,
        repeat: Boolean = true,
    ): Map<String, Any?> {
        val before = session
        try {
            return exchange(type, body, timeoutMs)
        } catch (e: WatchException) {
            // The service was restarted and did nothing
            if (e.code != HELLO_CODE) throw e
        } catch (e: ReplacedException) {
            if (!repeat) throw NoReplyException("session replaced during request $type")
        }
        greet(before)
        return try {
            exchange(type, body, timeoutMs)
        } catch (e: ReplacedException) {
            throw NoReplyException("session replaced during request $type")
        }
    }

    private suspend fun exchange(type: Int, body: Map<String, Any?>, timeoutMs: Long): Map<String, Any?> {
        if (isClosed) throw LinkException("closed")
        val data = Cbor.encode(body)
        require(data.size <= Message.MAX_TO_WATCH) { "request too long" }
        return survive { open.withPermit { send(type, data, timeoutMs) } }
    }

    /** Runs in the scope of the client, whose end is a [LinkException] and not a cancellation of the caller */
    private suspend fun <T> survive(block: suspend () -> T): T = try {
        scope.async { block() }.await()
    } catch (e: CancellationException) {
        currentCoroutineContext().ensureActive()
        throw LinkException(e.message ?: "closed")
    }

    private suspend fun send(type: Int, data: ByteArray, timeoutMs: Long): Map<String, Any?> {
        val id = nextId()
        val reply = CompletableDeferred<Map<String, Any?>>()
        val mine = Pending(type, reply)
        pending[id] = mine
        try {
            writing.withLock { Message(type, id, data).chunks(link.chunkSize).forEach { link.writeRequest(it) } }
            return try {
                withTimeout(timeoutMs) { reply.await() }
            } catch (e: TimeoutCancellationException) {
                throw NoReplyException("no reply to request $type").apply { initCause(e) }
            }
        } finally {
            if (pending[id] === mine) pending.remove(id)
        }
    }

    private fun nextId(): Int {
        do lastId = lastId % MAX_ID + 1 while (lastId in pending)
        return lastId
    }

    suspend fun writeData(value: ByteArray) {
        if (isClosed) throw LinkException("closed")
        survive { link.writeData(value) }
    }

    /** A value that was notified */
    fun received(chunk: ByteArray) {
        if (isClosed) return
        val message = assembler.add(chunk) ?: return
        val body = try {
            Cbor.decode(message.body)
        } catch (e: CborException) {
            pending[message.id]?.reply?.completeExceptionally(BadReplyException("CBOR: " + e.message))
            return
        }
        if (message.id == 0) {
            // Without a session they are about another phone
            if (message.type in EVENTS && helloReply != null) mutableEvents.tryEmit(Event(message.type, body))
            return
        }
        val request = pending[message.id] ?: return
        if (message.type == Type.ERROR) request.reply.completeExceptionally(WatchException.of(body))
        else if (message.type == request.type + Type.REPLY) request.reply.complete(body)
    }

    /** The connection is gone; open requests fail with a [LinkException] */
    fun close() {
        if (isClosed) return
        isClosed = true
        assembler.reset()
        val lost = pending.values.toList()
        pending.clear()
        lost.forEach { it.reply.completeExceptionally(LinkException("connection lost")) }
        scope.cancel("connection lost")
    }

    companion object {
        const val VERSION = 1
        const val MAX_OPEN = 4
        const val REPLY_MS = 10_000L
        const val END_MS = 20_000L
        private const val MAX_ID = 65535
        private const val HELLO_CODE = "hello"
        private const val EVENT_BUFFER = 256
        private val EVENTS = 0x40..0x7F
    }
}
