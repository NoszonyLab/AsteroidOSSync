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
import java.util.TreeMap
import kotlin.math.min

/**
 * Numbered records over one byte pipe or, for a while, over a second and faster
 * one. Every record is delivered once and in order, whichever way it came.
 * Not thread-safe.
 *
 * @param mtu of the packets of the LE path
 */
internal class Session(mtu: Int, features: Int, events: Mux.Events, private val listener: Control) {
    fun interface Control {
        /** Data is what follows the type; the first byte is the number of the attempt */
        @Throws(ProtocolException::class)
        fun onControl(path: Int, type: Int, data: ByteArray)
    }

    private enum class Fast { OFF, ON, RESUMING }

    /** A record that was sent on the fast path and is not confirmed yet */
    private class Sent(val seq: Int, val data: ByteArray)

    /** What has come in on one path and is not a whole record yet */
    private class Input {
        val buf = ByteArray(RECORD_HEADER + RECORD_MAX)
        var len = 0
    }

    @JvmField val mux = Mux(min(mtu - RECORD_HEADER, RECORD_SEND), features, events)
    private val out = ByteArray(RECORD_HEADER + min(mtu - RECORD_HEADER, RECORD_SEND))
    private val inputs = arrayOf(Input(), Input())
    private val controls = arrayOf(ArrayDeque<ByteArray>(), ArrayDeque<ByteArray>())
    private var txSeq = 0
    private var rxSeq = 0
    private var fast = Fast.OFF
    private val unackedRecords = ArrayDeque<Sent>()
    private var resend = false
    private var rxUnacked = 0

    /** Came on the fast path ahead of what is still on its way on the other one; by distance, see [record] */
    private val stash = TreeMap<Int, ByteArray>()
    private var stashBytes = 0
    private var delivered = 0

    @JvmField var resent = 0

    /** The number of the watch's attempt to get a fast path */
    @get:JvmName("attempt")
    var attempt = 0

    /** Bytes sent on the fast path and not confirmed */
    @get:JvmName("unacked")
    var unacked = 0
        private set

    /** Bytes of the fast path that have been */
    @get:JvmName("confirmed")
    var confirmed = 0L
        private set

    val isFast: Boolean
        get() = fast == Fast.ON

    val isResuming: Boolean
        get() = fast == Fast.RESUMING

    /** A new connection for the fast path: nothing of an older one is left */
    fun fastOpen() {
        inputs[PATH_FAST].len = 0
        controls[PATH_FAST].clear()
    }

    fun fastUp() {
        fast = Fast.ON
        mux.window = WINDOW_FAST
        rxUnacked = 0
    }

    /** The fast path is gone, for whatever reason */
    fun fastDown() {
        if (fast != Fast.ON) return
        fast = Fast.RESUMING
        mux.window = WINDOW_SIZE
        fastOpen()
        stash.clear()
        stashBytes = 0
        control(PATH_LE, CONTROL_RESUME, attempt.toByte())
    }

    fun control(path: Int, type: Int, vararg data: Byte) {
        val r = ByteArray(RECORD_HEADER + 1 + data.size)
        r.put16(0, RECORD_CONTROL or (1 + data.size))
        r.put16(2, rxSeq)
        r[RECORD_HEADER] = type.toByte()
        System.arraycopy(data, 0, r, RECORD_HEADER + 1, data.size)
        controls[path].add(r)
    }

    private fun acked(next: Int) {
        while (!unackedRecords.isEmpty() && distance(unackedRecords.first.seq, next) < 0) {
            val n = unackedRecords.removeFirst().data.size
            unacked -= n
            confirmed += n
        }
    }

    private fun resume(next: Int) {
        fastDown()
        if (fast == Fast.OFF) {
            // it never was one here, the watch wants to be sure
            control(PATH_LE, CONTROL_RESUME, attempt.toByte())
            return
        }
        acked(next)
        resent += unackedRecords.size
        resend = true
        fast = Fast.OFF
    }

    private fun controlRecord(path: Int, p: ByteArray, len: Int, next: Int) {
        val type = p[RECORD_HEADER].toInt() and 255
        // Anybody may have connected there, only the watch can greet
        if (path == PATH_FAST && fast != Fast.ON && type != CONTROL_HELLO) throw ProtocolException("no greeting")
        if (((txSeq - next) and 0xffff) > 0x4000) throw ProtocolException("bad confirmation")
        if (type == CONTROL_ACK) {
            acked(next)
            return
        }
        if (len < 2) throw ProtocolException("bad control")
        val data = p.copyOfRange(RECORD_HEADER + 1, RECORD_HEADER + len)
        if (type == CONTROL_RESUME && (data[0].toInt() and 255) != attempt) return
        listener.onControl(path, type, data)
        if (type == CONTROL_RESUME) resume(next)
    }

