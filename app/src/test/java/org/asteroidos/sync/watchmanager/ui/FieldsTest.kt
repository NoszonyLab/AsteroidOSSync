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

import android.graphics.Bitmap
import androidx.compose.foundation.clickable
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.dp
import org.asteroidos.sync.R
import org.asteroidos.sync.shared.*
import org.asteroidos.sync.ui.Move
import org.asteroidos.sync.ui.ScreenHost
import org.asteroidos.sync.ui.SyncTheme
import org.asteroidos.sync.watchmanager.android.WatchManager
import org.asteroidos.sync.watchmanager.model.PackageState
import org.asteroidos.sync.watchmanager.protocol.JobResult
import org.asteroidos.sync.watchmanager.protocol.Schema
import org.asteroidos.sync.watchmanager.protocol.Schema.ArgumentType
import org.asteroidos.sync.watchmanager.protocol.WatchPackage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "en-w412dp-h892dp")
class FieldsTest {
    @get:Rule
    val compose = createComposeRule()
    // A short list: a dialog with a text field never gets idle under Robolectric
    private val host = SampleHost(sampleZones.filter { it.id in setOf("Europe/Berlin", "Europe/Warsaw") })

    private fun string(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    private fun page(id: String) = compose.setContent {
        SyncTheme(dynamic = false) { SettingsPageScreen(sampleSchema.pages.first { it.id == id }, sampleSchema, host, 16.dp) {} }
    }

    private fun click(text: String) = compose.onNodeWithText(text).performScrollTo().performClick()

    @Test
    fun aSwitchIsSent() {
        page("display")
        compose.onNodeWithText("Always on Display").assertIsOn().performClick()
        assertEquals(listOf("display.aod" to false), host.set)
    }

    @Test
    fun whatIsNotAvailableCannotBeSet() {
        page("display")
        compose.onNodeWithText("Tap to wake", substring = true).performScrollTo().assertIsOff().assertIsNotEnabled()
        compose.onAllNodesWithText("Hologram").assertCountIs(0)
    }

    private fun androidx.compose.ui.test.SemanticsNodeInteractionCollection.assertCountIs(count: Int) =
        assertEquals(count, fetchSemanticsNodes().size)

    @Test
    fun aFieldWithoutEffectCannotBeSet() {
        page("nightstand")
        compose.onNodeWithText("Always on Display").assertIsNotEnabled()
    }

    @Test
    fun aSliderSendsWholeSteps() {
        page("display")
        compose.onNodeWithContentDescription("Brightness").performSemanticsAction(SemanticsActions.SetProgress) { it(33f) }
        assertEquals("display.brightness" to 30L, host.set.last())
    }

    @Test
    fun anOptionIsSent() {
        page("display")
        click("High")
        assertEquals(listOf("display.burn_in" to "high"), host.set)
    }

    @Test
    fun aFixedRowIsNeverShorter() {
        page("quickpanel")
        compose.onAllNodesWithText("Add").assertCountIs(1)
        compose.onNodeWithContentDescription("Change: Lock").performClick()
        compose.onAllNodesWithText("Flashlight").fetchSemanticsNodes().let { assertTrue(it.size > 1) }
        compose.onNodeWithContentDescription("Move down: Music").performClick()
        assertEquals("quickpanel.slider" to listOf("flashlightButton", "musicButton"), host.set.last())
    }

    @Test
    fun itemsWithPicturesHaveTheirOwnScreen() {
        page("wallpaper")
        click("Change")
        assertEquals(listOf("wallpaper.current"), host.picked)
    }

    @Test
    fun aZoneIsChosenFromAList() {
        page("timezone")
        click("Change")
        compose.onNodeWithText("Europe/Berlin").performClick()
        assertEquals(listOf("timezone.name" to "Europe/Berlin"), host.set)
    }

    @Test
    fun aRestartIsAskedFor() {
        page("power")
        click("Restart")
        assertTrue(host.acted.isEmpty())
        compose.onNodeWithText(string(R.string.cancel)).performClick()
        assertTrue(host.acted.isEmpty())
        click("Restart")
        compose.onAllNodesWithText("Restart")[2].performClick()
        assertEquals(listOf("power.reboot" to emptyMap<String, Any?>()), host.acted)
    }

    @Test
    fun anActionWithoutQuestionIsDone() {
        page("wifi")
        click("Disconnect from the network")
        assertEquals("wifi.disconnect", host.acted.single().first)
    }

    /** Without the dialog: one with a text field never gets idle under Robolectric */
    private fun connectForm(): ArgumentsState {
        val field = sampleSchema.field("wifi.connect")!!
        val type = field.type as Schema.FieldType.Action
        val state = ArgumentsState(field.key, type.arguments)
        compose.setContent { SyncTheme(dynamic = false) { ArgumentsForm(field, type, state, host) } }
        return state
    }

    @Test
    fun anOptionalPasswordIsLeftOut() {
        val state = connectForm()
        assertNull(state.values)
        compose.onNodeWithText("Cafe").performClick()
        assertEquals(mapOf<String, Any?>("id" to "b"), state.values)
    }

    @Test
    fun aTooShortPasswordIsNotSent() {
        val state = connectForm()
        compose.onNodeWithText("Cafe").performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("abc")
        assertNull(state.values)
        compose.onNode(hasSetTextAction()).performTextReplacement("abcdef")
        assertEquals(mapOf<String, Any?>("id" to "b", "pass" to "abcdef"), state.values)
    }

    @Test
    fun onlySavedNetworksCanBeForgotten() {
        page("wifi")
        click("Forget a network")
        compose.onAllNodesWithText("Cafe").assertCountIs(0)
        compose.onNodeWithText(string(Res.string.wm_confirm_forget)).assertExists()
    }

    @Test
    fun theLengthOfTextIsInBytes() {
        val argument = Schema.Argument("ssid", "", ArgumentType.Text(1, 4, false), false)
        assertEquals("żó", argumentValue(argument, "żó"))
        assertNull(argumentValue(argument, "żół"))
        assertNull(argumentValue(argument, ""))
        assertNull(argumentValue(argument, "a\u0000"))
        assertNull(argumentValue(argument, "\uD83D"))
    }

    @Test
    fun unknownPagesAreShownAndEmptyOnesNot() {
        compose.setContent { SyncTheme(dynamic = false) { SettingsScreen(sampleSchema, 16.dp) {} } }
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Gestures"))
        compose.onAllNodesWithText("Nothing that is known").assertCountIs(0)
    }

    private val packages = listOf(WatchPackage("a", "1", "App", null, 1, true), WatchPackage("b", "1", "System", null, 1, false))

    @Test
    fun removingIsAskedFor() {
        val removed = ArrayList<String>()
        compose.setContent { SyncTheme(dynamic = false) { AppsScreen(packages, PackageState.Idle, AppsActions(remove = { removed += it }), 16.dp) } }
        click("App")
        assertTrue(removed.isEmpty())
        compose.onNodeWithText(string(Res.string.wm_uninstall)).performClick()
        assertEquals(listOf("a"), removed)
    }

    @Test
    fun theSystemCannotBeRemoved() {
        compose.setContent { SyncTheme(dynamic = false) { AppsScreen(packages, PackageState.Idle, AppsActions(), 16.dp) } }
        click("System")
        compose.onAllNodesWithText(string(Res.string.wm_uninstall)).assertCountIs(0)
    }

    @Test
    fun whatCannotBeSetCannotBePicked() {
        var picked = 0
        compose.setContent {
            SyncTheme(dynamic = false) { PicturesScreen("x", "faces", host.lists["faces"], "008", host, 16.dp, null, false, { picked++ }) }
        }
        compose.onNodeWithText("Circle Shades").assertIsNotEnabled().performClick()
        assertEquals(0, picked)
    }

    @Test
    fun theNextResultIsShownAfterOneWasSwipedAway() {
        val results = List(2) { JobResult(it.toLong(), "install", "ride$it", "1", true, null, null) }
        var state by mutableStateOf<PackageState>(PackageState.Finished(results[0]))
        compose.setContent {
            SyncTheme(dynamic = false) { AppsScreen(packages, state, AppsActions(dismiss = { state = PackageState.Finished(results[1]) }), 16.dp) }
        }
        compose.onNodeWithText("ride0").assertIsDisplayed()
        compose.onNodeWithText("ride0").performTouchInput { swipeDown(endY = 3000f) }
        compose.onNodeWithText("ride1").assertIsDisplayed()
    }

    private enum class Where { CONTENT, CROP }

    @Test
    fun croppingComesBackToWhereItBegan() {
        val manager = WatchManager.of(RuntimeEnvironment.getApplication())
        compose.setContent {
            val picture by manager.picture.collectAsState()
            SyncTheme(dynamic = false) {
                ScreenHost(if (picture == null) Where.CONTENT else Where.CROP, { _, _ -> Move.UP }) {
                    if (it == Where.CROP) CropPage()
                    else {
                        var place by rememberSaveable { mutableStateOf("start") }
                        Text(place, Modifier.clickable { place = "wallpapers" })
                    }
                }
            }
        }
        compose.onNodeWithText("start").performClick()
        manager.picture.value = Bitmap.createBitmap(20, 20, Bitmap.Config.ARGB_8888)
        compose.onNodeWithText(string(Res.string.wm_crop_title)).assertExists()
        // Without the settings there is nothing to set it with
        compose.onAllNodesWithText(string(Res.string.wm_set_wallpaper)).assertCountIs(0)
        compose.onNodeWithContentDescription(string(R.string.back)).performClick()
        compose.onNodeWithText("wallpapers").assertExists()
        assertNull(manager.picture.value)
    }

    @Test
    fun whileTheWatchWorksTheSheetStays() {
        var state by mutableStateOf<PackageState>(PackageState.Working("install", "ride", null))
        var dismissed = 0
        compose.setContent { SyncTheme(dynamic = false) { AppsScreen(packages, state, AppsActions(dismiss = { dismissed++ }), 16.dp) } }
        compose.mainClock.autoAdvance = false
        compose.mainClock.advanceTimeBy(2000)
        compose.onNodeWithText(string(Res.string.wm_installing)).assertIsDisplayed()
        state = PackageState.Finished(JobResult(1, "install", "ride", "1", true, null, null))
        compose.mainClock.autoAdvance = true
        compose.onNodeWithText(string(Res.string.wm_done)).assertIsDisplayed().performClick()
        assertEquals(1, dismissed)
    }
}
