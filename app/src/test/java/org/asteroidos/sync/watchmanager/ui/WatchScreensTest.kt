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
package org.asteroidos.sync.watchmanager.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.util.TimeZone
import org.asteroidos.sync.R
import org.asteroidos.sync.shared.*
import org.asteroidos.sync.ui.SyncTheme
import org.asteroidos.sync.ui.TabbedPage
import org.asteroidos.sync.ui.WatchTab
import org.asteroidos.sync.watchmanager.model.Failure
import org.asteroidos.sync.watchmanager.model.PackageState
import org.asteroidos.sync.watchmanager.model.PickedFile
import org.asteroidos.sync.watchmanager.model.Wallpapers
import org.asteroidos.sync.watchmanager.protocol.Job
import org.asteroidos.sync.watchmanager.protocol.JobResult
import org.asteroidos.sync.watchmanager.protocol.WatchPackage
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** The screens of the watch manager in both themes and two languages; drawn with -Pscreenshots */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [34])
class WatchScreensTest(private val language: String, private val mode: String) {
    @get:Rule(order = 0)
    val qualifiers = object : ExternalResource() {
        override fun before() = RuntimeEnvironment.setQualifiers("$language-w412dp-h892dp-$mode-xhdpi")
    }

    @get:Rule(order = 1)
    val compose = createComposeRule()

    private val host = SampleHost()

    private fun draw(name: String, dialog: Boolean = false, act: () -> Unit = {}, screen: @Composable () -> Unit) {
        compose.mainClock.autoAdvance = false
        compose.setContent { SyncTheme(dark = mode != "notnight", dynamic = false, content = screen) }
        compose.mainClock.advanceTimeBy(1000)
        act()
        // A sheet takes a few frames before it begins to move
        repeat(10) {
            ShadowLooper.idleMainLooper()
            compose.mainClock.advanceTimeBy(300)
        }
        val file = "build/outputs/roborazzi/watch-$name-$language-${if (mode == "notnight") "light" else "dark"}.png"
        if (dialog) captureScreenRoboImage(file) else compose.onRoot().captureRoboImage(file)
    }

