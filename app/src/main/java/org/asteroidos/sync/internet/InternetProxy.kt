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

import java.io.Closeable
import java.io.IOException
import java.net.ConnectException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.UnknownHostException
import java.nio.ByteBuffer
import java.nio.channels.DatagramChannel
import java.nio.channels.SelectionKey
import java.nio.channels.Selector
import java.nio.channels.SocketChannel
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.min

/**
 * Opens connections for the watch. One thread owns the protocol and the
 * sockets, two more for each transport do its blocking reads and writes.
 */
internal class InternetProxy(
    transport: Transport,
    private val uplink: Uplink,
    private val policy: AddressPolicy,
    private val fastPath: FastPath?,
    private val listener: Listener,
) : Mux.Events, Session.Control {
    interface Listener {
        fun onOnline()

        /** Traffic, or none for a while */
        fun onActive(active: Boolean)

        /** The fast path has come, or gone */
        fun onFast(fast: Boolean) {}

        /** What a transfer waits or has waited for */
        fun onStats(text: String) {}

        /** Last call; null after stop(), unless somebody who was told threw something */
        fun onEnded(cause: Throwable?)
    }

    fun interface PingResult {
        fun onPing(micros: Long)
    }

    fun interface SpeedResult {
        /** -1 bytes when the test failed */
        fun onSpeed(bytes: Long, millis: Long)
    }

    private class Ping(val result: PingResult) {
        val sent = System.nanoTime()
    }

    private val tasks = ConcurrentLinkedQueue<Runnable>()
    private val accepted = ConcurrentLinkedQueue<Transport>()
    @Volatile private var over = false
    private val stopping = AtomicBoolean()
    @Volatile private var cause: Throwable? = null
    private val thread = Thread({ loop() }, "internet")

    private val selector = Selector.open()
    private val session =
        Session(transport.mtu(), if (fastPath != null) FEATURE_FAST or FEATURE_ACKS else 0, this, this)
    private val mux = session.mux
    private val pipe = Pipe(transport, Session.PATH_LE)

    /** A second connection: first a candidate, then the fast path */
    private var fast: Pipe? = null
    private var fastListening = false
    private var fastOpen = false
    private var fastUntil = 0L
    private var fastCheck = 0L
    private var fastSince = 0L
    private var tick = 0L
    private var progress = 0L
    private var confirmed = 0L
    private var windowConfirmed = 0L
    private var ticks = 0
    private var busyTicks = 0
    private var token: ByteArray? = null
    private var toldFast = false

    private val started = now()
    private var lastTraffic = 0L
    private var active = false
    private var activeSince = 0L
    private var accounted = 0L
    private var nextLine = 0L
    private var lineLe = 0L
    private var lineFast = 0L
    private var starvedMs = 0L
    private var statWritten = 0L
    private var statWriteMs = 0L
    private var statStarvedMs = 0L
    private var queries = 0
    private var sentPolicy = -1
    private var cookie = 0L
    private val pings = HashMap<Long, Ping>()

    /** A transport with its threads */
    private inner class Pipe(val transport: Transport, val path: Int) {
        val incoming = ArrayBlockingQueue<ByteArray>(16)
        val outgoing = ArrayBlockingQueue<ByteArray>(2)
        @Volatile var broken: Throwable? = null
            private set
        @Volatile private var closed = false

        /** Since when the transport has not taken what was written, 0 if it has */
        @Volatile var writing = 0L
            private set
        @Volatile var writeMs = 0L
            private set
        @Volatile var written = 0L
            private set
        private val reader = Thread({ readLoop() }, "internet-rx").apply { isDaemon = true }
        private val writer = Thread({ writeLoop() }, "internet-tx").apply { isDaemon = true }

        val isWorkPending: Boolean
            get() = !incoming.isEmpty() || (session.isPending(path) && outgoing.remainingCapacity() > 0)

        fun start() {
            reader.start()
            writer.start()
        }

        private fun fail(cause: Throwable) {
            if (broken == null) broken = cause
            selector.wakeup()
        }

        private fun readLoop() {
            val buf = ByteArray(8192)
            try {
                while (!closed) {
                    val n = transport.read(buf)
                    if (n < 0) throw IOException("disconnected")
                    incoming.put(buf.copyOf(n))
                    selector.wakeup()
                }
            } catch (e: IOException) {
                fail(e)
            } catch (e: RuntimeException) {
                fail(e)
            } catch (_: InterruptedException) {
            }
        }

        private fun writeLoop() {
            try {
                while (!closed) {
                    val data = outgoing.take()
                    val since = now()
                    writing = since
                    transport.write(data)
                    writing = 0
                    writeMs += now() - since
                    written += data.size
                    selector.wakeup()
                }
            } catch (e: IOException) {
                fail(e)
            } catch (e: RuntimeException) {
                fail(e)
            } catch (_: InterruptedException) {
            }
        }

        fun close() {
            closed = true
            // the system can take its time, the other transport must not wait for it
            if (path == Session.PATH_FAST) Thread({ closeQuietly(transport) }, "internet-close").start()
            else closeQuietly(transport)
            reader.interrupt()
            writer.interrupt()
        }
    }

    fun start() {
        thread.start()
        pipe.start()
    }

    /** From any thread; returns at once */
    fun stop() = stop(null)

    private fun stop(why: Throwable?) {
        if (!stopping.compareAndSet(false, true)) return
        cause = why
        selector.wakeup()
    }

    private fun post(task: Runnable) {
        tasks.add(task)
        selector.wakeup()
    }

    private fun loop() {
        try {
            while (!stopping.get()) step()
        } catch (e: IOException) {
            stop(e)
        } catch (e: RuntimeException) {
            stop(e)
        }
        ending { mux.shutdown(LINK) }
        for (key in selector.keys()) closeQuietly(key.channel())
        closeFast()
        over = true
        closeAccepted()
        closeQuietly(selector)
        pipe.close()
        if (active) ending { listener.onActive(false) }
        listener.onEnded(cause)
    }

    /** What those who are told throw does not keep the rest from ending */
    private inline fun ending(tell: () -> Unit) {
        try {
            tell()
        } catch (e: RuntimeException) {
            if (cause == null) cause = e
        }
    }

    private fun step() {
        while (true) (tasks.poll() ?: break).run()
        while (true) accepted(accepted.poll() ?: break)
        stepFast()
        stepPipe(pipe)
        if (pipe.broken != null && pipe.incoming.isEmpty()) {
            stop(pipe.broken)
            return
        }
        val now = now()
        if (!mux.isOnline && now - started > HELLO_MS) throw IOException("no hello")
        val connecting = expire(now)
        if (active && !connecting && queries == 0 && now - lastTraffic >= QUIET_MS) {
            active = false
            listener.onActive(false)
            stats(now)
        }
        account(now)
        testLine(now)
        for (s in mux.streams) (s.end as? SocketEnd)?.arm()

        val fast = fast
        when {
            !tasks.isEmpty() || !accepted.isEmpty() || pipe.isWorkPending || (fast != null && fast.isWorkPending) ->
                selector.selectNow()
            !mux.isOnline || active || fast != null || fastListening || session.isResuming -> selector.select(500)
            !mux.streams.isEmpty() -> selector.select(30000)
            else -> selector.select() // nothing has a deadline
        }
        val selected = selector.selectedKeys().iterator()
        while (selected.hasNext()) {
            val key = selected.next()
            selected.remove()
            if (key.isValid) (key.attachment() as SocketEnd).ready(key)
        }
    }

    /** The time since the last step belongs to what is true now */
    private fun account(now: Long) {
        val since = now - accounted
        accounted = now
        if (since <= 2000 && !session.isFast && pipe.outgoing.remainingCapacity() > 0 && mux.isStarved)
            starvedMs += since
    }

    /** A line a second while a test runs */
    private fun testLine(now: Long) {
        val test = mux.streams.any { it.kind == KIND_SOURCE || it.kind == KIND_SINK }
        if (!test || now < nextLine) return
        nextLine = now + 1000
        val classic = fast?.written ?: 0
        listener.onStats("test: out LE ${pipe.written - lineLe}, classic ${max(0, classic - lineFast)}" +
                " bytes; unconfirmed ${session.unacked}${if (mux.isStarved) ", no window" else ""}" +
                waiting(" LE", pipe, now) + waiting(" classic", fast, now))
        lineLe = pipe.written
        lineFast = classic
    }

    private fun waiting(name: String, pipe: Pipe?, now: Long): String {
        val since = pipe?.writing ?: 0
        return if (since != 0L) ",$name takes nothing for ${now - since} ms" else ""
    }

    private fun stats(now: Long) {
        val written = pipe.written - statWritten
        val writing = pipe.writeMs - statWriteMs
        if (written >= 20000)
            listener.onStats("LE: $written bytes, $writing ms until the link took them, " +
                    "${starvedMs - statStarvedMs} ms without window, in ${lastTraffic - activeSince} ms")
        statWritten = pipe.written
        statWriteMs = pipe.writeMs
        statStarvedMs = starvedMs
    }

    private fun stepPipe(pipe: Pipe) {
        while (true) {
            val data = pipe.incoming.poll() ?: break
            session.input(pipe.path, data, data.size)
        }
        while (pipe.outgoing.remainingCapacity() > 0) pipe.outgoing.add(session.output(pipe.path) ?: break)
    }

    // The fast path

    private fun stepFast() {
        val now = now()
        val pipe = fast
        if (pipe != null) {
            val known = session.isFast
            try {
                // what it has brought before it broke counts
                while (pipe === fast) {
                    val data = pipe.incoming.poll() ?: break
                    session.input(pipe.path, data, data.size)
                }
                if (pipe === fast) {
                    stepPipe(pipe)
                    if (pipe.broken != null || (session.isFast && (isFastUnwanted(now) || isFastUseless(pipe, now))))
                        dropFast()
                }
            } catch (e: ProtocolException) {
                if (known) throw e
                // it was not the watch
                dropFast()
            }
        }
        if (session.isFast != toldFast) {
            toldFast = session.isFast
            listener.onFast(toldFast)
        }
        if (fastUntil != 0L && now >= fastUntil) {
            if (session.isResuming) throw IOException("the watch does not take over from the fast path")
            closeFast()
        }
    }

    /** Nothing gets through, or so little that the old path is as good */
    private fun isFastUseless(pipe: Pipe, now: Long): Boolean {
        if (now < tick) return false
        tick = now + FAST_TICK_MS
        session.confirm()
        val sofar = session.confirmed
        val busy = pipe.outgoing.remainingCapacity() == 0 || session.unacked >= 32768
        if (sofar != confirmed || session.unacked == 0) progress = now
        confirmed = sofar
        if (now - fastSince < FAST_GRACE_MS && sofar == windowConfirmed) {
            // the old path may still have to bring what comes first
            progress = now
            return false
        }
        val acks = (mux.peerFeatures and FEATURE_ACKS) != 0
        if (now - progress >= FAST_STALL_MS && (acks || session.unacked >= 16384)) {
            listener.onStats("fast path given up, nothing confirmed for ${now - progress} ms")
            return true
        }
        if (busy) busyTicks++
        if (++ticks < FAST_WINDOW_TICKS) return false
        val slow = busyTicks >= FAST_WINDOW_TICKS * 8 / 10 &&
                sofar - windowConfirmed < FAST_MIN_RATE.toLong() * FAST_TICK_MS * FAST_WINDOW_TICKS
        if (slow) listener.onStats("fast path given up, ${sofar - windowConfirmed} bytes in 5 s")
        busyTicks = 0
        ticks = 0
        windowConfirmed = sofar
        return slow
    }

    private fun isFastUnwanted(now: Long): Boolean {
        if (now < fastCheck) return false
        fastCheck = now + FAST_CHECK_MS
        return fastPath == null || fastPath.isPowerSaving || !fastPath.isAllowed ||
                now - lastTraffic >= FAST_QUIET_MS
    }

    /** The connection, but not the wait for another one */
    private fun dropFast() {
        if (session.isFast) {
            closeFast()
        } else {
            fast?.close()
            fast = null
        }
    }

    /** Whatever there is of one */
    private fun closeFast() {
        fastUntil = 0
        token = null
        fastListening = false
        if (fastOpen) {
            fastOpen = false
            fastPath?.close()
        }
        fast?.close()
        fast = null
        if (session.isFast) {
            session.fastDown()
            fastUntil = now() + RESUME_MS
        }
    }

    /** From any thread, also when all is over */
    private fun onAccepted(transport: Transport) {
        accepted.add(transport)
        if (over) closeAccepted() else selector.wakeup()
    }

    private fun closeAccepted() {
        while (true) closeQuietly(accepted.poll() ?: break)
    }

    private fun accepted(transport: Transport) {
        if (!fastListening) {
            closeQuietly(transport)
            return
        }
        dropFast() // somebody who only holds the line
        session.fastOpen()
        fast = Pipe(transport, Session.PATH_FAST).apply { start() }
    }

    override fun onControl(path: Int, type: Int, data: ByteArray) {
        val attempt = data[0].toInt() and 255
        if (type == CONTROL_REQUEST && path == Session.PATH_LE) {
            onRequest(attempt)
        } else if (type == CONTROL_HELLO && path == Session.PATH_FAST) {
            onHello(attempt, data)
        } else if (type == CONTROL_CANCEL && attempt == session.attempt && !session.isFast) {
            closeFast()
        } else if (type == CONTROL_RESUME) {
            closeFast()
            fastUntil = 0
        }
    }

    private fun onRequest(attempt: Int) {
        if (session.isFast || session.isResuming) return
        closeFast()
        session.attempt = attempt
        val path = fastPath
        val refusal = when {
            path == null || !path.isAllowed -> REFUSE_OFF
            path.isPowerSaving -> REFUSE_POWER_SAVING
            !path.open(::onAccepted) -> REFUSE_OFF
            else -> 0
        }
        if (path == null || refusal != 0) {
            session.control(Session.PATH_LE, CONTROL_REFUSE, attempt.toByte(), refusal.toByte())
            return
        }
        traffic()
        fastOpen = true
        fastListening = true
        fastUntil = now() + FAST_WAIT_MS
        val secret = ByteArray(TOKEN)
        token = secret
        SecureRandom().nextBytes(secret)
        val offer = ByteArray(2 + TOKEN)
        offer[0] = attempt.toByte()
        offer[1 + TOKEN] = path.channel().toByte()
        System.arraycopy(secret, 0, offer, 1, TOKEN)
        session.control(Session.PATH_LE, CONTROL_OFFER, *offer)
    }

    private fun onHello(attempt: Int, data: ByteArray) {
        // Who connects is the watch if it knows what went over the encrypted LE connection
        val said = if (data.size == 1 + TOKEN) data.copyOfRange(1, data.size) else ByteArray(0)
        val genuine = token != null && attempt == session.attempt && MessageDigest.isEqual(said, token)
        if (!genuine) throw ProtocolException("wrong token")
        token = null
        // the service stays: some phones take the end of it for the end of the traffic, and save power
        fastListening = false
        fastUntil = 0
        session.control(Session.PATH_FAST, CONTROL_READY, attempt.toByte())
        session.fastUp()
        traffic()
        progress = now()
        fastSince = progress
        windowConfirmed = session.confirmed
        confirmed = windowConfirmed
        busyTicks = 0
        ticks = 0
    }

    /** True while a connection is being made */
    private fun expire(now: Long): Boolean {
        var connecting = false
        for (s in ArrayList(mux.streams)) {
            val end = s.end as? SocketEnd ?: continue
            if (now >= end.deadline) {
                end.close()
                if (s.answered) s.reset(TIMEOUT) else s.refuse(TIMEOUT)
            } else if (!s.answered) {
                connecting = true
            }
        }
        return connecting
    }

    private fun traffic() {
        lastTraffic = now()
        if (!active) {
            active = true
            activeSince = lastTraffic
            listener.onActive(true)
        }
    }

    private fun sendPolicy() {
        val metered = uplink.isMetered
        val flags = (if (uplink.isOnline) POLICY_ONLINE else 0) or (if (metered) POLICY_METERED else 0)
        if (flags == sentPolicy) return
        sentPolicy = flags
        mux.policy(flags, if (metered) (uplink.remaining() / 1024).coerceIn(0, Int.MAX_VALUE.toLong()).toInt() else -1)
    }

    /** Counts; false when the limit is reached */
    private fun spend(bytes: Int): Boolean {
        val metered = uplink.isMetered
        traffic()
        uplink.used(bytes, metered)
        return !metered || uplink.remaining() > 0
    }

    private fun refusal(): Int = when {
        !uplink.isOnline -> UNREACHABLE
        uplink.isMetered && uplink.remaining() <= 0 -> QUOTA
        else -> OK
    }

    // From the watch

    override fun online() {
        sendPolicy()
        listener.onOnline()
    }

    override fun incoming(stream: MuxStream, address: ByteArray?, port: Int, bytes: Long) {
        traffic()
        sendPolicy()
        if (address == null) {
            if (bytes > TEST_MAX) {
                stream.refuse(DENIED)
                return
            }
            stream.end = TestEnd(stream, if (stream.kind == KIND_SOURCE) bytes else 0)
            stream.accept()
            if (stream.kind == KIND_SOURCE) stream.readable()
            return
        }
        try {
            val target = InetAddress.getByAddress(address)
            val code = if (policy.isAllowed(target)) refusal() else DENIED
            if (code != OK) {
                stream.refuse(code)
                return
            }
            val to = InetSocketAddress(target, port)
            val end = if (stream.kind == KIND_TCP) TcpEnd(stream) else UdpEnd(stream)
            stream.end = end
            end.connect(to)
        } catch (_: UnknownHostException) {
            stream.refuse(DENIED)
        } catch (e: IOException) {
            notConnected(stream, e)
        } catch (e: RuntimeException) {
            notConnected(stream, e)
        }
    }

    private fun notConnected(stream: MuxStream, e: Exception) {
        (stream.end as? SocketEnd)?.close()
        stream.refuse(codeOf(e))
    }

    override fun dns(id: Int, query: ByteArray) {
        traffic()
        sendPolicy()
        if (query.size < 12) return
        if (refusal() != OK || queries >= MAX_QUERIES) {
            failDns(id, query)
            return
        }
        queries++
        spend(query.size)
        val once = AtomicBoolean()
        uplink.resolve(query) { answer ->
            if (once.compareAndSet(false, true)) post { onAnswer(id, query, answer) }
        }
    }

    private fun onAnswer(id: Int, query: ByteArray, answer: ByteArray?) {
        queries--
        if (answer == null || answer.size < 12) {
            failDns(id, query)
        } else {
            spend(answer.size)
            mux.dnsReply(id, fit(query, answer))
        }
    }

    private fun failDns(id: Int, query: ByteArray) {
        val a = query.copyOf(12)
        a[2] = (0x80 or (query[2].toInt() and 0x79)).toByte()
        a[3] = 0x82.toByte() // SERVFAIL
        a.fill(0, 4, 12)
        mux.dnsReply(id, a)
    }

    override fun pong(cookie: Long) {
        val ping = pings.remove(cookie) ?: return
        ping.result.onPing((System.nanoTime() - ping.sent) / 1000)
    }

    // Tests that the phone starts

    fun ping(result: PingResult) = post {
        val old = System.nanoTime() - PING_MS * 1000000L
        pings.values.removeIf { it.sent < old }
        traffic()
        if (mux.ping(++cookie)) pings[cookie] = Ping(result)
    }

    fun speed(toWatch: Boolean, bytes: Int, result: SpeedResult) = post {
        if (bytes < 0) {
            result.onSpeed(-1, 0)
            return@post
        }
        traffic()
        val end = SpeedEnd(if (toWatch) bytes else 0, result)
        val stream = mux.openTest(if (toWatch) KIND_SINK else KIND_SOURCE, bytes, end)
        if (stream != null) end.stream = stream else result.onSpeed(-1, 0)
    }

    private inner class SpeedEnd(private var left: Int, private val result: SpeedResult) : StreamEnd {
        private val start = now()
        private var bytes = 0L
        lateinit var stream: MuxStream

        override fun opened(code: Int) {
            if (code == OK) stream.readable() else result.onSpeed(-1, 0)
        }

        override fun write(data: ByteArray, off: Int, len: Int): Int {
            traffic()
            bytes += len
            return len
        }

        override fun read(out: ByteArray, off: Int, len: Int): Int {
            if (left == 0) return -1
            traffic()
            val n = min(len, left)
            left -= n
            bytes += n
            return n
        }

        override fun closed(code: Int) = result.onSpeed(if (code == OK) bytes else -1, now() - start)
    }

    /** The watch's speed test */
    private inner class TestEnd(private val stream: MuxStream, private var left: Long) : StreamEnd {
        private var finished = false

        override fun write(data: ByteArray, off: Int, len: Int): Int {
            traffic()
            return len
        }

        override fun read(out: ByteArray, off: Int, len: Int): Int {
            if (stream.kind == KIND_SINK && !finished) return 0
            if (left == 0L) return -1
            traffic()
            val n = min(len.toLong(), left).toInt()
            left -= n
            return n
        }

        override fun fin() {
            finished = true
            stream.readable()
        }
    }

    // Sockets

    private abstract inner class SocketEnd(val stream: MuxStream) : StreamEnd {
        protected var key: SelectionKey? = null
        var deadline = 0L
            protected set

        abstract fun connect(to: InetSocketAddress)

        abstract fun ready(selected: SelectionKey)

        abstract fun arm()

        abstract fun close()

        protected fun interest(ops: Int) {
            val key = key ?: return
            if (key.isValid && key.interestOps() != ops) key.interestOps(ops)
        }

        override fun closed(code: Int) = close()
    }

    private inner class TcpEnd(stream: MuxStream) : SocketEnd(stream) {
        private val channel = SocketChannel.open()

        init {
            deadline = now() + CONNECT_MS
        }

        override fun connect(to: InetSocketAddress) {
            channel.configureBlocking(false)
            channel.socket().tcpNoDelay = true
            // what is in here has been paid for
            channel.socket().receiveBufferSize = SOCKET_BUFFER
            key = channel.register(selector, SelectionKey.OP_CONNECT, this)
            if (channel.connect(to)) established()
        }

        private fun established() {
            deadline = now() + TCP_IDLE_MS
            stream.accept()
        }

        override fun ready(selected: SelectionKey) {
            if (!stream.answered) {
                traffic()
                try {
                    if (channel.finishConnect()) established()
                } catch (e: IOException) {
                    close()
                    stream.refuse(codeOf(e))
                }
                return
            }
            if (selected.isWritable) stream.writable()
            if (selected.isValid && selected.isReadable) stream.readable()
        }

        override fun arm() {
            if (!stream.answered) return
            interest((if (stream.wantsRead()) SelectionKey.OP_READ else 0) or
                    (if (stream.wantsWrite()) SelectionKey.OP_WRITE else 0))
        }

        override fun write(data: ByteArray, off: Int, len: Int): Int {
            try {
                val n = channel.write(ByteBuffer.wrap(data, off, len))
                return if (n > 0 && !paid(n)) -1 else n
            } catch (_: IOException) {
                return -1
            }
        }

        override fun read(out: ByteArray, off: Int, len: Int): Int {
            try {
                val n = channel.read(ByteBuffer.wrap(out, off, len))
                return if (n > 0 && !paid(n)) -2 else n
            } catch (_: IOException) {
                return -2
            }
        }

        private fun paid(n: Int): Boolean {
            deadline = now() + TCP_IDLE_MS
            return spend(n)
        }

        override fun fin() {
            try {
                channel.socket().shutdownOutput()
            } catch (_: IOException) {
            }
        }

        override fun closed(code: Int) {
            // the server is told the difference
            if (code != OK) {
                try {
                    channel.socket().setSoLinger(true, 0)
                } catch (_: IOException) {
                }
            }
            close()
        }

        override fun close() = closeQuietly(channel)
    }

    private inner class UdpEnd(stream: MuxStream) : SocketEnd(stream) {
        private val channel = DatagramChannel.open()
        private val buf = ByteBuffer.allocate(MAX_DGRAM + 1)

        init {
            deadline = now() + UDP_IDLE_MS
        }

        override fun connect(to: InetSocketAddress) {
            channel.configureBlocking(false)
            channel.connect(to)
            key = channel.register(selector, SelectionKey.OP_READ, this)
            stream.accept()
        }

        override fun arm() {}

        override fun ready(selected: SelectionKey) {
            repeat(8) {
                buf.clear()
                val n = try {
                    channel.read(buf)
                } catch (_: IOException) {
                    close()
                    stream.reset(REFUSED)
                    return
                }
                if (n <= 0 || !paid(n)) return
                // larger than the watch's packets: dropped
                if (n <= MAX_DGRAM) stream.datagram(buf.array(), n)
            }
        }

        override fun datagram(data: ByteArray) {
            if (!paid(data.size)) return
            try {
                channel.write(ByteBuffer.wrap(data))
            } catch (_: IOException) {
                // the answer, if any, says more
            }
        }

        private fun paid(n: Int): Boolean {
            deadline = now() + UDP_IDLE_MS
            if (spend(n)) return true
            close()
            stream.reset(QUOTA)
            return false
        }

        override fun close() = closeQuietly(channel)
    }

    private companion object {
        const val HELLO_MS = 10000
        const val QUIET_MS = 4000
        const val FAST_WAIT_MS = 20000
        const val FAST_CHECK_MS = 2000

        /** The watch closes it after 8 s, unless it sleeps */
        const val FAST_QUIET_MS = 20000
        const val FAST_TICK_MS = 500
        const val FAST_GRACE_MS = 3000
        const val FAST_STALL_MS = 3000
        const val FAST_WINDOW_TICKS = 10

        /** kB/s of a transfer, below that LE is as good */
        const val FAST_MIN_RATE = 25
        const val RESUME_MS = 10000
        const val CONNECT_MS = 15000
        const val TCP_IDLE_MS = 600000
        const val UDP_IDLE_MS = 60000
        const val PING_MS = 30000
        const val SOCKET_BUFFER = 65536
        const val MAX_QUERIES = 32
        const val TEST_MAX = 16L shl 20

        fun now(): Long = System.nanoTime() / 1000000

        fun closeQuietly(c: Closeable) {
            try {
                c.close()
            } catch (_: IOException) {
            } catch (_: RuntimeException) {
            }
        }

        fun codeOf(e: Exception): Int {
            val m = e.message.toString()
            return if (e is ConnectException && "unreach" !in m && "route" !in m) REFUSED else UNREACHABLE
        }

        /** The watch's id, and a truncated answer instead of one that is too long for a packet */
        fun fit(query: ByteArray, answer: ByteArray): ByteArray {
            val a = answer.copyOf(if (answer.size <= MAX_DGRAM) answer.size else 12)
            if (answer.size > MAX_DGRAM) {
                a[2] = (a[2].toInt() or 2).toByte()
                a.fill(0, 4, 12)
            }
            a[0] = query[0]
            a[1] = query[1]
            return a
        }
    }
}
