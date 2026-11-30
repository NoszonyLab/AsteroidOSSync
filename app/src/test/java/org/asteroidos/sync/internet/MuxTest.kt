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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.Random
import kotlin.math.min

class MuxTest {
    private val random = Random(1)
    private val incoming = ArrayList<MuxStream>()
    private val log = ArrayList<String>()
    private var watch = Watch()
    private var session = session(2048)
    private val mux: Mux
        get() = session.mux

    private fun session(mtu: Int) = Session(mtu, 0, object : Mux.Events {
        override fun online() {
            log.add("online")
        }

        override fun incoming(stream: MuxStream, address: ByteArray?, port: Int, bytes: Long) {
            incoming.add(stream)
            log.add("incoming ${stream.kind} " + if (address == null) bytes else "${address.contentToString()}:$port")
            stream.end = LogEnd()
        }

        override fun dns(id: Int, query: ByteArray) {
            log.add("dns $id ${query.size}")
        }

        override fun pong(cookie: Long) {
            log.add("pong $cookie")
        }
    }) { _, type, _ -> log.add("control $type") }

    private fun reset(mtu: Int) {
        session = session(mtu)
    }

    private inner class LogEnd : StreamEnd {
        val got = ByteArrayOutputStream()
        var take = Int.MAX_VALUE

        override fun write(data: ByteArray, off: Int, len: Int): Int {
            val n = if (take < 0) -1 else min(take, len)
            if (n > 0) got.write(data, off, n)
            return n
        }

        override fun fin() {
            log.add("fin")
        }

        override fun datagram(data: ByteArray) {
            log.add("datagram ${data.size}")
        }

        override fun opened(code: Int) {
            log.add("opened $code")
        }

        override fun closed(code: Int) {
            log.add("closed $code")
        }
    }

    private fun input() {
        val r = watch.record()
        session.input(Session.PATH_LE, r, r.size)
    }

    private fun output(): List<Watch.Frame> {
        val out = ArrayList<Watch.Frame>()
        while (true) out.addAll(watch.read(session.output(Session.PATH_LE) ?: return out))
    }

    private fun fresh() {
        watch = Watch()
        reset(2048)
        incoming.clear()
        watch.hello(65536, 32)
        input()
        output()
        log.clear()
    }

    private fun opened(): MuxStream {
        fresh()
        watch.open(KIND_TCP, 1, 80, 1, 2, 3, 4)
        input()
        val s = incoming[0]
        s.accept()
        assertEquals(OPEN_OK, output()[0].type)
        return s
    }

    private fun dies(why: String) {
        try {
            input()
        } catch (e: ProtocolException) {
            assertEquals(why, e.message)
            return
        }
        fail("survived, not: $why")
    }

    private fun pattern(i: Int, salt: Int): Byte = (i * 7 + (i shr 8) + salt).toByte()

    /** Streams in both directions, with ends and a watch of random speed */
    @Test
    fun transfers() = repeat(10) {
        fresh()
        val n = 20
        val size = 20000 + random.nextInt(60000)
        val sent = IntArray(n)
        val got = IntArray(n)
        val unacked = IntArray(n)
        val local = IntArray(n)
        val received = IntArray(n)
        val finSent = BooleanArray(n)
        val finGot = BooleanArray(n)
        val closed = BooleanArray(n)
        val window = IntArray(n) { WINDOW_SIZE }
        for (i in 0 until n) watch.open(KIND_TCP, 2 * i + 1, 80, 1, 2, 3, 4)
        input()
        for (k in 0 until n) {
            val s = incoming[k]
            s.end = object : StreamEnd {
                override fun write(data: ByteArray, off: Int, len: Int): Int {
                    val w = random.nextInt(len + 1)
                    for (j in 0 until w) assertEquals(pattern(received[k]++, 3), data[off + j])
                    return w
                }

                override fun read(out: ByteArray, off: Int, len: Int): Int {
                    if (local[k] == size) return -1
                    if (random.nextInt(4) == 0) return 0
                    val r = 1 + random.nextInt(min(len, size - local[k]))
                    for (j in 0 until r) out[off + j] = pattern(local[k]++, 5)
                    return r
                }

                override fun closed(code: Int) {
                    assertEquals(OK, code)
                    assertFalse(closed[k])
                    closed[k] = true
                }
            }
            s.accept()
        }
        var left = n
        var steps = 0
        while (left > 0) {
            assertTrue(++steps < 100000)
            val r = session.output(Session.PATH_LE)
            if (r != null)
                for (f in watch.read(r)) {
                    val k = f.id / 2
                    when (f.type) {
                        DATA -> {
                            assertTrue(f.data.size <= MAX_DATA)
                            for (b in f.data) assertEquals(pattern(got[k]++, 5), b)
                            unacked[k] += f.data.size
                            assertTrue(unacked[k] <= 65536)
                        }
                        WINDOW -> {
                            window[k] += f.data.get32(0)
                            assertTrue(window[k] <= WINDOW_SIZE)
                        }
                        FIN -> {
                            assertFalse(finGot[k])
                            finGot[k] = true
                        }
                        else -> assertEquals(OPEN_OK, f.type)
                    }
                }
            for (k in 0 until n) {
                if (watch.size >= 900) break
                if (unacked[k] > 0 && random.nextInt(3) == 0) {
                    watch.window(2 * k + 1, unacked[k])
                    unacked[k] = 0
                }
                val len = min(min(1 + random.nextInt(900), window[k]), size - sent[k])
                if (len > 0) {
                    val d = ByteArray(len) { pattern(sent[k]++, 3) }
                    window[k] -= len
                    watch.frame(DATA, 2 * k + 1, *d)
                } else if (sent[k] == size && !finSent[k]) {
                    finSent[k] = true
                    watch.frame(FIN, 2 * k + 1)
                }
            }
            if (!watch.isEmpty) input()
            left = 0
            for (s in ArrayList(mux.streams)) {
                left++
                s.readable()
                s.writable()
            }
        }
        for (k in 0 until n) {
            assertTrue(closed[k] && finGot[k])
            assertEquals(size, received[k])
            assertEquals(size, got[k])
        }
    }

