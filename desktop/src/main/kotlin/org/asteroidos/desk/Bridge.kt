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
package org.asteroidos.desk

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedSendChannelException
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.asteroidos.sync.watchmanager.protocol.Cbor
import org.asteroidos.sync.watchmanager.protocol.CborException
import org.asteroidos.sync.watchmanager.protocol.Link
import org.asteroidos.sync.watchmanager.protocol.LinkException
import org.asteroidos.sync.watchmanager.protocol.Packet
import org.asteroidos.sync.watchmanager.protocol.PacketException
import org.asteroidos.sync.watchmanager.protocol.PacketReader
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** A connection that carries bytes, and how it ended */
interface Carrier {
    val input: InputStream
    val output: OutputStream

    /** The other end has answered: what was only needed to get in is not needed any more */
    fun answered() = Unit

    /** Breaks it off */
    fun close()

    /** What was said besides, when it is over */
    fun errors(): String
}

/** The program ssh */
class SshCarrier(command: List<String>) : Carrier {
    private val process = builder(command).start()
    private val errors = StringBuilder()
    private val listener = Thread({
        // However much there is, also without an end of a line
        val block = CharArray(1024)
        try {
            val reader = process.errorStream.reader()
            while (true) {
                val count = reader.read(block)
                if (count < 0) break
                synchronized(errors) { errors.append(block, 0, minOf(count, MAX_ERRORS - errors.length)) }
            }
        } catch (_: IOException) {
            // It was broken off
        }
    }, "ssh errors").apply {
        isDaemon = true
        start()
    }

    override val input: InputStream get() = process.inputStream
    override val output: OutputStream get() = process.outputStream

    override fun close() {
        process.destroy()
    }

    override fun errors(): String {
        listener.join(2000)
        return synchronized(errors) { errors.toString().trim() }
    }

    private companion object {
        const val MAX_ERRORS = 8192
    }
}

/**
 * The bridge of the watch at the other end of a [carrier]. Everything but reading and writing happens in
 * [scope], which has a single thread.
 */
class Bridge(private val scope: CoroutineScope, private val carrier: Carrier, private val io: CoroutineDispatcher = Dispatchers.IO) {
    private class Write(val bytes: ByteArray, val done: CompletableDeferred<Unit>)

    private val writes = Channel<Write>(Channel.UNLIMITED)
    private val jobs = mutableListOf<Job>()
    private val receivers = HashMap<Int, (ByteArray) -> Unit>()
    private val greeting = CompletableDeferred<Set<Int>>()
    private val mutableEnd = CompletableDeferred<Trouble>()

    /** Completes when the connection is over */
    val end: Deferred<Trouble> get() = mutableEnd

    private val writer = scope.launch(io) {
        for (write in writes) {
            try {
                runInterruptible {
                    carrier.output.write(write.bytes)
                    carrier.output.flush()
                }
                write.done.complete(Unit)
            } catch (e: IOException) {
                write.done.completeExceptionally(LinkException("write failed"))
                carrier.close()
            }
        }
    }

    private val reader = scope.launch(io) {
        val packets = PacketReader()
        val bytes = ByteArray(16 * 1024)
        var why: Trouble? = null
        try {
            while (true) {
                val count = runInterruptible { carrier.input.read(bytes) }
                if (count < 0) break
                val taken = mutableListOf<Packet>()
                packets.add(bytes, count) { taken += it }
                withContext(scope.coroutineContext) { taken.forEach(::take) }
            }
        } catch (_: IOException) {
        } catch (_: PacketException) {
            // The message of a login, a shell
            why = if (greeting.isCompleted) Trouble.BROKEN else Trouble.OTHER_SYSTEM
        }
        // What it says when it ends itself comes before it is closed
        if (why != null) carrier.close()
        val errors = carrier.errors()
        carrier.close()
        withContext(scope.coroutineContext) { ended(why ?: Ssh.trouble(errors), errors) }
    }

    init {
        jobs += writer
        jobs += reader
    }

    private fun take(packet: Packet) {
        if (packet.channel != Packet.RESPONSE) return
        if (packet.service != Packet.BRIDGE) {
            receivers[packet.service]?.invoke(packet.value)
            return
        }
        if (greeting.isCompleted) return
        val services = try {
            val body = Cbor.decode(packet.value)
            (body["services"] as? List<*>)?.takeIf { body["bridge"] is Long }?.mapNotNull { (it as? Long)?.toInt() }?.toSet()
        } catch (_: CborException) {
            null
        }
        if (services != null) {
            carrier.answered()
            greeting.complete(services)
        } else greeting.completeExceptionally(TroubleException(Trouble.OTHER_SYSTEM))
    }

    private fun ended(trouble: Trouble, errors: String) {
        greeting.completeExceptionally(TroubleException(if (trouble == Trouble.BROKEN && !Ssh.brokeOff(errors)) Trouble.OTHER_SYSTEM else trouble, errors))
        mutableEnd.complete(trouble)
        // Those that wait to be written
        writes.close()
        while (true) {
            val left = writes.tryReceive().getOrNull() ?: break
            left.done.completeExceptionally(LinkException("connection lost"))
        }
        writer.cancel()
    }

    /** The services that are there. @throws TroubleException when there is no bridge */
    suspend fun greet(timeoutMs: Long = GREETING_MS): Set<Int> {
        val services = withTimeoutOrNull(timeoutMs) { greeting.await() } ?: run {
            close()
            throw TroubleException(Trouble.UNREACHABLE)
        }
        if (services.isEmpty()) {
            close()
            throw TroubleException(Trouble.NO_SERVICES)
        }
        return services
    }

    /** The characteristics of one service */
    fun link(service: Int, received: (ByteArray) -> Unit): Link {
        receivers[service] = received
        return object : Link {
            override val chunkSize = Packet.MAX
            override suspend fun writeRequest(value: ByteArray) = write(Packet(service, Packet.REQUEST, value))
            override suspend fun writeData(value: ByteArray) = write(Packet(service, Packet.DATA, value))
        }
    }

    private suspend fun write(packet: Packet) {
        val write = Write(packet.bytes(), CompletableDeferred())
        try {
            writes.send(write)
        } catch (_: ClosedSendChannelException) {
            throw LinkException("connection lost")
        }
        write.done.await()
    }

    fun close() = carrier.close()

    private companion object {
        // A watch that sleeps takes its time
        const val GREETING_MS = 60_000L
    }
}
