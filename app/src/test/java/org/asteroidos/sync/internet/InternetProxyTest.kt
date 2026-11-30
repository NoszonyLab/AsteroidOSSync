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

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.Random
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.experimental.xor
import kotlin.math.max

/** The proxy with real sockets, and a watch at the other end of a pipe */
class InternetProxyTest {
    private val watch = Watch()
    private val toPhone = PipedInputStream(1 shl 16)
    private val fromPhone = LinkedBlockingQueue<ByteArray>()
    private val frames = ArrayDeque<Watch.Frame>()
    private val ended = CountDownLatch(1)
    private val activity = LinkedBlockingQueue<Boolean>()
    private lateinit var pipe: PipedOutputStream
    private lateinit var server: ServerSocket
    private lateinit var proxy: InternetProxy
    @Volatile private var allowed = true
    @Volatile private var net = true
    @Volatile private var metered = false
    @Volatile private var remaining = 1L shl 20
    @Volatile private var answer: ByteArray? = null
    @Volatile private var cause: Throwable? = null
    @Volatile private var fastAllowed = true
    @Volatile private var saving = false
    @Volatile private var fastListener: FastPath.Listener? = null

    private val fastPath = object : FastPath {
        override val isAllowed: Boolean
            get() = fastAllowed

        override val isPowerSaving: Boolean
            get() = saving

        override fun open(listener: FastPath.Listener): Boolean {
            fastListener = listener
            return true
        }

        override fun channel() = 7

        override fun close() {
            fastListener = null
        }
    }

    private val transport = object : Transport {
        override fun read(buf: ByteArray) = toPhone.read(buf)

        override fun write(data: ByteArray) {
            fromPhone.add(data)
        }

        override fun mtu() = 2048

        override fun close() = pipe.close()
    }

    private val uplink = object : Uplink {
        override val isOnline: Boolean
            get() = net

        override val isMetered: Boolean
            get() = metered

        override fun remaining() = this@InternetProxyTest.remaining

        @Synchronized
        override fun used(bytes: Int, metered: Boolean) {
            if (metered) this@InternetProxyTest.remaining -= bytes
        }

        override fun resolve(query: ByteArray, answer: Uplink.Answer) {
            answer.onAnswer(this@InternetProxyTest.answer)
            answer.onAnswer(this@InternetProxyTest.answer) // a resolver that calls twice does no harm
        }
    }

    private val policy = object : AddressPolicy(object : Settings {
        override fun allowLan() = false

        override fun isOwn(address: InetAddress) = false
    }) {
        override fun isAllowed(a: InetAddress) = allowed
    }

    private val listener = object : InternetProxy.Listener {
        override fun onOnline() {}

        override fun onActive(active: Boolean) {
            activity.add(active)
        }

        override fun onEnded(cause: Throwable?) {
            this@InternetProxyTest.cause = cause
            ended.countDown()
        }
    }

    @Before
    fun start() {
        pipe = PipedOutputStream(toPhone)
        server = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        proxy = InternetProxy(transport, uplink, policy, fastPath, listener)
        proxy.start()
        watch.hello(65536, 32)
        send()
        expect(HELLO)
    }

    @After
    fun stop() {
        proxy.stop()
        assertTrue(ended.await(5, TimeUnit.SECONDS))
        server.close()
    }

    private fun send() = send(watch.record())

    private fun send(record: ByteArray) {
        pipe.write(record)
        pipe.flush()
    }

    /** The next frame of this type; null if it does not come */
    private fun next(type: Int, seconds: Int = 5): Watch.Frame? {
        val end = System.nanoTime() + seconds * 1_000_000_000L
        while (true) {
            while (frames.isNotEmpty()) {
                val f = frames.removeFirst()
                if (f.type == type) return f
            }
            val r = fromPhone.poll(max(1, end - System.nanoTime()), TimeUnit.NANOSECONDS) ?: return null
            frames.addAll(watch.read(r))
        }
    }

    private fun expect(type: Int, seconds: Int = 5): Watch.Frame {
        val f = next(type, seconds)
        assertNotNull(f)
        return f!!
    }

    private fun connect(id: Int): Socket {
        watch.open(KIND_TCP, id, server.localPort, 127, 0, 0, 1)
        send()
        val s = server.accept()
        expect(OPEN_OK)
        return s
    }

