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
package org.asteroidos.sync.watchmanager.android

import android.os.Looper
import org.asteroidos.sync.utils.AsteroidUUIDS
import org.asteroidos.sync.watchmanager.protocol.Type
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WatchServiceTest {
    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    @Test
    fun aServiceIsThereWhenTheWatchHasIt() {
        val manager = WatchManager.of(RuntimeEnvironment.getApplication())
        val device = FakeDevice()
        val (settings, files) = manager.services(device)
        // Before the connection is ready nothing is written
        settings.sync()
        idle()
        assertTrue(device.written.isEmpty())
        assertFalse(manager.hasSettings.value)

        device.ready = true
        settings.sync()
        files.sync()
        idle()
        assertEquals(listOf(Type.HELLO to true, Type.SCHEMA to true), device.written.take(2))
        assertTrue(manager.hasSettings.value)
        assertFalse(manager.hasFiles.value)
        assertNotNull(manager.settings.schema.value)

        settings.unsync()
        idle()
        assertNull(manager.settings.schema.value)

        // A watch without the service
        device.services = emptySet()
        settings.sync()
        idle()
        assertFalse(manager.hasSettings.value)
    }

    @Test
    fun callsFromAnotherThreadWaitForTheMainOne() {
        val manager = WatchManager.of(RuntimeEnvironment.getApplication())
        val device = FakeDevice().also { it.ready = true }
        val settings = manager.services(device)[0]
        Thread { settings.sync() }.apply { start() }.join()
        assertTrue(device.written.isEmpty())
        idle()
        assertNotNull(manager.settings.schema.value)
        Thread { settings.unsync() }.apply { start() }.join()
        assertNotNull(manager.settings.schema.value)
        idle()
        assertNull(manager.settings.schema.value)
    }

    @Test
    fun theOldServiceDoesNotEndTheNewOne() {
        val manager = WatchManager.of(RuntimeEnvironment.getApplication())
        val old = FakeDevice().also { it.ready = true }
        val oldSettings = manager.services(old)[0]
        oldSettings.sync()
        idle()
        val new = FakeDevice().also { it.ready = true }
        manager.services(new)[0].sync()
        idle()
        oldSettings.unsync()
        idle()
        assertNotNull(manager.settings.schema.value)
    }
}
