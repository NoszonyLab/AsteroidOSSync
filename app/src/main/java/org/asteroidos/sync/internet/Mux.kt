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

import java.util.ArrayDeque
import kotlin.math.min

/**
 * Streams, datagrams and DNS queries in frames. The phone's side of the
 * protocol, without any input or output of its own. Not thread-safe.
 *
 * @param max what [fill] is given room for
 */
internal class Mux(private val max: Int, features: Int, private val events: Events) {
    interface Events {
        fun online()

        /**
         * Set the stream's end, then accept() or refuse() it, now or later.
         * address and port for TCP and UDP, bytes for the tests.
         */
        fun incoming(stream: MuxStream, address: ByteArray?, port: Int, bytes: Long)

        fun dns(id: Int, query: ByteArray)

        fun pong(cookie: Long)
    }

    private val streamsById = LinkedHashMap<Int, MuxStream>()
    private val queue = ArrayDeque<ByteArray>()
    private var queued = 0
    private var overflow = false
    private var nextId = 2
    private var peerWindow = 0
    private var peerStreams = 0
    private var turn = 0

    var isOnline = false
        private set

    /** What a stream may have under way to the phone */
    var window = WINDOW_SIZE

    @get:JvmName("peerFeatures")
    var peerFeatures = 0
        private set

    @get:JvmName("streams")
    val streams: Collection<MuxStream>
        get() = streamsById.values

    init {
        val hello = ByteArray(8)
        hello[0] = VERSION.toByte()
        hello.put32(1, WINDOW_SIZE)
        hello.put16(5, STREAMS)
        hello[7] = features.toByte()
        enqueue(HELLO, 0, hello, hello.size, false)
    }

    // To the watch

    private fun enqueue(type: Int, id: Int, data: ByteArray, len: Int, bulk: Boolean): Boolean {
        val size = FRAME_HEADER + len
        if (size > max || queued + size > (if (bulk) QUEUE * 3 / 4 else QUEUE)) {
            if (!bulk) overflow = true
            return false
        }
        val frame = ByteArray(size)
        head(frame, 0, type, id, len)
        System.arraycopy(data, 0, frame, FRAME_HEADER, len)
        queue.add(frame)
        queued += size
        return true
    }

    fun control(type: Int, id: Int, vararg data: Byte) {
        enqueue(type, id, data, data.size, false)
    }

    /** May be dropped when the link is slow */
    fun bulk(type: Int, id: Int, data: ByteArray, len: Int): Boolean = enqueue(type, id, data, len, true)

    fun dnsReply(id: Int, answer: ByteArray): Boolean =
        isOnline && answer.size <= MAX_DGRAM && bulk(DNS_REPLY, id, answer, answer.size)

    fun policy(flags: Int, kib: Int) {
        val p = ByteArray(5)
        p[0] = flags.toByte()
        p.put32(1, kib)
        if (isOnline) bulk(POLICY, 0, p, p.size)
    }

    fun ping(cookie: Long): Boolean {
        val p = ByteArray(8)
        p.put32(0, (cookie shr 32).toInt())
        p.put32(4, cookie.toInt())
        return isOnline && bulk(PING, 0, p, p.size)
    }

    /** null when there are too many streams */
    fun openTest(kind: Int, bytes: Int, end: StreamEnd): MuxStream? {
        if (!isOnline || streamsById.size >= min(peerStreams, STREAMS)) return null
        while (streamsById.containsKey(nextId)) advance()
        val p = ByteArray(5)
        p[0] = kind.toByte()
        p.put32(1, bytes)
        val s = MuxStream(this, nextId, kind, peerWindow)
        s.end = end
        s.answered = true
        if (!bulk(OPEN, s.id, p, p.size)) return null
        advance()
        streamsById[s.id] = s
        return s
    }

    private fun advance() {
        nextId = if (nextId >= 65534) 2 else nextId + 2
    }

    // Ends of streams

    fun drop(s: MuxStream) {
        s.live = false
        s.waiting.clear()
        s.waitingBytes = 0
        streamsById.remove(s.id)
    }

    private fun close(s: MuxStream, code: Int) {
        if (!s.live) return
        drop(s)
        s.end.closed(code)
    }

    private fun abort(s: MuxStream) {
        control(RESET, s.id, ABORT.toByte())
        close(s, ABORT)
    }

    fun shutdown(code: Int) {
        isOnline = false
        for (s in ArrayList(streamsById.values)) close(s, code)
    }

    private fun finished(s: MuxStream) {
        if (s.rxFin && s.waiting.isEmpty() && !s.finTold) {
            s.finTold = true
            s.end.fin()
        }
        if (s.finTold && s.txFin) close(s, OK)
    }