    private fun random(seed: Long, size: Int) = ByteArray(size).also { Random(seed).nextBytes(it) }

    /** In a thread of its own, until somebody closes it */
    private fun write(s: Socket, data: ByteArray, close: Boolean = true) = thread {
        try {
            s.getOutputStream().write(data)
            if (close) s.close()
        } catch (_: IOException) {
        }
    }

    @Test
    fun bothWays() {
        val s = connect(1)
        watch.frame(DATA, 1, *"question".toByteArray()).frame(FIN, 1)
        send()
        val buf = ByteArray(100)
        assertEquals(8, s.getInputStream().read(buf))
        assertEquals(-1, s.getInputStream().read(buf))
        val big = random(1, 200000)
        val t = write(s, big)
        val got = ByteArrayOutputStream()
        while (got.size() < big.size) {
            val f = expect(DATA)
            got.write(f.data)
            watch.window(1, f.data.size)
            send()
        }
        expect(FIN)
        assertArrayEquals(big, got.toByteArray())
        t.join()
        assertEquals(true, activity.poll())
        // the radio is let go of when nothing happens any more
        assertEquals(false, activity.poll(8, TimeUnit.SECONDS))
    }

    /** A server that sends more than the watch takes waits */
    @Test
    fun window() {
        write(connect(1), ByteArray(4 shl 20), close = false)
        Thread.sleep(1500)
        var n = 0
        while (true) {
            for (f in watch.read(fromPhone.poll() ?: break)) if (f.type == DATA) n += f.data.size
        }
        assertEquals(65536, n)
    }

    private fun assertCode(code: Int, f: Watch.Frame) = assertEquals(code, f.data[0].toInt())

    @Test
    fun refusals() {
        val port = ServerSocket(0).use { it.localPort }
        watch.open(KIND_TCP, 1, port, 127, 0, 0, 1)
        send()
        assertCode(REFUSED, expect(OPEN_FAIL))
        allowed = false
        watch.open(KIND_TCP, 3, port, 127, 0, 0, 1).open(KIND_UDP, 5, port, 127, 0, 0, 1)
        send()
        assertCode(DENIED, expect(OPEN_FAIL))
        assertCode(DENIED, expect(OPEN_FAIL))
        allowed = true
        net = false
        watch.open(KIND_TCP, 7, port, 127, 0, 0, 1)
        send()
        assertCode(UNREACHABLE, expect(OPEN_FAIL))
        net = true
        metered = true
        remaining = 0
        watch.open(KIND_TCP, 9, port, 127, 0, 0, 1)
        send()
        assertCode(POLICY_ONLINE or POLICY_METERED, expect(POLICY))
        assertCode(QUOTA, expect(OPEN_FAIL))
    }

    /** The limit counts in the middle of a transfer as well */
    @Test
    fun quota() {
        metered = true
        remaining = 20000
        write(connect(1), ByteArray(1 shl 20), close = false)
        expect(RESET)
        assertTrue("$remaining", remaining > -MAX_DATA)
    }

    @Test
    fun serverGoesAway() {
        val s = connect(1)
        s.setSoLinger(true, 0)
        s.close()
        expect(RESET)
    }

    /** A proxy of its own, and how it ended */
    private fun endOf(transport: Transport, whenQuiet: () -> Unit = {}): LinkedBlockingQueue<Throwable> {
        val causes = LinkedBlockingQueue<Throwable>()
        InternetProxy(transport, uplink, policy, null, object : InternetProxy.Listener {
            override fun onOnline() {}

            override fun onActive(active: Boolean) {
                if (!active) whenQuiet()
            }

            override fun onEnded(cause: Throwable?) {
                causes.add(cause ?: IOException("stopped"))
            }
        }).start()
        return causes
    }

    /** Sockets of some phones throw more than they should */
    @Test
    fun transportThrows() {
        val read = endOf(object : Transport {
            override fun read(buf: ByteArray) = throw NullPointerException("read")

            override fun write(data: ByteArray) {}

            override fun mtu() = 2048

            override fun close() {}
        })
        val forever = CountDownLatch(1)
        val write = endOf(object : Transport {
            override fun read(buf: ByteArray): Int {
                forever.await()
                return -1
            }

            override fun write(data: ByteArray) = throw NullPointerException("write")

            override fun mtu() = 2048

            override fun close() = forever.countDown()
        })
        assertEquals("read", read.poll(5, TimeUnit.SECONDS)?.message)
        assertEquals("write", write.poll(5, TimeUnit.SECONDS)?.message)
    }

