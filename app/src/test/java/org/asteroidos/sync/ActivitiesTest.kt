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

package org.asteroidos.sync

import android.Manifest
import android.app.Application
import android.bluetooth.BluetoothManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Binder
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.asteroidos.sync.services.NLService
import org.asteroidos.sync.services.SynchronizationService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w412dp-h892dp")
class ActivitiesTest {
    @get:Rule
    val compose = createEmptyComposeRule()
    private val app: Application = RuntimeEnvironment.getApplication()

    @Before
    fun setUp() {
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE, true)
        shadowOf(app.getSystemService(BluetoothManager::class.java).adapter).setEnabled(true)
        shadowOf(app.getSystemService(LocationManager::class.java)).setLocationEnabled(true)
        shadowOf(app).setComponentNameAndServiceForBindService(
            ComponentName(app, SynchronizationService::class.java), Binder()
        )
    }

    private fun grantAll() {
        shadowOf(app).grantPermissions(
            Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.POST_NOTIFICATIONS,
            Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CALL_LOG, Manifest.permission.READ_CONTACTS
        )
        Settings.Secure.putString(
            app.contentResolver, "enabled_notification_listeners",
            ComponentName(app, NLService::class.java).flattenToString()
        )
        shadowOf(app.getSystemService(PowerManager::class.java)).setIgnoringBatteryOptimizations(app.packageName, true)
    }

    private fun text(id: Int) = compose.onNodeWithText(app.getString(id))

    @Test
    fun nothingMissingGoesStraightOn() {
        grantAll()
        val activity = Robolectric.buildActivity(PermissionsActivity::class.java).setup().get()
        val next = shadowOf(activity).nextStartedActivity
        assertEquals(MainActivity::class.java.name, next.component!!.className)
        assertEquals(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_TASK_ON_HOME, next.flags)
        assertTrue(activity.isFinishing)
    }

    @Test
    fun nobodyPassesWithoutThePermissions() {
        val activity = Robolectric.buildActivity(PermissionsActivity::class.java).setup().get()
        text(R.string.get_started).performClick()
        text(R.string.find_a_watch).performClick()
        text(R.string.please_grant_permissions).assertIsDisplayed()
        assertNull(shadowOf(activity).nextStartedActivity)
        assertFalse(activity.isFinishing)
    }

    @Test
    fun aGrantOutsideTheAppCounts() {
        val controller = Robolectric.buildActivity(PermissionsActivity::class.java).setup()
        text(R.string.get_started).performClick()
        grantAll()
        controller.pause().resume()
        text(R.string.find_a_watch).performClick()
        assertTrue(controller.get().isFinishing)
    }

    @Test
    fun aPhoneWithoutBleIsToldSo() {
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE, false)
        grantAll()
        val activity = Robolectric.buildActivity(PermissionsActivity::class.java).setup().get()
        text(R.string.intro_slideerror_subtitle).assertIsDisplayed()
        assertNull(shadowOf(activity).nextStartedActivity)
    }

    @Test
    fun withoutLocationTheScanAsksForIt() {
        grantAll()
        shadowOf(app.getSystemService(LocationManager::class.java)).setLocationEnabled(false)
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        text(R.string.location_disabled_message).assertIsDisplayed()
        controller.recreate()
        text(R.string.location_disabled_message).assertIsDisplayed()
        compose.onNodeWithText(app.getString(android.R.string.cancel)).performClick()
        assertTrue(controller.get().isFinishing)
    }

    @Test
    fun aDisabledBluetoothIsAskedFor() {
        grantAll()
        shadowOf(app.getSystemService(BluetoothManager::class.java).adapter).setEnabled(false)
        app.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(MainActivity.PREFS_DEFAULT_MAC_ADDR, "00:11:22:33:44:55").commit()
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        assertEquals(
            "android.bluetooth.adapter.action.REQUEST_ENABLE", shadowOf(activity).nextStartedActivityForResult.intent.action
        )
    }

    @Test
    fun theServiceIsStartedAndStoppedWithoutAWatch() {
        grantAll()
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        assertEquals(SynchronizationService::class.java.name, shadowOf(app).nextStartedService.component!!.className)
        controller.recreate()
        shadowOf(Looper.getMainLooper()).idle()
        assertNull(shadowOf(app).nextStoppedService)
        controller.pause().stop().destroy()
        assertEquals(SynchronizationService::class.java.name, shadowOf(app).nextStoppedService.component!!.className)
    }
}