    @Test
    fun violations() {
        watch.frame(PING, 0, *ByteArray(8))
        dies("no hello")
        watch = Watch()
        reset(2048)
        watch.frame(HELLO, 0, 2, 0, 1, 0, 0, 0, 1)
        dies("other version")
        watch = Watch()
        reset(2048)
        watch.hello(0, 1)
        dies("bad hello")
        fresh()
        watch.hello(1, 1)
        dies("unknown frame")
        opened()
        (incoming[0].end as LogEnd).take = 0
        repeat(WINDOW_SIZE / 1024) {
            watch.frame(DATA, 1, *ByteArray(1024))
            input()
        }
        watch.frame(DATA, 1, 0)
        dies("window exceeded")
        fresh()
        watch.open(KIND_TCP, 1, 80, 1, 2, 3, 4).frame(DATA, 1, 0)
        dies("data before the stream is open")
        opened()
        watch.frame(FIN, 1).frame(FIN, 1)
        dies("bad end")
        opened()
        watch.window(1, -1)
        dies("window overflow")
        opened()
        watch.frame(DATA, 1)
        dies("bad length")
        opened()
        watch.frame(DATA, 1, *ByteArray(1025))
        dies("bad length")
        opened()
        watch.frame(DGRAM, 1, *ByteArray(10))
        dies("datagram on a stream")
        opened()
        watch.frame(OPEN_OK, 1)
        dies("opened twice")
        opened()
        watch.open(KIND_TCP, 1, 80, 1, 2, 3, 4)
        dies("bad stream id")
        fresh()
        watch.open(KIND_TCP, 2, 80, 1, 2, 3, 4)
        dies("bad stream id")
        fresh()
        watch.frame(0x50, 0)
        dies("unknown frame")
        fresh()
        watch.frame(0x80, 0, *ByteArray(3))
        input()
        watch.frame(CLOSE, 0, 0)
        dies("closed by the watch")
        fresh()
        val r = watch.frame(PING, 0, *ByteArray(8)).record()
        r.put16(0, 12)
        try {
            session.input(Session.PATH_LE, r, 16)
        } catch (e: ProtocolException) {
            assertEquals("truncated frame", e.message)
            return
        }
        fail()
    }

    /** A larger window is granted to streams that are open, and to no others */
    @Test
    fun windowGrows() {
        fresh()
        mux.window = WINDOW_FAST
        watch.open(KIND_TCP, 1, 80, 1, 2, 3, 4).open(KIND_UDP, 3, 80, 1, 2, 3, 4)
        input()
        assertTrue(output().isEmpty())
        incoming[0].accept()
        incoming[1].accept()
        var f = output()
        assertEquals(3, f.size)
        assertEquals(WINDOW, f[2].type)
        assertEquals(WINDOW_FAST - WINDOW_SIZE, f[2].data.get32(0))
        // and shrinks by not being granted again
        mux.window = WINDOW_SIZE
        repeat(50) {
            watch.frame(DATA, 1, *ByteArray(1024))
            input()
        }
        assertTrue(output().isEmpty())
        repeat(6) {
            watch.frame(DATA, 1, *ByteArray(1024))
            input()
        }
        f = output()
        assertEquals(WINDOW_SIZE / 2, f[0].data.get32(0))
    }

    @Test
    fun lostRecord() {
        fresh()
        watch.frame(PING, 0, *ByteArray(8)).record()
        watch.frame(PING, 0, *ByteArray(8))
        dies("record lost")
    }