    /** Whoever is told at the end and throws does not keep the others from being told */
    @Test
    fun listenerThrows() {
        val records = Watch()
        val toPhone = PipedOutputStream()
        val input = PipedInputStream(toPhone, 1 shl 16)
        val closed = CountDownLatch(1)
        val ended = endOf(object : Transport {
            override fun read(buf: ByteArray) = input.read(buf)

            override fun write(data: ByteArray) {}

            override fun mtu() = 2048

            override fun close() = closed.countDown()
        }) { throw IllegalStateException("listener") }
        toPhone.write(records.hello(65536, 32).record())
        toPhone.write(records.frame(DNS, 1, *ByteArray(30)).record())
        // the end in the middle of a transfer
        toPhone.write(records.frame(0x50, 0).record())
        toPhone.flush()
        assertEquals("unknown frame", ended.poll(5, TimeUnit.SECONDS)?.message)
        assertTrue(closed.await(5, TimeUnit.SECONDS))
    }

    @Test
    fun closeThrows() {
        val ended = endOf(object : Transport {
            override fun read(buf: ByteArray) = throw IOException("gone")

            override fun write(data: ByteArray) {}

            override fun mtu() = 2048

            override fun close() = throw NullPointerException("close")
        })
        assertEquals("gone", ended.poll(5, TimeUnit.SECONDS)?.message)
    }

    /** A result that throws while everything is closed; the sockets are closed all the same */
    @Test
    fun resultThrows() {
        val s = connect(1)
        proxy.speed(true, 1000) { _, _ -> throw IllegalStateException("result") }
        expect(OPEN)
        proxy.stop()
        assertTrue(ended.await(5, TimeUnit.SECONDS))
        s.soTimeout = 5000
        try {
            assertEquals(-1, s.getInputStream().read())
        } catch (_: SocketException) {
            // reset
        }
        assertEquals("result", cause?.message)
    }

    /** Servers are told when the link to the watch breaks */
    @Test
    fun linkDrops() {
        val s = connect(1)
        pipe.close()
        assertTrue(ended.await(5, TimeUnit.SECONDS))
        assertNotNull(cause)
        s.soTimeout = 5000
        try {
            assertEquals(-1, s.getInputStream().read())
        } catch (_: SocketException) {
            // reset
        }
    }

    @Test
    fun protocolErrorEnds() {
        watch.frame(0x50, 0)
        send()
        assertTrue(ended.await(5, TimeUnit.SECONDS))
        assertEquals("unknown frame", cause!!.message)
    }

    @Test
    fun dns() {
        val query = ByteArray(30)
        query.put16(0, 0x1234)
        answer = ByteArray(300)
        watch.frame(DNS, 9, *query)
        send()
        var f = expect(DNS_REPLY)
        assertEquals(9, f.id)
        assertEquals(300, f.data.size)
        assertEquals(0x12, f.data[0].toInt())
        // too long for a packet
        answer = ByteArray(3000)
        watch.frame(DNS, 10, *query)
        send()
        f = expect(DNS_REPLY)
        assertEquals(12, f.data.size)
        assertEquals(2, f.data[2].toInt() and 2)
        // no answer
        answer = null
        watch.frame(DNS, 11, *query)
        send()
        f = expect(DNS_REPLY)
        assertEquals(11, f.id)
        assertEquals(2, f.data[3].toInt() and 15)
        assertEquals(0x34, f.data[1].toInt())
    }

    @Test
    fun speedTests() {
        watch.openTest(KIND_SOURCE, 1, 5000)
        send()
        var n = 0
        while (n < 5000) n += expect(DATA).data.size
        expect(FIN)
        watch.frame(FIN, 1).openTest(KIND_SINK, 3, 3000)
        send()
        expect(OPEN_OK)
        watch.frame(DATA, 3, *ByteArray(1000)).frame(FIN, 3)
        send()
        expect(FIN)
        watch.openTest(KIND_SOURCE, 5, -1)
        send()
        assertCode(DENIED, expect(OPEN_FAIL))

        val result = LinkedBlockingQueue<Long>()
        proxy.speed(true, 2500) { bytes, _ -> result.add(bytes) }
        val open = expect(OPEN)
        watch.frame(OPEN_OK, open.id)
        send()
        expect(FIN)
        watch.frame(FIN, open.id)
        send()
        assertEquals(2500L, result.poll(5, TimeUnit.SECONDS))
        proxy.ping { result.add(it) }
        watch.frame(PONG, 0, *expect(PING).data)
        send()
        assertNotNull(result.poll(5, TimeUnit.SECONDS))
        assertNull(result.poll())
    }

