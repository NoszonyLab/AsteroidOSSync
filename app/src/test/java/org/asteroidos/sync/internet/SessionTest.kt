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

import org.asteroidos.sync.internet.Session.Companion.PATH_FAST
import org.asteroidos.sync.internet.Session.Companion.PATH_LE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.Random
import kotlin.math.min

/** Two sessions over a slow path and a fast one that breaks at any byte */
class SessionTest {
    private val random = Random(1)
    private val next = LongArray(2)
    private val expect = LongArray(2)
    private val held = arrayOfNulls<ByteArray>(4)
    private var open = false

    private fun session(side: Int) = Session(1024, 1, object : Mux.Events {
        override fun online() {}

        override fun incoming(stream: MuxStream, address: ByteArray?, port: Int, bytes: Long) {}

        override fun dns(id: Int, query: ByteArray) {}

        override fun pong(cookie: Long) = assertEquals(expect[side]++, cookie) // each once and in order
    }) { _, type, _ -> if (type == CONTROL_RESUME) open = false }

    private fun send(from: Session, side: Int, path: Int, to: ByteArrayOutputStream) {
        val slot = 2 * side + path
        val r = held[slot] ?: from.output(path) ?: return
        val n = if (path == PATH_LE) r.size else 1 + random.nextInt(r.size)
        to.write(r, 0, n)
        held[slot] = if (n == r.size) null else r.copyOfRange(n, r.size)
    }

    private fun receive(to: Session, path: Int, from: ByteArrayOutputStream) {
        val all = from.toByteArray()
        if (all.isEmpty()) return
        val n = 1 + random.nextInt(min(all.size, 3000))
        from.reset()
        from.write(all, n, all.size - n)
        to.input(path, all.copyOf(n), n)
    }

    @Test
    fun everyRecordOnce() {
        var ups = 0
        var downs = 0
        var resent = 0
        repeat(8) {
            val knows = booleanArrayOf(true, true)
            var attempt = 0
            open = false
            held.fill(null)
            next.fill(0)
            expect.fill(0)
            val side = Array(2) { session(it) }
            val le = Array(2) { ByteArrayOutputStream() }
            val fast = Array(2) { ByteArrayOutputStream() }
            var step = 0
            while (step < 40000 || expect[0] < next[0] || expect[1] < next[1]) {
                val busy = step < 40000
                assertTrue(step < 1000000)
                for (i in 0..1) if (busy && random.nextBoolean() && side[i].mux.ping(next[i])) next[i]++
                val idle = (0..1).all { knows[it] && !side[it].isFast && !side[it].isResuming }
                if (busy && !open && idle && random.nextInt(300) == 0) {
                    attempt = attempt % 255 + 1
                    for (i in 0..1) {
                        side[i].attempt = attempt
                        side[i].fastOpen()
                        side[i].fastUp()
                        fast[i].reset()
                        held[2 * i + PATH_FAST] = null
                    }
                    open = true
                    ups++
                }
                if (open && random.nextInt(if (busy) 1000 else 60) == 0) {
                    open = false
                    knows.fill(false)
                    downs++
                }
                for (i in 0..1)
                    if (!open && !knows[i] && random.nextInt(20) == 0) {
                        knows[i] = true
                        side[i].fastDown()
                    }
                if (random.nextInt(3) == 0)
                    for (i in 0..1) {
                        send(side[i], i, PATH_LE, le[i])
                        receive(side[1 - i], PATH_LE, le[i])
                    }
                for (i in 0..1) {
                    if (!open) break
                    send(side[i], i, PATH_FAST, fast[i])
                    receive(side[1 - i], PATH_FAST, fast[i])
                }
                step++
            }
            resent += side[0].resent + side[1].resent
        }
        assertTrue(ups > 50 && downs > 50 && resent > 50)
    }

    @Test
    fun tooMuchAhead() {
        val s = session(0)
        s.attempt = 1
        s.fastUp()
        val r = ByteArray(RECORD_HEADER + 1000)
        r.put16(0, 1000)
        for (i in 1 until 1000) {
            r.put16(2, i)
            try {
                s.input(PATH_FAST, r, r.size)
            } catch (e: ProtocolException) {
                assertEquals("too much ahead", e.message)
                assertTrue(i in 101..199)
                return
            }
        }
        fail()
    }

    /** Out of order around the 2^31st record */
    @Test
    fun manyRecords() {
        val s = session(0)
        val watch = Watch()
        s.setDelivered(Int.MAX_VALUE - 2)
        s.attempt = 1
        s.fastUp()
        watch.hello(65536, 32)
        val records = List(8) {
            if (it > 0) watch.frame(PONG, 0, 0, 0, 0, 0, 0, 0, 0, (it - 1).toByte())
            watch.record()
        }
        for (i in listOf(0, 2, 3, 4, 5, 6, 7, 1)) s.input(PATH_FAST, records[i], records[i].size)
        assertEquals(7, expect[0])
    }

    private fun Session.setDelivered(n: Int) = Session::class.java.getDeclaredField("delivered").run {
        isAccessible = true
        setInt(this@setDelivered, n)
    }

    /** Anything on both paths ends in an exception or not at all */
    @Test
    fun fuzz() = repeat(100000) {
        val s = session(0)
        if (random.nextBoolean()) s.attempt = 1
        if (random.nextBoolean()) s.fastUp()
        try {
            repeat(6) {
                val r = ByteArray(4 + 1 + random.nextInt(40))
                random.nextBytes(r)
                r.put16(0, (if (random.nextBoolean()) RECORD_CONTROL else 0) or (r.size - 4))
                r.put16(2, random.nextInt(3))
                r[4] = random.nextInt(20).toByte()
                s.input(random.nextInt(2), r, if (random.nextInt(8) == 0) random.nextInt(r.size) else r.size)
                if (random.nextInt(5) == 0) s.fastDown()
                s.output(random.nextInt(2))
            }
        } catch (_: ProtocolException) {
        }
    }
}
