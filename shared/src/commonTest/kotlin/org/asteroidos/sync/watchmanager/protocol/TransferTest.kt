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

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.asteroidos.sync.watchmanager.protocol.Transfer.Companion.limited
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest
import kotlin.random.Random

@OptIn(ExperimentalCoroutinesApi::class)
class TransferTest {
    private class Source(val data: ByteArray) : FileSource {
        override val name = "ż".repeat(100) + ".ipk"
        override val size = data.size.toLong()
        override val sha256: ByteArray = MessageDigest.getInstance("SHA-256").digest(data)
        override suspend fun read(offset: Long, length: Int): ByteArray {
            delay(1)
            return data.copyOfRange(offset.toInt(), offset.toInt() + length)
        }
    }

    private class Setup(scope: TestScope, size: Int = 325_000) {
        val radio = FakeRadio(scope)
        val watch = FakeFiles(scope, radio)
        val source = Source(Random(2).nextBytes(size))
        val priority = ArrayList<Boolean>()
        val transfer = Transfer(watch.connections, { scope.currentTime }) { priority += it }
        val progress = ArrayList<Long>()

        suspend fun send(kind: FileKind = FileKind.PACKAGE) = transfer.send(kind, source) { progress += it }

        /** Asked for again over a new connection, given up once, at the end */
        fun checkPriority() = assertEquals(List(priority.size - 1) { true } + false, priority)

        fun check() {
            assertArrayEquals(source.data, watch.saved.single())
            checkPriority()
            assertTrue(radio.most <= Transfer.MAX_QUEUED)
            assertEquals(source.size, progress.last())
        }
    }

    private fun transfer(size: Int = 325_000, block: suspend TestScope.(Setup) -> Unit) = runTest {
        val setup = Setup(this, size)
        setup.watch.connectFiles()
        block(setup)
        setup.check()
    }

    @Test
    fun plain() = transfer { setup ->
        setup.send()
        // Nothing is sent twice
        assertEquals((325_000 + 503) / 504, setup.watch.dataValues)
        assertEquals(setup.progress.sorted(), setup.progress)
    }

    @Test
    fun sizes() {
        for (size in listOf(1, 503, 504, 505, 4096, 16384, 16385)) transfer(size) { it.send() }
    }

    @Test
    fun smallMtu() = transfer(20_000) { setup ->
        setup.watch.mtu = 23
        setup.send()
    }

    @Test
    fun smallWindow() = transfer(50_000) { setup ->
        setup.watch.window = 4096
        setup.send()
    }

    @Test
    fun theReplyToAWallpaperIsItsId() = transfer(50_000) { setup ->
        assertEquals("user/x.jpg", setup.send(FileKind.WALLPAPER)["id"])
    }

    @Test
    fun lostChunks() = transfer { setup ->
        val random = Random(3)
        setup.watch.loseData = { random.nextInt(50) == 0 }
        setup.send()
    }

    @Test
    fun lostAcks() = transfer { setup ->
        val random = Random(4)
        setup.watch.loseNotification = { random.nextInt(3) == 0 && it[3].toInt() == Type.ACK }
        setup.send()
    }

    @Test
    fun lostLastChunk() = transfer(40_000) { setup ->
        var first = true
        setup.watch.loseData = { it > 39_000 && first.also { first = false } }
        setup.send()
    }

    @Test
    fun oneLostChunkCostsOneWindowAtMost() = transfer { setup ->
        var first = true
        setup.watch.loseData = { it == 504L * 100 && first.also { first = false } }
        setup.send()
        assertTrue(setup.watch.dataValues <= (325_000 + 503) / 504 + 33 + Transfer.MAX_QUEUED)
    }

    @Test
    fun aDropInTheMiddleGoesOnWhereItWas() = transfer { setup ->
        val sending = async { setup.send() }
        while (setup.watch.received < 100_000) delay(1)
        setup.watch.disconnect()
        val had = setup.watch.received
        delay(60_000)
        setup.watch.connectFiles()
        sending.await()
        assertEquals(2, setup.watch.begins)
        // Only what was in the air is sent again
        assertTrue(setup.watch.dataValues <= (325_000 + 503) / 504 + 5)
        assertTrue(had >= 100_000)
    }

