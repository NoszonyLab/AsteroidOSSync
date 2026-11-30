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
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ClientTest {
    private suspend inline fun <reified T : Throwable> failing(block: suspend () -> Unit): T {
        try {
            block()
        } catch (e: Throwable) {
            if (e is T) return e
            throw e
        }
        fail("nothing was thrown")
        throw IllegalStateException()
    }

    private class Settings(val watch: FakeSettings, val client: WatchClient, val settings: SettingsClient)

    private suspend fun TestScope.settings(): Settings {
        val watch = FakeSettings(this, FakeRadio(this))
        val client = watch.connect()
        return Settings(watch, client, SettingsClient(client).also { it.start() })
    }

    @Test
    fun atMostFourRequestsAreOpen() = runTest {
        with(settings()) {
            watch.latencyMs = 1000
            List(12) { async { client.request(Type.ITEMS, mapOf("list" to "zones")) } }.awaitAll()
            assertEquals(4, watch.mostOpen)
        }
    }

    @Test
    fun noReplyIsATimeoutFromTheLastChunk() = runTest {
        with(settings()) {
            watch.deaf = true
            val before = currentTime
            failing<NoReplyException> { client.request(Type.SCHEMA) }
            assertTrue(currentTime - before >= WatchClient.REPLY_MS)
            watch.deaf = false
            client.request(Type.SCHEMA)
        }
    }

    @Test
    fun aLostConnectionEndsOpenRequests() = runTest {
        with(settings()) {
            watch.latencyMs = 5000
            val request = async { failing<LinkException> { client.request(Type.SCHEMA) } }
            delay(100)
            watch.disconnect()
            request.await()
            failing<LinkException> { client.request(Type.SCHEMA) }
        }
    }

    @Test
    fun aRestartedServiceIsGreetedAgainOnce() = runTest {
        with(settings()) {
            watch.restart()
            watch.requests.clear()
            List(3) { async { client.request(Type.ITEMS, mapOf("list" to "zones")) } }.awaitAll()
            assertEquals(1, watch.requests.count { it.first == Type.HELLO })
            runCurrent()
            advanceTimeBy(1000)
            // Its values can be others
            assertEquals(1, watch.requests.count { it.first == Type.SCHEMA })
        }
    }

    @Test
    fun aCancelledCallerDoesNotFreeItsPlace() = runTest {
        with(settings()) {
            watch.latencyMs = 1000
            val calls = List(4) { launch { client.request(Type.ITEMS, mapOf("list" to "zones")) } }
            delay(100)
            calls.forEach { it.cancelAndJoin() }
            client.request(Type.SCHEMA)
            assertEquals(4, watch.mostOpen)
            assertFalse(watch.requests.size > 8)
        }
    }

    @Test
    fun anActionIsNotSentAgain() = runTest {
        with(settings()) {
            watch.loseReplyOf = Type.SET
            failing<NoReplyException> { settings.act("power.reboot") }
            assertEquals(1, watch.requests.count { it.first == Type.SET })
        }
    }

    @Test
    fun unknownTypesAreLeftOut() = runTest {
        with(settings()) {
            assertEquals(listOf("display.aod", "display.brightness", "power.reboot"), settings.schema.value!!.pages.single().fields.map { it.key })
            assertTrue(settings.schema.value!!.field("power.reboot")!!.confirm)
        }
    }

    @Test
    fun aPageTwiceIsOne() {
        val page = mapOf("id" to "x", "fields" to listOf(mapOf("key" to "a", "type" to "bool", "value" to true)))
        val again = mapOf("id" to "x", "fields" to listOf(mapOf("key" to "b", "type" to "bool", "value" to true)))
        assertEquals(listOf("x"), Schema.of(mapOf("pages" to listOf(page, again))).pages.map { it.id })
    }

    @Test
    fun aSliderSendsOnlyTheLastValue() = runTest {
        with(settings()) {
            watch.latencyMs = 500
            (1..10).map {
                delay(20)
                launch { settings.set("display.brightness", it * 10L) }
            }.forEach { it.join() }
            val sent = watch.requests.filter { it.first == Type.SET }.map { it.second["value"] }
            assertEquals(listOf(10L, 100L), sent)
            assertEquals(100L, settings.schema.value!!.field("display.brightness")!!.value)
        }
    }

    @Test
    fun whatTheUserWantsIsShownAtOnceAndTakenBack() = runTest {
        with(settings()) {
            watch.refuse = "failed"
            val set = async { failing<WatchException> { settings.set("display.aod", false) } }
            runCurrent()
            assertEquals(false, settings.schema.value!!.field("display.aod")!!.value)
            assertEquals("failed", set.await().code)
            assertEquals(true, settings.schema.value!!.field("display.aod")!!.value)
        }
    }

    @Test
    fun aValueChangedOnTheWatchIsShown() = runTest {
        with(settings()) {
            watch.event(Type.CHANGED, mapOf("key" to "display.brightness", "value" to 30))
            watch.event(Type.CHANGED, mapOf("key" to "display.aod", "value" to "nonsense"))
            watch.event(Type.CHANGED, mapOf("key" to "display.nothing", "value" to 1))
            advanceTimeBy(100)
            assertEquals(30L, settings.schema.value!!.field("display.brightness")!!.value)
            assertNull(settings.schema.value!!.field("display.aod")!!.value)
            watch.schema = { mapOf("pages" to emptyList<Any>()) }
            watch.event(Type.CHANGED, mapOf("schema" to true))
            advanceTimeBy(1000)
            assertEquals(0, settings.schema.value!!.pages.size)
        }
    }

    @Test
    fun longListsComeInPages() = runTest {
        with(settings()) {
            assertEquals(watch.zones, settings.items("zones").map { it.id })
            assertEquals(3, watch.requests.count { it.first == Type.ITEMS })
            watch.endless = true
            failing<BadReplyException> { settings.items("zones") }
        }
    }

    @Test
    fun previewsComeOneAtATime() = runTest {
        with(settings()) {
            watch.latencyMs = 100
            val previews = List(5) { async { settings.preview("faces", "$it") } }.awaitAll()
            assertEquals(26000, previews.last().data.size)
            assertEquals(1, watch.mostOpen)
        }
    }

    @Test
    fun cancelledPreviewsAreStillOneAtATime() = runTest {
        with(settings()) {
            watch.latencyMs = 500
            val loaded = ArrayList<Preview>()
            repeat(10) {
                val call = launch { settings.preview("faces", "$it") { loaded += it } }
                delay(50)
                call.cancelAndJoin()
            }
            val last = settings.preview("faces", "last", { loaded.firstOrNull() })
            assertEquals(loaded.single(), last)
            assertEquals(1, watch.mostOpen)
            assertEquals(1, watch.requests.count { it.first == Type.PREVIEW })
        }
    }

    @Test
    fun aBadHelloIsAskedForAgain() = runTest {
        val watch = FakeFiles(this, FakeRadio(this))
        val client = watch.connect()
        watch.freeSpace = "much"
        failing<BadReplyException> { FilesClient(client).start() }
        watch.freeSpace = 5
        val files = FilesClient(client)
        files.start()
        assertEquals(5L, files.info.value!!.free)
    }

    @Test
    fun eventsWithoutASessionAreNotOurs() = runTest {
        val watch = FakeFiles(this, FakeRadio(this))
        val client = watch.connect()
        val seen = ArrayList<Int>()
        backgroundScope.launch { client.events.collect { seen += it.type } }
        watch.greeted = true
        watch.event(Type.RESULT, mapOf("job" to 1, "ok" to true))
        advanceTimeBy(1000)
        assertTrue(seen.isEmpty())
    }

    @Test
    fun aSmallMtuWorks() = runTest {
        with(settings()) {
            watch.mtu = 23
            settings.set("display.brightness", 10L)
            assertEquals(2600, settings.preview("faces", "a").data.size / 10)
        }
    }

    @Test
    fun theResultOfAJobIsKeptUntilItIsAcknowledged() = runTest {
        val watch = FakeFiles(this, FakeRadio(this))
        val files = watch.connectFiles()
        assertEquals(WatchInfo(64 shl 20, 8 shl 20, 1000000, listOf("all"), 450, 450), files.info.value)
        assertEquals(3, files.packages().size)
        assertEquals(7, files.install(ByteArray(32)))
        watch.event(Type.PROGRESS, watch.job!! + mapOf("stage" to "unpack", "percent" to 40))
        advanceTimeBy(100)
        assertEquals(40, files.job.value!!.percent)
        watch.disconnect()
        watch.finish(false)
        val again = watch.connectFiles()
        assertNull(again.job.value)
        assertEquals(JobResult(7, "install", "asteroid-ride", null, false, "opkg", "x"), again.result.value)
        again.acknowledge(7)
        assertNull(again.result.value)
        assertNull(watch.result)
    }

    @Test
    fun aLostReplyToInstallIsFoundOutByHello() = runTest {
        val watch = FakeFiles(this, FakeRadio(this))
        val files = watch.connectFiles()
        watch.loseReplyOf = Type.INSTALL
        failing<NoReplyException> { files.install(ByteArray(32)) }
        files.refresh()
        assertEquals(7L, files.job.value!!.id)
        assertEquals("busy", failing<WatchException> { files.remove("x") }.code)
    }
}