    fun flush(s: MuxStream) {
        while (s.live && !s.waiting.isEmpty()) {
            val first = s.waiting.first
            val n = s.end.write(first, s.waitingOff, first.size - s.waitingOff)
            if (n < 0) {
                abort(s)
                return
            }
            if (n == 0) return
            s.waitingBytes -= n
            s.waitingOff += n
            if (s.waitingOff == first.size) {
                s.waiting.removeFirst()
                s.waitingOff = 0
            }
        }
        if (s.live) finished(s)
    }

    // From the watch

    private fun data(s: MuxStream, p: ByteArray, off: Int, len: Int) {
        if (s.kind == KIND_UDP) throw ProtocolException("data on a datagram stream")
        if (s.rxFin) throw ProtocolException("data after the end")
        if (len > s.rxWindow) throw ProtocolException("window exceeded")
        s.rxWindow -= len
        var done = 0
        if (s.waiting.isEmpty()) {
            done = s.end.write(p, off, len)
            if (done < 0) {
                abort(s)
                return
            }
        }
        if (done < len) {
            s.waiting.add(p.copyOfRange(off + done, off + len))
            s.waitingBytes += len - done
        }
    }

    private fun open(id: Int, p: ByteArray, off: Int, len: Int) {
        if (id % 2 == 0 || streamsById.containsKey(id)) throw ProtocolException("bad stream id")
        val kind = if (len > 0) p[off].toInt() else 0
        var port = 0
        var bytes = 0L
        var address: ByteArray? = null
        var valid = false
        if ((kind == KIND_TCP || kind == KIND_UDP) && len >= 4) {
            port = p.get16(off + 1)
            val alen = p[off + 3].toInt()
            valid = port != 0 && (alen == 4 || alen == 16) && len == 4 + alen
            if (valid) address = p.copyOfRange(off + 4, off + len)
        } else if ((kind == KIND_SOURCE || kind == KIND_SINK) && len == 5) {
            bytes = p.get32(off + 1).toLong() and 0xffffffffL
            valid = true
        }
        if (!valid || streamsById.size >= STREAMS) {
            control(OPEN_FAIL, id, (if (valid) LIMIT else DENIED).toByte())
            return
        }
        val s = MuxStream(this, id, kind, peerWindow)
        streamsById[id] = s
        events.incoming(s, address, port, bytes)
    }

    private fun hello(type: Int, id: Int, p: ByteArray, off: Int, len: Int) {
        if (type != HELLO || len < 7 || id != 0) throw ProtocolException("no hello")
        if (p[off].toInt() != VERSION) throw ProtocolException("other version")
        peerWindow = p.get32(off + 1)
        peerStreams = p.get16(off + 5)
        peerFeatures = if (len > 7) p[off + 7].toInt() else 0
        if (peerWindow < 1 || peerWindow > MAX_WINDOW || peerStreams == 0) throw ProtocolException("bad hello")
        isOnline = true
        events.online()
    }

    private fun frame(type: Int, id: Int, p: ByteArray, off: Int, len: Int) {
        if (!isOnline) {
            hello(type, id, p, off, len)
            return
        }
        // Lengths first: frames that crossed a RESET are fine, malformed ones are not
        when (type) {
            OPEN -> {
                open(id, p, off, len)
                return
            }
            DNS -> {
                need(len <= MAX_DGRAM)
                events.dns(id, p.copyOfRange(off, off + len))
                return
            }
            PING -> {
                need(len == 8)
                bulk(PONG, 0, p.copyOfRange(off, off + len), len)
                return
            }
            PONG -> {
                need(len == 8)
                events.pong((p.get32(off).toLong() shl 32) or (p.get32(off + 4).toLong() and 0xffffffffL))
                return
            }
            CLOSE -> throw ProtocolException("closed by the watch")
            OPEN_OK, FIN -> need(len == 0)
            OPEN_FAIL, RESET -> need(len == 1)
            WINDOW -> need(len == 4)
            DATA -> need(len in 1..MAX_DATA)
            DGRAM -> need(len <= MAX_DGRAM)
            else -> {
                if (type >= FIRST_OPTIONAL) return
                throw ProtocolException("unknown frame")
            }
        }
        val s = streamsById[id] ?: return
        if (!s.open && id % 2 == 0) {
            when (type) {
                OPEN_OK -> {
                    s.open = true
                    s.end.opened(OK)
                }
                OPEN_FAIL, RESET -> {
                    drop(s)
                    s.end.opened(codeOf(p[off]))
                }
                else -> throw ProtocolException("data before the stream is open")
            }
            return
        }
        when (type) {
            DATA -> {
                if (!s.open) throw ProtocolException("data before the stream is open")
                data(s, p, off, len)
            }
            WINDOW -> {
                val n = p.get32(off)
                if (n < 0 || n > MAX_WINDOW || s.txWindow + n > 2 * MAX_WINDOW)
                    throw ProtocolException("window overflow")
                s.txWindow += n
            }
            FIN -> {
                if (s.rxFin || s.kind == KIND_UDP || !s.open) throw ProtocolException("bad end")
                s.rxFin = true
                finished(s)
            }
            RESET -> close(s, codeOf(p[off]))
            DGRAM -> {
                if (s.kind != KIND_UDP) throw ProtocolException("datagram on a stream")
                s.end.datagram(p.copyOfRange(off, off + len))
            }
            else -> throw ProtocolException("opened twice")
        }
    }

