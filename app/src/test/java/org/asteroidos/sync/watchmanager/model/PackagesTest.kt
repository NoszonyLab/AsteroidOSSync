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
package org.asteroidos.sync.watchmanager.model

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.asteroidos.sync.watchmanager.protocol.FakeFiles
import org.asteroidos.sync.watchmanager.protocol.FakeRadio
import org.asteroidos.sync.watchmanager.protocol.FakeSettings
import org.asteroidos.sync.watchmanager.protocol.JobResult
import org.asteroidos.sync.watchmanager.protocol.SettingsClient
import org.asteroidos.sync.watchmanager.protocol.Type
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest

@OptIn(ExperimentalCoroutinesApi::class)
class PackagesTest {
    private class File(size: Int = 20_000) : PickedFile {
        private val data = ByteArray(size) { it.toByte() }
        var deleted = false
        override val name = "asteroid-ride_0.1.0_all.ipk"
        override val size = data.size.toLong()
        override val sha256: ByteArray = MessageDigest.getInstance("SHA-256").digest(data)
        override suspend fun read(offset: Long, length: Int) = data.copyOfRange(offset.toInt(), offset.toInt() + length)
        override fun delete() {
            deleted = true
        }
    }

    private class Store : ResultStore {
        var results = emptyList<JobResult>()
        var saveMs = 10L
        override fun load() = results
        override suspend fun save(results: List<JobResult>) {
            delay(saveMs)
            this.results = results
        }
    }

    private class Setup(scope: TestScope, val store: Store = Store()) {
        val watch = FakeFiles(scope, FakeRadio(scope))
        val uploads = Uploads(watch.connections, { scope.currentTime }) {}
        val packages = Packages(scope.backgroundScope, watch.connections, uploads, store)
        suspend inline fun <reified T : PackageState> await() = packages.state.first { it is T } as T
        fun requests(type: Int) = watch.requests.count { it.first == type }
    }

    @Test
    fun installs() = runTest {
        with(Setup(this)) {
            watch.connectFiles()
            val file = File()
            packages.pick(file)
            packages.install()
            await<PackageState.Sending>()
            packages.state.first { it is PackageState.Working && requests(Type.INSTALL) == 1 }
            assertTrue(file.deleted)
            delay(1000)
            watch.finish(true)
            assertTrue(await<PackageState.Finished>().result.ok)
            delay(1000)
            assertNull(watch.result)
            assertTrue(store.results.single().ok)
            packages.dismiss()
            delay(100)
            assertTrue(store.results.isEmpty())
            assertEquals(PackageState.Idle, packages.state.value)
            assertEquals(3, packages.packages.value!!.size)
        }
    }

    @Test
    fun theResultComesAfterALostConnection() = runTest {
        with(Setup(this)) {
            watch.connectFiles()
            packages.remove("asteroid-0")
            delay(1000)
            watch.disconnect()
            watch.finish(false)
            delay(1000)
            assertTrue(packages.state.value is PackageState.Working)
            watch.connectFiles()
            assertEquals("opkg", await<PackageState.Finished>().result.error)
        }
    }

    @Test
    fun aLostReplyIsNoSecondInstall() = runTest {
        with(Setup(this)) {
            watch.connectFiles()
            watch.loseReplyOf = Type.REMOVE
            packages.remove("asteroid-0")
            delay(30_000)
            assertEquals(1, requests(Type.REMOVE))
            watch.finish(true)
            assertTrue(await<PackageState.Finished>().result.ok)
        }
    }

    @Test
    fun whatTheWatchForgotIsInterrupted() = runTest {
        with(Setup(this)) {
            watch.connectFiles()
            packages.remove("asteroid-0")
            delay(1000)
            watch.disconnect()
            watch.job = null
            watch.connectFiles()
            assertEquals("interrupted", await<PackageState.Failed>().failure.code)
        }
    }

    @Test
    fun aResultIsKeptByThePhone() = runTest {
        val store = Store()
        store.results = listOf(JobResult(1, "install", "x", "1", true, null, null))
        val setup = Setup(this, store)
        val shown = setup.packages.state.value
        assertEquals(PackageState.Finished(store.results.single()), shown)
        // Choosing something else does not make it seen
        setup.packages.pick(File())
        setup.packages.dismiss()
        assertEquals(shown, setup.packages.state.value)
    }

    @Test
    fun aResultDuringAnotherChoiceComesAfterIt() = runTest {
        with(Setup(this)) {
            packages.pick(File())
            watch.result = mapOf("job" to 3, "op" to "install", "name" to "old", "ok" to true)
            watch.connectFiles()
            delay(1000)
            assertTrue(packages.state.value is PackageState.Confirm)
            packages.dismiss()
            assertEquals("old", (packages.state.value as PackageState.Finished).result.name)
        }
    }

    /** The job has ended before the phone asks, and only HELLO tells it */
    @Test
    fun anEndedJobIsNotBegunAgain() = runTest {
        for (type in listOf(Type.REMOVE, Type.INSTALL)) with(Setup(this)) {
            watch.connectFiles()
            watch.loseReplyOf = type
            if (type == Type.REMOVE) packages.remove("asteroid-ride")
            else {
                packages.pick(File())
                packages.install()
            }
            while (requests(type) == 0) delay(100)
            watch.loseNotification = { true }
            watch.finish(true)
            delay(5000)
            watch.loseNotification = { false }
            assertTrue(await<PackageState.Finished>().result.ok)
            delay(60_000)
            assertEquals(1, requests(type))
        }
    }

