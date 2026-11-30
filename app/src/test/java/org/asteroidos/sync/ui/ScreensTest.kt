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

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.asteroidos.sync.NotificationPreferences.NotificationOption
import org.asteroidos.sync.R
import org.asteroidos.sync.asteroid.IAsteroidDevice.ConnectionState
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import androidx.compose.ui.graphics.Color as ComposeColor

/** Every screen in both themes and two languages; drawn with -Pscreenshots */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [34])
class ScreensTest(private val language: String, private val mode: String, private val size: String) {
    @get:Rule(order = 0)
    val qualifiers = object : ExternalResource() {
        override fun before() = RuntimeEnvironment.setQualifiers("$language-$size-$mode-xhdpi")
    }

    @get:Rule(order = 1)
    val compose = createComposeRule()

    private fun draw(name: String, act: () -> Unit = {}, screen: @Composable () -> Unit) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            SyncTheme(dark = mode != "notnight", dynamic = DYNAMIC in name, content = screen)
        }
        compose.mainClock.advanceTimeBy(1000)
        act()
        compose.mainClock.advanceTimeBy(1000)
        val small = if (size == SMALL) "-small" else ""
        val file = "build/outputs/roborazzi/$name$small-$language-${if (mode == "notnight") "light" else "dark"}.png"
        if (DIALOG in name) captureScreenRoboImage(file) else compose.onRoot().captureRoboImage(file)
    }

    @Test
    fun welcome() = draw("welcome") { WelcomeScreen {} }

    @Test
    fun permissions() = draw("permissions") {
        PermissionsScreen(permissionRows(), string(R.string.find_a_watch)) {}
    }

    @Test
    fun unsupported() = draw("unsupported-android-go") {
        UnsupportedScreen(
            string(R.string.intro_slideandroidgo_title),
            string(R.string.intro_slideandroidgo_subtitle)
        )
    }

    @Test
    fun unsupportedNoBle() = draw("unsupported-no-ble") {
        UnsupportedScreen(
            string(R.string.intro_slideerror_title),
            string(R.string.intro_slideerror_subtitle)
        )
    }

    @Test
    fun scanning() = draw("scan-searching") { ScanScreen(listOf("fresh", null), true, {}, {}, {}) }

    @Test
    fun scanned() = draw("scan-stopped") { ScanScreen(listOf("fresh", null), false, {}, {}, {}) }

    @Test
    fun nothingFound() = draw("scan-nothing") { ScanScreen(emptyList(), false, {}, {}, {}) }

    @Test
    fun connecting() = draw("connecting") { Device(ConnectionState.STATUS_CONNECTING) }

    @Test
    fun disconnected() = draw("disconnected") { Device(ConnectionState.STATUS_DISCONNECTED) }

    @Test
    fun connected() = draw("main") { Device(ConnectionState.STATUS_CONNECTED) }

    @Test
    fun connectedEnd() = draw("main-end", {
        compose.mainClock.autoAdvance = true
        compose.onNodeWithText(string(R.string.share_internet_fast)).performScrollTo()
    }) { Device(ConnectionState.STATUS_CONNECTED) }

    @Test
    fun backupOff() = draw("main-backup-off", {
        compose.mainClock.autoAdvance = true
        compose.onNodeWithText(string(R.string.backup)).performScrollTo()
    }) { Device(ConnectionState.STATUS_CONNECTED) }

    @Test
    fun backupOn() = draw("main-backup-on", {
        compose.mainClock.autoAdvance = true
        compose.onNodeWithText(string(R.string.backup)).performScrollTo().performClick()
        compose.onNodeWithText(string(R.string.backup)).performScrollTo()
    }) { Device(ConnectionState.STATUS_CONNECTED) }

    @Test
    fun connectedDynamic() = draw("main-$DYNAMIC") { Device(ConnectionState.STATUS_CONNECTED) }

    @Test
    fun tabs() = draw("main-tabs") {
        TabbedPage(WatchTab.entries, WatchTab.WATCH, {}) { Device(ConnectionState.STATUS_CONNECTED, it) }
    }

    @Test
    fun notifications() = draw("notifications", { compose.onNodeWithText("Messages").performClick() }) {
        NotificationsScreen(apps(), {}) { _, _ -> }
    }

    @Test
    fun noNotifications() = draw("notifications-empty") { NotificationsScreen(emptyList(), {}) { _, _ -> } }

    @Test
    fun weather() = draw("weather") { Weather(false) }

    @Test
    fun weatherAutomatic() = draw("weather-automatic") { Weather(true) }

    @Test
    fun weatherKey() = draw("weather-$DIALOG", {
        compose.onNodeWithContentDescription(string(R.string.set_owm_api_key)).performClick()
    }) { Weather(false) }

    @Composable
    private fun Device(status: ConnectionState, space: Dp = 16.dp) =
        DeviceScreen("fresh", status, 78, DeviceActions(), space)

    @Composable
    private fun Weather(automatic: Boolean) = WeatherScreen(automatic, {}, "key", {}, {}, {}) {
        // the map itself needs the network
        Box(Modifier
            .fillMaxSize()
            .background(ComposeColor(0xFFDCEBDD)))
    }

    private fun string(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    private fun permissionRows() = listOf(
        R.string.intro_slide3_title to R.string.intro_slide3_subtitle,
        R.string.intro_slide6_title to R.string.intro_slide6_subtitle,
        R.string.intro_slide4_title to R.string.intro_slide4_subtitle,
        R.string.intro_slide5_title to R.string.intro_slide5_subtitle,
        R.string.intro_phonestateslide_title to R.string.intro_phonestateslide_subtitle
    ).mapIndexed { i, (title, text) -> PermissionRow(string(title), string(text), i < 2) {} }

    private fun apps() = listOf("Calendar", "Messages", "Mail", "Music", "Phone", "Shop").mapIndexed { i, name ->
        val icon = Bitmap.createBitmap(132, 132, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.HSVToColor(floatArrayOf(i * 55f, 0.45f, 0.9f)))
        }
        AppEntry(name, name, icon.asImageBitmap(), NotificationOption.entries[i])
    }

    companion object {
        private const val DYNAMIC = "dynamic"
        private const val DIALOG = "dialog"
        private const val SMALL = "w360dp-h640dp"

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0} {1} {2}")
        fun variants() = listOf("en", "pl").flatMap { l -> listOf("notnight", "night").map { arrayOf(l, it, "w412dp-h892dp") }
        } + listOf("pl", "de", "ar").map { arrayOf(it, "notnight", SMALL) }
    }
}