    @Test
    fun aRestartOfTheDaemonIsNoticed() = transfer { setup ->
        val sending = async { setup.send() }
        while (setup.watch.received < 100_000) delay(1)
        setup.watch.restart()
        sending.await()
        assertEquals(2, setup.watch.begins)
    }

    @Test
    fun aBadChecksumStartsOnceMore() = transfer { setup ->
        setup.watch.corrupt = true
        setup.send()
        assertEquals(2, setup.watch.begins)
    }

    @Test
    fun aLostReplyToEndSavesNothingTwice() = transfer(50_000) { setup ->
        setup.watch.loseReplyOf = Type.END
        assertEquals("user/x.jpg", setup.send(FileKind.WALLPAPER)["id"])
    }

    @Test
    fun aDropDuringEndSavesNothingTwice() = transfer(50_000) { setup ->
        setup.watch.latencyMs = 1000
        val sending = async { setup.send(FileKind.WALLPAPER) }
        while (setup.watch.saved.isEmpty()) delay(1)
        setup.watch.disconnect()
        delay(1000)
        setup.watch.connectFiles()
        assertEquals("user/x.jpg", sending.await()["id"])
    }

    @Test
    fun othersWaitForFourChunksAtMost() = transfer(200_000) { setup ->
        var worst = 0
        val others = backgroundScope.launch {
            while (true) {
                delay(37)
                worst = maxOf(worst, setup.radio.ahead("data"))
                setup.radio.write("notification") {}
            }
        }
        setup.send()
        others.cancel()
        assertTrue("$worst", worst in 1..Transfer.MAX_QUEUED)
        assertTrue(setup.radio.sent.count { it == "notification" } > 20)
    }

    @Test
    fun aSlowQueueIsNoStall() = transfer(30_000) { setup ->
        setup.radio.msPerValue = 900
        setup.send()
        assertEquals((30_000 + 503) / 504, setup.watch.dataValues)
    }

    private fun failing(prepare: (Setup) -> Unit, expected: (Throwable) -> Boolean) = runTest {
        val setup = Setup(this)
        setup.watch.connectFiles()
        prepare(setup)
        val error = runCatching { setup.send() }.exceptionOrNull()
        assertTrue("$error", error != null && expected(error))
        if (setup.priority.isNotEmpty()) setup.checkPriority()
        assertEquals(0, setup.watch.saved.size)
    }

    @Test
    fun noProgressIsGivenUp() = failing({ it.watch.loseData = { offset -> offset > 50_000 } }) { it is StalledException }

    @Test
    fun aDeadDataPathIsGivenUp() = failing({ it.watch.loseData = { true } }) { it is StalledException }

    @Test
    fun aChecksumThatStaysBadIsGivenUp() = failing({ it.source.sha256[0]++ }) { it is WatchException && it.code == "bad_checksum" }

    @Test
    fun aWatchThatDoesNotComeBackIsGivenUp() = runTest {
        val setup = Setup(this)
        setup.watch.connectFiles()
        val sending = async { runCatching { setup.send() } }
        while (setup.watch.received < 100_000) delay(1)
        setup.watch.disconnect()
        assertTrue(sending.await().exceptionOrNull() is LinkException)
        setup.checkPriority()
    }

    @Test
    fun cancellingAborts() = runTest {
        val setup = Setup(this)
        setup.watch.connectFiles()
        val sending = launch { setup.send() }
        while (setup.watch.received < 100_000) delay(1)
        sending.cancel()
        sending.join()
        assertNotNull(setup.watch.requests.find { it.first == Type.ABORT })
        assertEquals(0, setup.watch.received)
        setup.checkPriority()
        advanceTimeBy(1000)
    }

    @Test
    fun namesAreCutBetweenCharacters() {
        assertEquals("abc", "abc".limited(3))
        assertEquals("ż", "żż".limited(3))
        assertEquals("", "😀".limited(3))
        assertEquals("a?b", "a\uD83Db".limited(9))
        assertEquals("a😀", "a😀b".limited(5))
    }
}