    /** Less than nothing: refused before anything is sent */
    @Test
    fun speedOfNothing() {
        val result = LinkedBlockingQueue<Long>()
        for (toWatch in listOf(true, false)) proxy.speed(toWatch, -5) { bytes, _ -> result.add(bytes) }
        assertEquals(listOf(-1L, -1L), List(2) { result.poll(5, TimeUnit.SECONDS) })
        assertNull(next(OPEN, 1))
    }

    /** The other end of a fast path */
    private inner class Classic : Transport {
        private val input = PipedInputStream(1 shl 16)
        private val output = PipedOutputStream(input)
        val out = LinkedBlockingQueue<ByteArray>()
        @Volatile var closed = false
            private set

        fun send(record: ByteArray) {
            output.write(record)
            output.flush()
        }

        fun next(type: Int): Watch.Frame? {
            val end = System.nanoTime() + 3_000_000_000L
            while (true) {
                val r = out.poll(max(1, end - System.nanoTime()), TimeUnit.NANOSECONDS) ?: return null
                for (f in watch.read(r)) {
                    if (f.type == type) return f
                    frames.add(f)
                }
            }
        }

        override fun read(buf: ByteArray) = input.read(buf)

        override fun write(data: ByteArray) {
            if (closed) throw IOException("closed")
            out.add(data)
        }

        override fun mtu() = 1000

        override fun close() {
            closed = true
            output.close()
        }
    }

    private fun ask(attempt: Int): ByteArray {
        send(watch.control(CONTROL_REQUEST, attempt.toByte()))
        val f = expect(-CONTROL_OFFER)
        assertCode(attempt, f)
        assertEquals(2 + TOKEN, f.data.size)
        assertEquals(7, f.data[1 + TOKEN].toInt())
        return f.data.copyOf(1 + TOKEN)
    }

    private fun fast(attempt: Int): Classic {
        val offer = ask(attempt)
        val c = Classic()
        fastListener!!.onAccepted(c)
        c.send(watch.control(CONTROL_HELLO, *offer))
        assertNotNull(c.next(-CONTROL_READY))
        return c
    }

    private fun waitClosed(c: Classic) {
        for (i in 0 until 50) if (!c.closed) Thread.sleep(50)
        assertTrue(c.closed)
    }

    /** A transfer goes on over the fast path, and after it has broken over the old one, with every byte once */
    @Test
    fun fastAndBack() {
        val s = connect(1)
        val big = random(2, 600000)
        val t = write(s, big)
        drain(fromPhone, 40000)
        val c = fast(1)
        Thread.sleep(300) // the last of the old path
        drain(fromPhone, 0)
        watch.window(1, 250000)
        c.send(watch.record())
        val le = watch.data.size()
        // no more than that is sent without a confirmation
        drain(c.out, le + 60000)
        Thread.sleep(300)
        drain(c.out, 0)
        assertTrue("${watch.data.size() - le}", watch.data.size() <= le + 65536 + RECORD_SEND)
        while (watch.data.size() < 200000) {
            c.send(watch.control(CONTROL_ACK))
            drain(c.out, watch.data.size() + 1)
        }
        assertTrue(fromPhone.isEmpty() && watch.data.size() > le + 100000)
        // breaks; some of what was sent on it never arrives
        watch.again = true
        c.close()
        c.out.clear()
        pipe.write(watch.control(CONTROL_RESUME, 1))
        watch.window(1, 400000)
        send()
        drain(fromPhone, big.size)
        assertArrayEquals(big, watch.data.toByteArray())
        t.join()
    }

    private fun drain(from: LinkedBlockingQueue<ByteArray>, until: Int) {
        while (if (until == 0) !from.isEmpty() else watch.data.size() < until) {
            val r = from.poll(5, TimeUnit.SECONDS)
            assertNotNull("${watch.data.size()}", r)
            watch.read(r!!)
        }
    }

