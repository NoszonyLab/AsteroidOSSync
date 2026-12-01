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
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.newSingleThreadContext
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.asteroidos.sync.watchmanager.protocol.Cbor
import org.asteroidos.sync.watchmanager.protocol.LinkException
import org.asteroidos.sync.watchmanager.protocol.Packet
import org.asteroidos.sync.watchmanager.protocol.PacketReader
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import java.io.PipedInputStream
import java.io.PipedOutputStream

@OptIn(ExperimentalCoroutinesApi::class, kotlinx.coroutines.DelicateCoroutinesApi::class)
class BridgeTest {
    private class Pipes(private val said: String = "") : Carrier {
        val toWatch = PipedInputStream(1 shl 16)
        val fromWatch = PipedOutputStream()
        override val input = PipedInputStream(fromWatch, 1 shl 16)
        override val output = PipedOutputStream(toWatch)
        var closed = false
        override fun close() {
            closed = true
            try {
                fromWatch.close()
            } catch (_: java.io.IOException) {
            }
        }

        override fun errors() = said
        fun say(bytes: ByteArray) {
            fromWatch.write(bytes)
            fromWatch.flush()
        }
    }

    private fun greeting(vararg services: Int) = Packet(Packet.BRIDGE, Packet.RESPONSE, Cbor.encode(mapOf("bridge" to 1, "services" to services.toList()))).bytes()

    private fun run(block: suspend (CoroutineScope) -> Unit) {
        newSingleThreadContext("test").use { thread ->
            val scope = CoroutineScope(thread + Job())
            try {
                runBlocking(thread) { withTimeout(20_000) { block(scope) } }
            } finally {
                scope.cancel()
            }
        }
    }

    private suspend fun trouble(block: suspend () -> Unit): Trouble {
        try {
            block()
        } catch (e: TroubleException) {
            return e.trouble
        }
        fail("no trouble")
        throw IllegalStateException()
    }

    @Test
    fun packetsGoToTheirService() = run { scope ->
        val pipes = Pipes()
        val bridge = Bridge(scope, pipes)
        pipes.say(greeting(1, 2))
        assertEquals(setOf(1, 2), bridge.greet())
        val got = mutableListOf<Pair<Int, ByteArray>>()
        val links = listOf(1, 2).map { service -> bridge.link(service) { got += service to it } }
        links[0].writeRequest(byteArrayOf(1, 2))
        links[1].writeData(ByteArray(512) { 7 })
        val sent = mutableListOf<Packet>()
        val reader = PacketReader()
        withContext(kotlinx.coroutines.Dispatchers.IO) {
            while (sent.size < 2) ByteArray(100).let { reader.add(it, pipes.toWatch.read(it)) { p -> sent += p } }
        }
        assertEquals(listOf(Triple(1, 1, 2), Triple(2, 3, 512)), sent.map { Triple(it.service, it.channel, it.value.size) })
        pipes.say(Packet(2, 2, byteArrayOf(9)).bytes() + Packet(1, 2, byteArrayOf(8)).bytes() + Packet(1, 1, byteArrayOf(0)).bytes())
        while (got.size < 2) kotlinx.coroutines.delay(5)
        assertEquals(listOf(2, 1), got.map { it.first })
        assertArrayEquals(byteArrayOf(9), got[0].second)
        pipes.close()
        assertEquals(Trouble.BROKEN, bridge.end.await())
        try {
            links[0].writeRequest(byteArrayOf(1))
            fail("written")
        } catch (_: LinkException) {
        }
    }

    @Test
    fun whatIsNoBridge() = run { scope ->
        for ((said, wanted) in listOf(
            "Last login: today\r\n$ ".toByteArray() to Trouble.OTHER_SYSTEM,
            Packet(0, 2, Cbor.encode(mapOf("other" to 1))).bytes() to Trouble.OTHER_SYSTEM,
            Packet(0, 2, byteArrayOf(0x61)).bytes() to Trouble.OTHER_SYSTEM,
            greeting() to Trouble.NO_SERVICES,
        )) {
            val pipes = Pipes()
            val bridge = Bridge(scope, pipes)
            pipes.say(said)
            assertEquals(wanted, trouble { bridge.greet() })
            bridge.close()
        }
        // Nothing at all, and a shell that ends
        for ((errors, wanted) in listOf(
            "" to Trouble.OTHER_SYSTEM, "watchman@x: Permission denied (publickey)." to Trouble.KEY_REFUSED, "Host key verification failed." to Trouble.HOST_KEY,
            "ssh: connect to host x port 22: Connection timed out" to Trouble.UNREACHABLE,
        )) {
            val pipes = Pipes(errors)
            val bridge = Bridge(scope, pipes)
            pipes.close()
            assertEquals(errors, wanted, trouble { bridge.greet() })
        }
        val silent = Pipes()
        assertEquals(Trouble.UNREACHABLE, trouble { Bridge(scope, silent).greet(200) })
        assertEquals(true, silent.closed)
    }

    @Test
    fun aWriteThatHangsEndsWithTheConnection() = run { scope ->
        val pipes = Pipes()
        val bridge = Bridge(scope, pipes)
        pipes.say(greeting(2))
        bridge.greet()
        val link = bridge.link(2) {}
        val writing = scope.async {
            try {
                repeat(1000) { link.writeData(ByteArray(512)) }
                "written"
            } catch (_: LinkException) {
                "lost"
            }
        }
        kotlinx.coroutines.delay(300)
        pipes.toWatch.close()
        pipes.close()
        assertEquals("lost", writing.await())
    }

    /** What ssh says before it ends is not lost */
    @Test
    fun theReasonIsHeard() = run { scope ->
        repeat(100) {
            val bridge = Bridge(scope, SshCarrier(listOf("sh", "-c", "echo 'watchman@x: Permission denied (publickey).' >&2; exit 255")))
            assertEquals(Trouble.KEY_REFUSED, trouble { bridge.greet() })
        }
    }

    @Test
    fun notMoreThanThatIsKept() {
        val carrier = SshCarrier(listOf("sh", "-c", "head -c 50000000 /dev/zero >&2"))
        assertEquals(-1, carrier.input.read())
        assertEquals(8192, carrier.errors().length)
    }
}