    private fun string(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    @Composable
    private fun Tabbed(tab: WatchTab, content: @Composable () -> Unit) = TabbedPage(WatchTab.entries, tab, {}) { content() }

    @Test
    fun settings() = draw("settings") { Tabbed(WatchTab.SETTINGS) { SettingsPages(sampleSchema, 104.dp, {}, null) { host } } }

    @Test
    fun settingsLoading() = draw("settings-loading") { SettingsScreen(null, 16.dp) {} }

    private fun page(id: String, name: String = id, dialog: Boolean = false, act: () -> Unit = {}) = draw("page-$name", dialog, act) {
        SettingsPageScreen(sampleSchema.pages.first { it.id == id }, sampleSchema, host, 16.dp) {}
    }

    @Test
    fun display() = page("display")

    @Test
    fun nightstand() = page("nightstand")

    @Test
    fun quickPanel() = page("quickpanel")

    @Test
    fun time() = page("time")

    @Test
    fun setTime() = page("time", "time-dialog", true) { compose.onNodeWithText(string(Res.string.wm_set_by_hand)).performClick() }

    @Test
    fun wifi() = page("wifi")

    @Test
    fun connect() = page("wifi", "wifi-dialog", true) { compose.onNodeWithText(string(Res.string.wm_connect_network)).performScrollTo().performClick() }

    private fun zones(name: String, fontScale: Float = 1f, tabs: Boolean = false, act: () -> Unit = {}) {
        RuntimeEnvironment.setFontScale(fontScale)
        draw(name, act = {
            // The names are looked up in the background
            repeat(40) {
                Thread.sleep(50)
                ShadowLooper.idleMainLooper()
                compose.mainClock.advanceTimeBy(100)
            }
            act()
        }) {
            val page = @Composable {
                ZonesScreen(
                    string(Res.string.wm_page_timezone), sampleZones, "America/New_York", true, if (tabs) 104.dp else 16.dp, {}, {},
                    SAMPLE_NOW, TimeZone.getTimeZone("Europe/Warsaw"),
                )
            }
            if (tabs) Tabbed(WatchTab.SETTINGS) { page() } else page()
        }
    }

    @Test
    fun zones() = zones("zones", tabs = true)

    @Test
    fun zonesLargeFont() = zones("zones-large-font", 2f)

    @Test
    fun zonesSearch() = zones("zones-search") { compose.onNode(hasSetTextAction()).performTextReplacement(if (language == "pl") "niem" else "germ") }

    @Test
    fun zonesOffset() = zones("zones-offset") { compose.onNode(hasSetTextAction()).performTextReplacement("+1") }

    @Test
    fun zonesNothing() = zones("zones-nothing") { compose.onNode(hasSetTextAction()).performTextReplacement("Atlantis") }

    @Test
    fun zonesSelected() = zones("zones-selected") { compose.onNode(hasSetTextAction()).performTextReplacement("-5") }

    @Test
    fun zonesScrolled() = zones("zones-scrolled", tabs = true) {
        compose.onNode(hasScrollToNodeAction()).performScrollToIndex(16)
    }

    @Test
    fun power() = page("power", "power-dialog", true) { compose.onNodeWithText(string(Res.string.wm_reboot)).performClick() }

    @Test
    fun about() = page("about")

    @Test
    fun faces() = draw("faces") {
        Tabbed(WatchTab.FACES) { PicturesScreen(string(R.string.watch_faces), "faces", host.lists["faces"], "008", host, 104.dp, null, onPick = {}) }
    }

    private fun wallpapers(name: String, state: Wallpapers.State) = draw(name) {
        PicturesScreen(string(Res.string.wm_page_wallpaper), "wallpapers", host.lists["wallpapers"], "system/2", host, 16.dp, {}, onPick = {}) {
            WallpaperSend(state, {}, {}, {})
        }
    }

    @Test
    fun wallpapers() = wallpapers("wallpapers", Wallpapers.State.Idle)

    @Test
    fun wallpaperSending() = wallpapers("wallpapers-sending", Wallpapers.State.Sending(40, 100))

    @Test
    fun wallpaperFailed() = wallpapers("wallpapers-failed", Wallpapers.State.Failed(Failure(Failure.STALLED)))

    @Test
    fun crop() = draw("crop") { CropScreen(wallpaper(3, 768), 1f, true, {}) {} }

    private val packages = listOf(
        WatchPackage("asteroid-charge-control", "1.0-r0", "Charge Control", null, 84_000, true),
        WatchPackage("asteroid-jukebox", "0.4-r2", "Jukebox", null, 912_000, true),
        WatchPackage("asteroid-settings", "1.2-r0", "Settings", null, 0, false),
    )

    private val file = object : PickedFile {
        override val name = "asteroid-ride_0.1.0_armv7vehf-neon.ipk"
        override val size = 325_000L
        override val sha256 = ByteArray(32)
        override suspend fun read(offset: Long, length: Int) = ByteArray(length)
        override fun delete() = Unit
    }

    private fun apps(name: String, state: PackageState, act: (() -> Unit)? = null) =
        draw("apps-$name", dialog = state != PackageState.Idle || act != null, act = act ?: {}) {
            Tabbed(WatchTab.APPS) { AppsScreen(packages, state, AppsActions(), 104.dp) }
        }

    @Test
    fun apps() = apps("list", PackageState.Idle)

    @Test
    fun noApps() = draw("apps-empty") { AppsScreen(emptyList(), PackageState.Idle, AppsActions(), 16.dp) }

    @Test
    fun install() = apps("install", PackageState.Confirm(file))

    @Test
    fun sending() = apps("sending", PackageState.Sending(file, 130_000))

    @Test
    fun installing() = apps("installing", PackageState.Working("install", "asteroid-ride", Job(7, "install", "asteroid-ride", "unpack", 40)))

    @Test
    fun installed() = apps("installed", PackageState.Finished(JobResult(7, "install", "asteroid-ride", "0.1.0", true, null, null)))

    @Test
    fun dependants() =
        apps("dependants", PackageState.Failed("remove", "asteroid-ride", Failure("has_dependants", "asteroid-ride-maps, asteroid-ride-voice")))

    @Test
    fun remove() = apps("remove", PackageState.Idle) { compose.onNodeWithText("Jukebox").performSemanticsAction(SemanticsActions.OnClick) }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0} {1}")
        fun variants() = listOf("en", "pl").flatMap { l -> listOf("notnight", "night").map { arrayOf(l, it) } }
    }
}
