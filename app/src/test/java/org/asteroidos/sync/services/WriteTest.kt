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

package org.asteroidos.sync.services

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothGattCharacteristic
import org.asteroidos.sync.asteroid.AsteroidBleManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WriteTest {
    private val known = UUID(1, 1)
    private val unknown = UUID(2, 2)
    private val secret = "hunter22hunter22".toByteArray()
    private var failed = 0

    private fun logged() = ShadowLog.getLogs().joinToString("\n") { it.tag + " " + it.msg }

    private fun service(): SynchronizationService {
        val service = Robolectric.buildService(SynchronizationService::class.java).create().get()
        service.onDeviceConnected(BluetoothAdapter.getDefaultAdapter().getRemoteDevice("00:00:00:00:00:01"))
        val field = SynchronizationService::class.java.getDeclaredField("mBleMngr").apply { isAccessible = true }
        (field.get(service) as AsteroidBleManager).sendingCharacteristics = hashMapOf(
            known to BluetoothGattCharacteristic(known, BluetoothGattCharacteristic.PROPERTY_WRITE, BluetoothGattCharacteristic.PERMISSION_WRITE),
        )
        return service
    }

    private fun assertNotLogged() {
        val log = logged()
        assertFalse(log.contains(secret.contentToString()))
        assertFalse(log.contains(secret.joinToString("-") { "%02X".format(it) }))
        assertFalse(log.contains(secret.joinToString("") { "%02x".format(it) }, ignoreCase = true))
        assertFalse(log.contains(String(secret)))
    }

    @Test
    fun whatIsWrittenIsNotLogged() {
        val service = service()
        assertTrue(service.has(known))
        assertFalse(service.has(unknown))
        service.write(known, secret, true, {}, {})
        service.write(known, secret, false, {}, {})
        service.write(unknown, secret, true, {}, { failed++ })
        assertEquals(1, failed)
        assertNotLogged()
    }

    @Test
    fun withoutAConnectionItFails() {
        val service = Robolectric.buildService(SynchronizationService::class.java).create().get()
        service.write(known, secret, true, {}, { failed++ })
        assertEquals(1, failed)
        assertNotLogged()
    }
}