    /** The frames of one record */
    fun input(p: ByteArray, off: Int, len: Int) {
        var at = off
        var left = len
        while (left > 0) {
            val n = if (left < FRAME_HEADER) -1 else p.get16(at + 3)
            if (n < 0 || n > left - FRAME_HEADER) throw ProtocolException("truncated frame")
            frame(p[at].toInt() and 255, p.get16(at + 1), p, at + FRAME_HEADER, n)
            if (overflow) throw ProtocolException("control queue full")
            at += FRAME_HEADER + n
            left -= FRAME_HEADER + n
        }
    }

    // What to send

    /** What can be granted: the window without what is under way or waits here */
    private fun windowDue(s: MuxStream): Int {
        val n = window - s.rxWindow - s.waitingBytes
        return if (!s.open || s.rxFin || s.kind == KIND_UDP || n < window / 2) 0 else n
    }

    private fun dataDue(s: MuxStream): Boolean = s.live && s.open && s.ready && !s.txFin && s.txWindow > 0

    val isPending: Boolean
        get() = !queue.isEmpty() || streamsById.values.any { windowDue(it) > 0 || dataDue(it) }

    /** Something to send, and the watch has no window for it */
    val isStarved: Boolean
        get() = streamsById.values.any { it.open && it.ready && !it.txFin && it.txWindow <= 0 }

    /** One frame of a stream; 0 when there was nothing to send after all */
    private fun fillStream(s: MuxStream, out: ByteArray, at: Int, end: Int): Int {
        val room = min(min(end - at - FRAME_HEADER, MAX_DATA), s.txWindow)
        val n = s.end.read(out, at + FRAME_HEADER, room)
        if (n == 0) {
            s.ready = false
            return 0
        }
        if (n > 0) {
            s.txWindow -= n
            head(out, at, DATA, s.id, n)
            return FRAME_HEADER + n
        }
        if (n == -1) {
            s.txFin = true
            head(out, at, FIN, s.id, 0)
            finished(s)
            return FRAME_HEADER
        }
        head(out, at, RESET, s.id, 1)
        out[at + FRAME_HEADER] = ABORT.toByte()
        close(s, ABORT)
        return FRAME_HEADER + 1
    }

    /** Frames to send now, from start on; returns where they end */
    fun fill(out: ByteArray, start: Int): Int {
        if (overflow) throw ProtocolException("control queue full")
        var at = start
        val end = start + max
        while (!queue.isEmpty()) {
            val f = queue.first
            if (at + f.size > end) return at
            System.arraycopy(f, 0, out, at, f.size)
            at += f.size
            queued -= f.size
            queue.removeFirst()
        }
        var due: ArrayList<MuxStream>? = null
        for (s in streamsById.values) {
            val n = windowDue(s)
            if (n > 0) {
                if (at + FRAME_HEADER + 4 > end) return at
                head(out, at, WINDOW, s.id, 4)
                out.put32(at + FRAME_HEADER, n)
                at += FRAME_HEADER + 4
                s.rxWindow += n
            }
            if (dataDue(s)) (due ?: ArrayList<MuxStream>().also { due = it }).add(s)
        }
        val ready = due ?: return at
        var idle = 0
        while (idle < ready.size) {
            // not worth a frame of a few bytes
            if (end - at < FRAME_HEADER + 256) return at
            val s = ready[(turn++ and Int.MAX_VALUE) % ready.size]
            val n = if (dataDue(s)) fillStream(s, out, at, end) else 0
            at += n
            idle = if (n > 0) 0 else idle + 1
        }
        return at
    }

    private companion object {
        const val QUEUE = 65536
        const val MAX_WINDOW = 1 shl 24

        fun need(ok: Boolean) {
            if (!ok) throw ProtocolException("bad length")
        }

        fun codeOf(b: Byte): Int = if (b.toInt() != 0) b.toInt() else ABORT

        fun head(out: ByteArray, at: Int, type: Int, id: Int, len: Int) {
            out[at] = type.toByte()
            out.put16(at + 1, id)
            out.put16(at + 3, len)
        }
    }
}