    @Test
    fun opens() {
        fresh()
        watch.open(KIND_TCP, 1, 443, 1, 2, 3, 4)
            .open(KIND_UDP, 3, 53, 0x20, 1, 0xd, 0xb8, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1)
            .openTest(KIND_SOURCE, 5, -1)
        input()
        assertEquals(listOf("incoming 1 [1, 2, 3, 4]:443",
            "incoming 2 [32, 1, 13, -72, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1]:53", "incoming 3 4294967295"), log)
        // no port, no such kind, odd addresses
        fresh()
        watch.open(KIND_TCP, 1, 0, 1, 2, 3, 4).open(9, 3, 80, 1, 2, 3, 4).open(KIND_TCP, 5, 80, 1, 2, 3)
            .frame(OPEN, 7).frame(OPEN, 9, KIND_SINK.toByte())
        input()
        assertTrue(log.isEmpty())
        var f = output()
        assertEquals(5, f.size)
        for (x in f) assertTrue(x.type == OPEN_FAIL && x.data[0].toInt() == DENIED)
        // the limit
        fresh()
        for (i in 0..STREAMS) watch.open(KIND_UDP, 2 * i + 1, 80, 1, 2, 3, 4)
        input()
        f = output()
        assertEquals(1, f.size)
        assertEquals(LIMIT, f[0].data[0].toInt())
    }

    @Test
    fun endings() {
        var s = opened()
        watch.frame(RESET, 1, ABORT.toByte()).frame(DATA, 1, *ByteArray(3))
        input()
        assertEquals(listOf("incoming 1 [1, 2, 3, 4]:80", "closed 7"), log)
        s.reset(ABORT)
        assertTrue(output().isEmpty())

        opened()
        (incoming[0].end as LogEnd).take = -1
        watch.frame(DATA, 1, *ByteArray(3)).frame(DATA, 1, *ByteArray(3))
        input()
        assertEquals("closed 7", log[1])
        assertEquals(2, log.size)
        assertEquals(RESET, output()[0].type)

        s = opened()
        s.refuse(REFUSED) // too late
        assertTrue(s.live)
        mux.shutdown(LINK)
        assertEquals("closed 8", log.last())
        assertTrue(mux.streams.isEmpty())
        assertNull(mux.openTest(KIND_SINK, 1, LogEnd()))

        fresh()
        val t = mux.openTest(KIND_SINK, 5, LogEnd())
        assertNotNull(t)
        assertEquals(0, t!!.id % 2)
        assertEquals(OPEN, output()[0].type)
        watch.frame(OPEN_FAIL, t.id, DENIED.toByte())
        input()
        assertEquals("opened 4", log[0])
        assertFalse(t.live)
    }

    @Test
    fun smallMtu() {
        watch = Watch()
        reset(512)
        watch.hello(65536, 32)
        input()
        output()
        assertFalse(mux.dnsReply(1, ByteArray(504)))
        assertTrue(mux.dnsReply(2, ByteArray(503)))
        assertEquals(512, session.output(Session.PATH_LE)!!.size)
        assertNull(session.output(Session.PATH_LE))
    }

    /** What nobody reads must not grow without end */
    @Test
    fun floods() {
        fresh()
        repeat(20000) {
            watch.frame(PING, 0, *ByteArray(8))
            input()
        }
        val n = output().size
        assertTrue("$n", n in 101..4999)
        fresh()
        try {
            repeat(20000) {
                watch.frame(OPEN, 1)
                input()
            }
        } catch (e: ProtocolException) {
            assertEquals("control queue full", e.message)
            return
        }
        fail()
    }

    /** Anything at all ends in an exception or not at all */
    @Test
    fun fuzz() = repeat(60000) {
        fresh()
        repeat(4) {
            val type = random.nextInt(18)
            val d = ByteArray(random.nextInt(if (random.nextBoolean()) 10 else 1100))
            random.nextBytes(d)
            if (type == OPEN && d.size > 3) {
                d[0] = random.nextInt(5).toByte()
                d[3] = 4
            }
            watch.frame(type, random.nextInt(6), *d)
            if (random.nextInt(3) == 0 && incoming.isNotEmpty()) incoming[random.nextInt(incoming.size)].accept()
        }
        val r = watch.record()
        repeat(random.nextInt(3)) { r[random.nextInt(r.size)] = random.nextInt().toByte() }
        try {
            var at = 0
            while (at < r.size) {
                val n = min(1 + random.nextInt(400), r.size - at)
                session.input(Session.PATH_LE, r.copyOfRange(at, at + n), n)
                at += n
                for (s in ArrayList(mux.streams)) {
                    if (random.nextBoolean()) s.readable()
                    if (random.nextBoolean()) s.writable()
                }
                while (session.output(Session.PATH_LE) != null) {
                    // all of it
                }
            }
        } catch (_: ProtocolException) {
        }
        mux.shutdown(LINK)
    }
}