    /** Others may connect, and say what they want */
    @Test
    fun fastStrangers() {
        val offer = ask(1)
        val listener = fastListener!!
        val silent = Classic()
        val junk = Classic()
        val guess = Classic()
        val control = Classic()
        listener.onAccepted(silent)
        listener.onAccepted(junk) // takes its place
        waitClosed(silent)
        junk.send("GET / HTTP/1.0\r\n\r\n".toByteArray())
        waitClosed(junk)
        val wrong = offer.clone()
        wrong[5] = wrong[5] xor 1
        listener.onAccepted(guess)
        guess.send(watch.control(CONTROL_HELLO, *wrong))
        waitClosed(guess)
        assertTrue(guess.out.isEmpty())
        listener.onAccepted(control)
        control.send(watch.control(CONTROL_REQUEST, 7))
        waitClosed(control)
        // the session has not suffered and the watch still gets through
        val c = Classic()
        listener.onAccepted(c)
        c.send(watch.control(CONTROL_HELLO, *offer))
        assertNotNull(c.next(-CONTROL_READY))
        // the same token a second time is nothing
        val again = Classic()
        listener.onAccepted(again)
        waitClosed(again)
        assertEquals(1, ended.count)
    }

    @Test
    fun fastRefused() {
        saving = true
        send(watch.control(CONTROL_REQUEST, 1))
        assertEquals(REFUSE_POWER_SAVING, expect(-CONTROL_REFUSE).data[1].toInt())
        saving = false
        fastAllowed = false
        send(watch.control(CONTROL_REQUEST, 2))
        assertEquals(REFUSE_OFF, expect(-CONTROL_REFUSE).data[1].toInt())
        assertNull(fastListener)
    }

    /** Given up when the phone begins to save power */
    @Test
    fun fastSaving() {
        val c = fast(3)
        saving = true
        assertCode(3, expect(-CONTROL_RESUME))
        waitClosed(c)
        // nothing new is sent before the watch has confirmed
        watch.frame(PING, 0, *ByteArray(8))
        send()
        Thread.sleep(300)
        assertTrue(fromPhone.isEmpty())
        send(watch.control(CONTROL_RESUME, 3))
        expect(PONG)
    }

    /** The watch gave up and wants to know that the phone knows */
    @Test
    fun fastCancelled() {
        ask(4)
        pipe.write(watch.control(CONTROL_CANCEL, 4))
        pipe.write(watch.control(CONTROL_RESUME, 4))
        send(watch.control(CONTROL_RESUME, 3)) // not of this attempt
        expect(-CONTROL_RESUME)
        Thread.sleep(200)
        assertNull(fastListener)
        assertTrue(fromPhone.isEmpty() && frames.isEmpty())
        fast(5)
    }

    /** Takes what is sent and confirms nothing: given up, and everything comes over LE */
    @Test
    fun fastStalls() {
        watch.again = true
        val s = connect(1)
        val big = random(3, 150000)
        val c = fast(1)
        watch.window(1, 200000)
        c.send(watch.record())
        write(s, big)
        val start = System.nanoTime()
        expect(-CONTROL_RESUME, 15)
        assertTrue((System.nanoTime() - start) / 1000000 < 12000)
        waitClosed(c)
        send(watch.control(CONTROL_RESUME, 1))
        drain(fromPhone, big.size)
        assertArrayEquals(big, watch.data.toByteArray())
    }

    /** Nothing moves, and the watch sleeps instead of closing it */
    @Test
    fun fastQuiet() {
        val c = fast(1)
        val start = System.nanoTime()
        expect(-CONTROL_RESUME, 25)
        assertTrue((System.nanoTime() - start) / 1000000 > 15000)
        waitClosed(c)
        assertEquals(1, ended.count)
    }

    /** Somebody who connects at the very end */
    @Test
    fun fastAcceptedTooLate() {
        ask(1)
        val listener = fastListener!!
        proxy.stop()
        assertTrue(ended.await(5, TimeUnit.SECONDS))
        val c = Classic()
        listener.onAccepted(c)
        waitClosed(c)
    }

    /** The end of a transfer is confirmed as well, without more to come */
    @Test
    fun fastConfirmsTheRest() {
        val c = fast(1)
        drain(fromPhone, 0)
        watch.frame(PING, 0, *ByteArray(8))
        c.send(watch.record())
        assertNotNull(c.next(PONG))
        assertNotNull(c.next(-CONTROL_ACK))
    }
}
