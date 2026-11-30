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

package org.asteroidos.sync.ui

import android.app.Application
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import org.asteroidos.sync.NotificationPreferences
import org.asteroidos.sync.NotificationPreferences.NotificationOption
import org.asteroidos.sync.R
import org.asteroidos.sync.asteroid.IAsteroidDevice.ConnectionState
import org.asteroidos.sync.backup.SettingsBackup
import org.asteroidos.sync.connectivity.InternetService
import org.asteroidos.sync.connectivity.SilentModeService
import org.asteroidos.sync.connectivity.TimeService
import org.asteroidos.sync.internet.RfcommPath
import org.asteroidos.sync.services.PhoneStateReceiver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w412dp-h892dp")
class BehaviourTest {
    @get:Rule
    val compose = createComposeRule()
    private val app: Application = RuntimeEnvironment.getApplication()

    private fun prefs(name: String) = app.getSharedPreferences(name, Context.MODE_PRIVATE)

    private fun device(status: ConnectionState, actions: DeviceActions = DeviceActions()) =
        compose.setContent { SyncTheme(dynamic = false) { DeviceScreen("fresh", status, 50, actions) } }

    private fun flip(title: Int, prefsName: String, key: String, default: Boolean) {
        device(ConnectionState.STATUS_CONNECTED)
        val row = compose.onNodeWithText(app.getString(title)).performScrollTo()
        if (default) row.assertIsOn() else row.assertIsOff()
        row.performClick()
        if (default) row.assertIsOff() else row.assertIsOn()
        assertEquals(!default, prefs(prefsName).getBoolean(key, default))
        // another screen, such as the old one of a downgrade, changes it too
        prefs(prefsName).edit().putBoolean(key, default).commit()
        compose.waitForIdle()
        if (default) row.assertIsOn() else row.assertIsOff()
    }

    @Test
    fun time() = flip(R.string.synchronize_time, TimeService.PREFS_NAME, TimeService.PREFS_SYNC_TIME, true)

    @Test
    fun silence() =
        flip(R.string.switch_phone_notifications, SilentModeService.PREFS_NAME, SilentModeService.PREF_RINGER, false)

    @Test
    fun calls() =
        flip(R.string.show_calls_on_watch, PhoneStateReceiver.PREFS_NAME, PhoneStateReceiver.PREF_SEND_CALL_STATE, true)

    @Test
    fun internet() = flip(R.string.share_internet, InternetService.PREFS_NAME, InternetService.PREF_ENABLED, false)

    @Test
    fun backup() = flip(R.string.backup, SettingsBackup.PREFS_NAME, SettingsBackup.PREF_ENABLED, false)

    @Test
    fun fastPath() = flip(R.string.share_internet_fast, InternetService.PREFS_NAME, RfcommPath.PREF_FAST, true)

    @Test
    @Config(sdk = [28])
    fun noInternetBelowAndroid10() {
        device(ConnectionState.STATUS_CONNECTED)
        compose.onNodeWithText(app.getString(R.string.show_calls_on_watch)).performScrollTo()
        compose.onAllNodesWithText(app.getString(R.string.share_internet)).fetchSemanticsNodes().let {
            assertEquals(0, it.size)
        }
        assertEquals(0, compose.onAllNodesWithText(app.getString(R.string.share_internet_fast)).fetchSemanticsNodes().size)
    }

    @Test
    fun everyActionOfAConnectedWatch() {
        val done = mutableListOf<String>()
        device(ConnectionState.STATUS_CONNECTED, actions(done))
        for (title in listOf(R.string.disconnect, R.string.find_my_watch, R.string.notifications_settings, R.string.weather_settings))
            compose.onNodeWithText(app.getString(title)).performScrollTo().performClick()
        for (title in listOf(R.string.unpair, R.string.grab_a_screenshot))
            compose.onNodeWithContentDescription(app.getString(title)).performScrollTo().performClick()
        assertEquals(listOf("disconnect", "find", "notifications", "weather", "unpair", "screenshot"), done)
    }

    @Test
    fun aDisconnectedWatchCanBeConnectedAndUnpaired() {
        val done = mutableListOf<String>()
        device(ConnectionState.STATUS_DISCONNECTED, actions(done))
        compose.onNodeWithText(app.getString(R.string.connect)).performClick()
        compose.onNodeWithContentDescription(app.getString(R.string.unpair)).performClick()
        assertEquals(listOf("connect", "unpair"), done)
    }

    private fun actions(done: MutableList<String>) = DeviceActions(
        { done += "connect" }, { done += "disconnect" }, { done += "unpair" }, { done += "find" },
        { done += "screenshot" }, { done += "notifications" }, { done += "weather" }
    )

    @Test
    fun notifyingAppsAndTheirOptions() {
        install("org.example.b", "Alpha")
        install("org.example.Upper", "beta")
        install("org.example.quiet", "Quiet")
        for (name in listOf("org.example.Upper", "org.example.b", "org.example.gone"))
            NotificationPreferences.putPackageToSeen(app, name)
        val apps = loadNotifyingApps(app)
        assertEquals(listOf("Alpha", "beta"), apps.map { it.label })
        compose.setContent {
            SyncTheme(dynamic = false) {
                NotificationsScreen(apps, {}) { app, option ->
                    NotificationPreferences.saveNotificationPreferenceForApp(
                        RuntimeEnvironment.getApplication(), app.packageName, option.asInt()
                    )
                }
            }
        }
        compose.onNodeWithText("beta").performClick()
        compose.onNodeWithText(app.getString(R.string.notification_type_strong_vibra)).performClick()
        assertEquals(
            NotificationOption.STRONG_VIBRATION,
            NotificationPreferences.getNotificationPreferenceForApp(app, "org.example.Upper")
        )
        assertEquals(
            NotificationOption.DEFAULT, NotificationPreferences.getNotificationPreferenceForApp(app, "org.example.b")
        )
    }

    private fun install(name: String, label: String) {
        shadowOf(app.packageManager).installPackage(PackageInfo().apply {
            packageName = name
            applicationInfo = ApplicationInfo().apply {
                packageName = name
                nonLocalizedLabel = label
            }
        })
    }

    @Test
    fun theAreaButtonIsThereOnlyForAChosenPlace() {
        var used = 0
        var auto: Boolean? = null
        compose.setContent {
            SyncTheme(dynamic = false) { WeatherScreen(false, { auto = it }, "", {}, { used++ }, {}) {} }
        }
        compose.onNodeWithText(app.getString(R.string.use_this_area)).performClick()
        compose.onNodeWithText(app.getString(R.string.synchronize_weather)).performClick()
        assertEquals(1, used)
        assertEquals(true, auto)
    }

    @Test
    @Config(qualifiers = "pl-w360dp-h640dp")
    fun theTitleFitsANarrowPhone() {
        compose.setContent { SyncTheme(dynamic = false) { WeatherScreen(false, {}, "", {}, {}, {}) {} } }
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(app.getString(R.string.weather_settings))
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertFalse(layouts.single().hasVisualOverflow)
        assertFalse(layouts.single().isLineEllipsized(0))
    }
}