    private fun deliver(p: ByteArray, off: Int, len: Int) {
        rxSeq = (rxSeq + 1) and 0xffff
        delivered++
        mux.input(p, off, len)
    }

    /** Confirms what came on the fast path, if there is anything */
    fun confirm() {
        if (rxUnacked == 0 || fast != Fast.ON) return
        rxUnacked = 0
        control(PATH_FAST, CONTROL_ACK)
    }

    private fun record(path: Int, p: ByteArray, len: Int, seq: Int) {
        val ahead = distance(seq, rxSeq)
        if (path == PATH_FAST && fast != Fast.ON) throw ProtocolException("data on a path that is not open")
        if (ahead < 0 && attempt != 0) return // sent again although it had come
        if (ahead < 0 || (ahead > 0 && path == PATH_LE)) throw ProtocolException("record lost")
        if (ahead > 0) {
            // by the number of records from the first one on, which does not come round
            val key = delivered + ahead
            if (stashBytes + len > 2 * MAX_UNACKED) throw ProtocolException("too much ahead")
            if (stash.put(key, p.copyOfRange(RECORD_HEADER, RECORD_HEADER + len)) == null) stashBytes += len
            return
        }
        // counted when it is delivered: only then a confirmation says something
        if (path == PATH_FAST) rxUnacked += RECORD_HEADER + len
        deliver(p, RECORD_HEADER, len)
        while (!stash.isEmpty() && stash.firstKey() == delivered) {
            val r = stash.pollFirstEntry()!!.value
            stashBytes -= r.size
            rxUnacked += RECORD_HEADER + r.size
            deliver(r, 0, r.size)
        }
        if (rxUnacked >= ACK_AFTER) confirm()
    }

    @Throws(ProtocolException::class)
    fun input(path: Int, data: ByteArray, len: Int) {
        val input = inputs[path]
        var at = 0
        while (at < len) {
            var want = RECORD_HEADER
            var size = 0
            var seq = 0
            if (input.len >= RECORD_HEADER) {
                size = input.buf.get16(0)
                seq = input.buf.get16(2)
                val n = size and RECORD_CONTROL.inv()
                if (n == 0 || n > RECORD_MAX) throw ProtocolException("bad record length")
                want += n
            }
            val n = min(want - input.len, len - at)
            System.arraycopy(data, at, input.buf, input.len, n)
            input.len += n
            at += n
            if (want == RECORD_HEADER || input.len < want) continue
            input.len = 0
            if ((size and RECORD_CONTROL) != 0) controlRecord(path, input.buf, want - RECORD_HEADER, seq)
            else record(path, input.buf, want - RECORD_HEADER, seq)
        }
    }

    private fun sendsOn(path: Int): Boolean =
        fast != Fast.RESUMING && path == (if (fast == Fast.ON) PATH_FAST else PATH_LE) &&
                (path == PATH_LE || unacked < MAX_UNACKED)

    fun isPending(path: Int): Boolean =
        !controls[path].isEmpty() || (path == PATH_LE && resend && !unackedRecords.isEmpty()) ||
                (sendsOn(path) && mux.isPending)

    /** The next record for a path, or null */
    @Throws(ProtocolException::class)
    fun output(path: Int): ByteArray? {
        if (!controls[path].isEmpty()) return controls[path].removeFirst()
        if (path == PATH_LE && resend) {
            if (!unackedRecords.isEmpty()) {
                val s = unackedRecords.removeFirst()
                unacked -= s.data.size
                return s.data
            }
            resend = false
        }
        if (!sendsOn(path)) return null
        val n = mux.fill(out, RECORD_HEADER)
        if (n == RECORD_HEADER) return null
        out.put16(0, n - RECORD_HEADER)
        out.put16(2, txSeq)
        val r = out.copyOf(n)
        if (path == PATH_FAST) {
            unackedRecords.add(Sent(txSeq, r))
            unacked += n
        }
        txSeq = (txSeq + 1) and 0xffff
        return r
    }

    companion object {
        const val PATH_LE = 0
        const val PATH_FAST = 1
        private const val MAX_UNACKED = 65536
        private const val ACK_AFTER = 16384

        private fun distance(seq: Int, from: Int): Int = (seq - from).toShort().toInt()
    }
}