    @Test
    fun aResultIsKeptAlsoWhenTheConnectionIsLostMeanwhile() = runTest {
        with(Setup(this)) {
            store.saveMs = 500
            watch.connectFiles()
            packages.remove("asteroid-ride")
            delay(1000)
            watch.finish(true)
            await<PackageState.Finished>()
            watch.disconnect()
            assertTrue(store.results.isEmpty())
            delay(1000)
            assertEquals("asteroid-ride", store.results.single().name)
        }
    }

    @Test
    fun aLostResultIsAskedFor() = runTest {
        with(Setup(this)) {
            watch.connectFiles()
            packages.remove("asteroid-ride")
            delay(1000)
            watch.loseNotification = { true }
            watch.finish(true)
            delay(1000)
            watch.loseNotification = { false }
            assertTrue(await<PackageState.Finished>().result.ok)
        }
    }

    @Test
    fun whatIsLeftOfAnOldOperationChangesNothing() = runTest {
        with(Setup(this)) {
            watch.connectFiles()
            watch.loseReplyOf = Type.REMOVE
            packages.remove("asteroid-ride")
            delay(1000)
            watch.finish(true)
            await<PackageState.Finished>()
            packages.dismiss()
            packages.remove("asteroid-2")
            delay(30_000)
            assertEquals("asteroid-2", (packages.state.value as PackageState.Working).name)
            assertEquals(listOf("asteroid-ride", "asteroid-2"), watch.requests.filter { it.first == Type.REMOVE }.map { it.second["name"] })
        }
    }

    @Test
    fun aJobThatRunsAlreadyIsShown() = runTest {
        with(Setup(this)) {
            watch.job = mapOf("job" to 7, "op" to "install", "name" to "x", "stage" to "unpack", "percent" to 10)
            watch.connectFiles()
            assertEquals(10, await<PackageState.Working>().job!!.percent)
            packages.pick(File())
            assertTrue(packages.state.value is PackageState.Working)
        }
    }

    @Test
    fun cancelledWhileSending() = runTest {
        with(Setup(this)) {
            watch.connectFiles()
            val file = File(300_000)
            packages.pick(file)
            packages.install()
            delay(500)
            packages.cancel()
            assertEquals(PackageState.Idle, packages.state.value)
            delay(1000)
            assertEquals(1, requests(Type.ABORT))
            assertTrue(file.deleted)
            assertEquals(0, requests(Type.INSTALL))
        }
    }

    @Test
    fun aWallpaperIsSentAndSet() = runTest {
        val watch = FakeFiles(this, FakeRadio(this))
        val settings = FakeSettings(this, watch.radio)
        val schema = settings.schema
        settings.values["wallpaper.current"] = "system/a"
        settings.schema = {
            mapOf("pages" to schema()["pages"] as List<*> + mapOf("id" to "wallpaper", "fields" to listOf(
                mapOf("key" to "wallpaper.current", "type" to "item", "list" to "wallpapers", "label" to "", "value" to "system/a"))))
        }
        val client = SettingsClient(settings.connect()).also { it.start() }
        watch.connectFiles()
        // As after a lost connection, where the settings come later than the files
        val connections = MutableStateFlow<SettingsClient?>(null)
        val wallpapers = Wallpapers(backgroundScope, Uploads(watch.connections, { currentTime }) {}, connections)
        val file = File()
        wallpapers.send(file)
        delay(5000)
        assertTrue(wallpapers.state.value is Wallpapers.State.Sending)
        connections.value = client
        wallpapers.state.first { it is Wallpapers.State.Idle }
        assertEquals("user/x.jpg", settings.values["wallpaper.current"])
        assertTrue(file.deleted)
    }

    @Test
    fun settingsGoOnOverConnections() = runTest {
        val watch = FakeSettings(this, FakeRadio(this))
        val connections = MutableStateFlow<SettingsClient?>(null)
        val settings = Settings(backgroundScope, connections)
        val zones = settings.items("zones")
        assertNull(zones.value)
        connections.value = SettingsClient(watch.connect()).also { it.start() }
        assertEquals(250, zones.first { it != null }!!.size)
        assertEquals(1, settings.schema.first { it != null }!!.pages.size)
        assertEquals(26000, settings.preview("faces", "a")!!.data.size)
        settings.preview("faces", "a")
        assertEquals(1, watch.requests.count { it.first == Type.PREVIEW })
        watch.event(Type.CHANGED, mapOf("list" to "zones"))
        val before = watch.requests.count { it.first == Type.ITEMS }
        delay(1000)
        assertEquals(before + 3, watch.requests.count { it.first == Type.ITEMS })
        watch.disconnect()
        connections.value = null
        assertNull(settings.schema.first { it == null })
    }

    @Test
    fun packageNames() {
        assertEquals(PackageName("asteroid-ride", "0.1.0-r0"), PackageName.of("asteroid-ride_0.1.0-r0_armv7vehf-neon.ipk"))
        assertEquals(PackageName("ride (1)", null), PackageName.of("ride (1).ipk"))
    }

    @Test
    fun cropsStayInThePicture() {
        assertEquals(listOf(50f, 0f, 150f, 100f), Crop.middle(200, 100).rect(200, 100, 1f).toList())
        assertEquals(listOf(100f, 0f, 200f, 100f), Crop(1000f, -5f, 0.1f).rect(200, 100, 1f).toList())
        assertEquals(listOf(75f, 25f, 125f, 75f), Crop(100f, 50f, 2f).rect(200, 100, 1f).toList())
        assertEquals(listOf(0f, 50f, 100f, 100f), Crop(50f, 75f, 1f).rect(100, 300, 2f).toList())
    }
}
