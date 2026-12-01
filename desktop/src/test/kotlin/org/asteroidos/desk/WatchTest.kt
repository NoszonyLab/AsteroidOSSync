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

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.newSingleThreadContext
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.asteroidos.sync.watchmanager.model.ResultStore
import org.asteroidos.sync.watchmanager.protocol.Assembler
import org.asteroidos.sync.watchmanager.protocol.Cbor
import org.asteroidos.sync.watchmanager.protocol.JobResult
import org.asteroidos.sync.watchmanager.protocol.Message
import org.asteroidos.sync.watchmanager.protocol.Packet
import org.asteroidos.sync.watchmanager.protocol.PacketReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.concurrent.thread
import java.io.IOException
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class, kotlinx.coroutines.DelicateCoroutinesApi::class)
class WatchTest {
    private object NoResults : ResultStore {
        override fun load() = emptyList<JobResult>()
        override suspend fun save(results: List<JobResult>) = Unit
    }

    private class Failing(var trouble: Trouble) : Connector {
        val times = mutableListOf<Long>()
        lateinit var scope: TestScope
        override fun connect(pairing: Pairing): Carrier {
            times += scope.currentTime
            throw TroubleException(trouble)
        }
    }

    private fun test(trouble: Trouble, block: suspend TestScope.(Watch, Failing) -> Unit) = runTest {
        val connector = Failing(trouble).also { it.scope = this }
        val pairing = Pairing("00000000-0000-0000-0000-00000000000a", Address("watch.lan"), HostKey.of(KEY)!!)
        val watch = Watch(backgroundScope, pairing, connector, NoResults, PickedFiles(Path.of("/nowhere")), { currentTime }, StandardTestDispatcher(testScheduler))
        block(watch, connector)
        watch.close()
    }

    @Test
    fun itIsTriedForAWhile() = test(Trouble.UNREACHABLE) { watch, connector ->
        watch.connect()
        advanceTimeBy(5_000)
        assertEquals(Connection.Connecting(Trouble.UNREACHABLE), watch.state.value)
        advanceTimeBy(Watch.TRY_MS + 20_000)
        assertEquals(Connection.Off(Trouble.UNREACHABLE), watch.state.value)
        val tries = connector.times.size
        assertTrue("$tries", tries in 10..25)
        // Not in the background
        advanceTimeBy(3_600_000)
        assertEquals(tries, connector.times.size)
        watch.connect()
        runCurrent()
        assertEquals(tries + 1, connector.times.size)
    }

    @Test
    fun whatIsForGoodIsNotTriedAgain() {
        for (trouble in Trouble.entries.filter { it !in Watch.WORTH_TRYING }) test(trouble) { watch, connector ->
            watch.connect()
            advanceTimeBy(600_000)
            assertEquals(Connection.Off(trouble), watch.state.value)
            watch.resume()
            advanceTimeBy(60_000)
            assertEquals(trouble.name, 1, connector.times.size)
        }
        assertTrue(Trouble.KEY_REFUSED !in Watch.WORTH_TRYING && Trouble.HOST_KEY !in Watch.WORTH_TRYING)
    }

    @Test
    fun theUserEndsIt() = test(Trouble.UNREACHABLE) { watch, connector ->
        watch.connect()
        watch.connect()
        advanceTimeBy(1_000)
        assertEquals(1, connector.times.size)
        watch.stop()
        advanceTimeBy(600_000)
        assertEquals(Connection.Off(null), watch.state.value)
        assertEquals(1, connector.times.size)
    }

    /** A watch with files that answers, until it is closed */
    private class Answering : Carrier {
        private val toWatch = PipedInputStream(1 shl 16)
        private val fromWatch = PipedOutputStream()
        override val input = PipedInputStream(fromWatch, 1 shl 16)
        override val output = PipedOutputStream(toWatch)

        @Volatile
        var answered = false

        init {
            say(Packet(Packet.BRIDGE, Packet.RESPONSE, Cbor.encode(mapOf("bridge" to 1, "services" to listOf(Packet.FILES)))))
            thread(isDaemon = true) {
                val packets = PacketReader()
                val messages = Assembler(4096) { 0 }
                val bytes = ByteArray(4096)
                try {
                    while (true) {
                        val count = toWatch.read(bytes)
                        if (count < 0) break
                        packets.add(bytes, count) { packet -> messages.add(packet.value)?.let { answer(packet.service, it) } }
                    }
                } catch (_: IOException) {
                }
            }
        }

        private fun answer(service: Int, message: Message) {
            val body: Map<String, Any?> = if (message.type == 1) mapOf("v" to 1, "max_package" to 1000, "max_wallpaper" to 1000, "free" to 5, "arch" to emptyList<String>(), "screen" to listOf(1, 1))
            else mapOf("packages" to emptyList<Any>(), "more" to false)
            Message(message.type or 0x80, message.id, Cbor.encode(body)).chunks(Packet.MAX).forEach { say(Packet(service, Packet.RESPONSE, it)) }
        }

        private fun say(packet: Packet) {
            fromWatch.write(packet.bytes())
            fromWatch.flush()
        }

        override fun answered() {
            answered = true
        }

        override fun close() {
            try {
                fromWatch.close()
            } catch (_: IOException) {
            }
        }

        override fun errors() = "Connection reset by peer"
    }

    /** With real threads, and a clock that is put forward */
    private fun real(connector: Connector, block: suspend (Watch, suspend (suspend () -> Unit) -> Unit, (Long) -> Unit) -> Unit) {
        var offset = 0L
        newSingleThreadContext("test").use { thread ->
            val scope = CoroutineScope(thread + Job())
            val pairing = Pairing("00000000-0000-0000-0000-00000000000a", Address("watch.lan"), HostKey.of(KEY)!!)
            runBlocking {
                withTimeout(60_000) {
                    val watch = withContext(thread) { Watch(scope, pairing, connector, NoResults, PickedFiles(Path.of("/nowhere")), { System.nanoTime() / 1_000_000 + offset }) }
                    block(watch, { withContext(thread) { it() } }, { offset += it })
                    withContext(thread) { watch.close() }
                }
            }
            scope.cancel()
        }
    }

    @Test
    fun stoppedWhileConnecting() {
        val go = CountDownLatch(1)
        val tries = AtomicInteger()
        real({ if (tries.incrementAndGet() == 1) { go.await(); throw TroubleException(Trouble.UNREACHABLE) } else Answering() }) { watch, ui, _ ->
            ui { watch.connect() }
            while (tries.get() == 0) delay(10)
            ui { watch.stop() }
            assertEquals(Connection.Off(null), watch.state.value)
            // The old attempt ends under the new one
            ui { watch.connect() }
            watch.state.first { it == Connection.On }
            watch.packages.packages.first { it != null }
            go.countDown()
            delay(500)
            assertEquals(Connection.On, watch.state.value)
            assertTrue(watch.packages.packages.value != null)
        }
    }

    @Test
    fun whatIsStoppedStaysSo() {
        val go = CountDownLatch(1)
        val tries = AtomicInteger()
        real({ tries.incrementAndGet(); go.await(); throw TroubleException(Trouble.UNREACHABLE) }) { watch, ui, _ ->
            ui { watch.connect() }
            while (tries.get() == 0) delay(10)
            ui { watch.stop() }
            go.countDown()
            delay(3_500)
            assertEquals(Connection.Off(null), watch.state.value)
            assertEquals(1, tries.get())
            ui { watch.resume() }
            assertEquals(1, tries.get())
        }
    }

    /** After a long time it is tried for as long as at the beginning */
    @Test
    fun cutAfterALongTime() {
        val tries = AtomicInteger()
        val all = CopyOnWriteArrayList<Answering>()
        real({ if (tries.incrementAndGet() in 2..3) throw TroubleException(Trouble.UNREACHABLE) else Answering().also { all += it } }) { watch, ui, pass ->
            ui { watch.connect() }
            watch.state.first { it == Connection.On }
            assertTrue(all.single().answered)
            pass(150_000)
            ui { watch.touch() }
            all.single().close()
            watch.state.first { it != Connection.On }
            watch.state.first { it == Connection.On || it is Connection.Off }
            assertEquals(Connection.On, watch.state.value)
            assertEquals(4, tries.get())
        }
    }

    /** One that breaks again and again is not woken for ever by nobody */
    @Test
    fun nobodyUsesIt() {
        val all = CopyOnWriteArrayList<Answering>()
        real({ Answering().also { all += it } }) { watch, ui, pass ->
            ui { watch.connect() }
            repeat(2) {
                watch.state.first { it == Connection.On }
                pass(200_000)
                all.last().close()
                watch.state.first { it != Connection.On }
            }
            watch.state.first { it is Connection.Off }
            assertEquals(2, all.size)
        }
    }
}
