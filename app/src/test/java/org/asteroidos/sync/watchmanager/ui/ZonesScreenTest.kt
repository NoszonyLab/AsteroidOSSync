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

import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedDispatcher
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import java.util.TimeZone
import org.asteroidos.sync.R
import org.asteroidos.sync.shared.*
import org.asteroidos.sync.ui.SyncTheme
import org.asteroidos.sync.watchmanager.protocol.Item
import org.asteroidos.sync.watchmanager.protocol.Schema
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "en-w412dp-h700dp")
class ZonesScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()
    private val restoration by lazy { StateRestorationTester(compose) }
    private val picked = ArrayList<String>()
    private var selected by mutableStateOf<String?>("Europe/Warsaw")
    private var enabled by mutableStateOf(true)

    private fun string(id: Int, vararg values: Any) = RuntimeEnvironment.getApplication().getString(id, *values)

    private fun wait(text: String) = compose.waitUntil(10_000) { compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }

    private var items by mutableStateOf<List<Item>?>(sampleZones)
    private var now by mutableLongStateOf(SAMPLE_NOW)

    private fun page(phone: String = "Europe/Warsaw") {
        restoration.setContent {
            SyncTheme(dynamic = false) {
                ZonesScreen("Time zone", items, selected, enabled, 16.dp, {}, { picked += it }, now, TimeZone.getTimeZone(phone))
            }
        }
        wait("Africa")
    }

    private fun search(text: String) = compose.onNode(hasSetTextAction()).performTextReplacement(text)

    private fun scrollTo(text: String) = compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(text))

    private fun count() = compose.onAllNodes(hasText("Found:", substring = true)).fetchSemanticsNodes().size

    @Test
    fun theChosenOneIsFirstAndSelectedInTheList() {
        page()
        compose.onNode(hasText("Warsaw")).assertIsDisplayed()
        compose.onNode(hasText("Warsaw") and hasText("Poland, UTC+1")).assertIsDisplayed()
        compose.onAllNodes(hasText("7:46", substring = true)).fetchSemanticsNodes().let { assertTrue(it.isNotEmpty()) }
        search("warsaw")
        compose.onNode(isSelected() and hasText("Warsaw")).assertIsSelected()
        assertEquals(
            Role.RadioButton,
            compose.onNode(isSelected() and hasText("Warsaw")).fetchSemanticsNode().config[SemanticsProperties.Role]
        )
    }

    @Test
    fun aZoneIsSetOnce() {
        page()
        search("tokyo")
        compose.onNode(hasText("Tokyo")).performClick()
        assertEquals(listOf("Asia/Tokyo"), picked)
        selected = "Asia/Tokyo"
        compose.waitForIdle()
        compose.onNode(hasText("Tokyo")).performClick()
        assertEquals(listOf("Asia/Tokyo"), picked)
    }

    @Test
    fun anotherDayIsTold() {
        page()
        search("auckland")
        compose.onNode(hasText("tomorrow")).assertIsDisplayed()
    }

    @Test
    fun nothingThatMatches() {
        page()
        search("atlantis")
        compose.onNodeWithText(string(Res.string.wm_no_zone, "atlantis")).assertIsDisplayed()
        compose.onNodeWithContentDescription(string(Res.string.wm_clear)).performClick()
        compose.onNodeWithText("Africa").assertExists()
        assertEquals(0, count())
    }

    @Test
    fun beforeTheListIsThereNothingIsMissing() {
        items = null
        restoration.setContent {
            SyncTheme(dynamic = false) { ZonesScreen("Time zone", items, selected, true, 16.dp, {}, {}, now, TimeZone.getTimeZone("Europe/Warsaw")) }
        }
        search("war")
        compose.onNodeWithText(string(Res.string.wm_loading)).assertExists()
        assertEquals(0, compose.onAllNodes(hasText("No time zone", substring = true)).fetchSemanticsNodes().size)
        items = sampleZones
        wait("Warsaw")
        compose.onNodeWithText(string(Res.string.wm_found, 1)).assertIsDisplayed()
        // Another watch
        items = null
        compose.waitForIdle()
        assertEquals(0, compose.onAllNodes(hasText("Warsaw")).fetchSemanticsNodes().size)
    }

    @Test
    fun theTimeIsNotAnnounced() {
        page()
        val live = SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)
        compose.onNode(live and hasText("Warsaw")).assertExists()
        val told = compose.onNode(live and hasText("Warsaw")).fetchSemanticsNode().config[SemanticsProperties.Text].map { it.text }
        now += 60_000
        compose.waitForIdle()
        compose.onAllNodes(hasText("7:47", substring = true)).fetchSemanticsNodes().let { assertTrue(it.isNotEmpty()) }
        assertEquals(told, compose.onNode(live and hasText("Warsaw")).fetchSemanticsNode().config[SemanticsProperties.Text].map { it.text })
    }

    /** The keyboard would be over what is told then */
    @Test
    fun choosingLeavesTheSearchField() {
        page()
        search("tokyo")
        compose.onNode(hasSetTextAction()).performClick().assertIsFocused()
        compose.onNode(hasText("Tokyo")).performClick()
        compose.onNode(hasSetTextAction()).assertIsNotFocused()
    }

    @Test
    fun theZoneOfThePhoneIsOffered() {
        page("Asia/Tokyo")
        compose.onNodeWithText(string(Res.string.wm_zone_phone, "Tokyo")).performClick()
        assertEquals(listOf("Asia/Tokyo"), picked)
        selected = "Asia/Tokyo"
        compose.waitForIdle()
        assertEquals(0, compose.onAllNodes(hasText(string(Res.string.wm_zone_phone, "Tokyo"))).fetchSemanticsNodes().size)
    }

    @Test
    fun aZoneThatTheWatchDoesNotOfferIsNotOffered() {
        page("Antarctica/Troll")
        assertEquals(0, compose.onAllNodes(hasText("Same as the phone", substring = true)).fetchSemanticsNodes().size)
    }

    @Test
    fun whatCannotBeSetIsOnlyShown() {
        enabled = false
        page("Asia/Tokyo")
        compose.onNodeWithText(string(Res.string.wm_unavailable), substring = true).assertIsDisplayed()
        search("tokyo")
        compose.onNode(hasText("Tokyo")).assertIsNotEnabled().performClick()
        assertTrue(picked.isEmpty())
    }

    @Test
    fun searchAndPlaceOutliveRecreation() {
        page()
        search("america")
        scrollTo("Toronto")
        val before = compose.onNodeWithText("Toronto").fetchSemanticsNode().boundsInRoot
        restoration.emulateSavedInstanceStateRestore()
        wait("Toronto")
        assertEquals(before, compose.onNodeWithText("Toronto").fetchSemanticsNode().boundsInRoot)
    }

    @Test
    fun aNewSearchBeginsAtItsBeginning() {
        page()
        scrollTo("Toronto")
        search("europe")
        compose.onNodeWithText("Found:", substring = true).assertIsDisplayed()
    }

    @Test
    fun regionsAreHeadings() {
        page()
        search("tokyo")
        compose.onNode(hasText("Asia") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)).assertExists()
    }

    // In the settings

    private var schema by mutableStateOf<Schema?>(sampleSchema)
    private val hosts = ArrayList<SampleHost>()

    private fun settings() {
        compose.setContent {
            SyncTheme(dynamic = false) { SettingsPages(schema, 104.dp, {}, null) { onPick -> remember { SampleHost(onPick = onPick).also { hosts += it } } } }
        }
        scrollTo("Gestures")
    }

    private fun open() {
        compose.onNodeWithText("Time zone").performClick()
        wait("Africa")
    }

    private fun back(block: OnBackPressedDispatcher.() -> Unit) {
        compose.waitForIdle()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.block() }
        compose.waitForIdle()
    }

    private fun comesBack(leave: () -> Unit) {
        settings()
        val before = compose.onNodeWithText("Time zone").fetchSemanticsNode().boundsInRoot
        open()
        assertEquals(0, compose.onAllNodes(hasText("Change")).fetchSemanticsNodes().size)
        leave()
        compose.waitForIdle()
        assertEquals(before, compose.onNodeWithText("Time zone").fetchSemanticsNode().boundsInRoot)
    }

    @Test
    fun theArrow() = comesBack { compose.onNodeWithContentDescription(string(R.string.back)).performClick() }

    @Test
    fun theBackKey() = comesBack { back { onBackPressed() } }

    @Test
    fun theGesture() = comesBack {
        back { dispatchOnBackStarted(BackEventCompat(1f, 1f, 0f, BackEventCompat.EDGE_LEFT)) }
        back { dispatchOnBackProgressed(BackEventCompat(1f, 1f, 0.7f, BackEventCompat.EDGE_LEFT)) }
        back { onBackPressed() }
    }

    @Test
    fun afterASearchToo() = comesBack {
        search("berlin")
        compose.onNode(hasText("Berlin")).performClick()
        assertEquals(listOf("timezone.name" to "Europe/Berlin"), hosts.last().set)
        back { onBackPressed() }
    }

    @Test
    fun aLostConnectionLeavesThePageAsItIs() {
        settings()
        open()
        search("berlin")
        schema = null
        compose.waitForIdle()
        compose.onNode(hasText("Berlin")).assertIsDisplayed()
        schema = sampleSchema
        compose.waitForIdle()
        compose.onNode(hasText("Berlin")).assertIsDisplayed()
        compose.onNode(hasSetTextAction() and hasText("berlin")).assertExists()
    }

    /** Asked before it is sent, where the watch wants that */
    @Test
    fun aQuestionComesFirst() {
        schema = Schema(sampleSchema.pages.map { page -> page.copy(fields = page.fields.map { if (it.key == "timezone.name") it.copy(confirm = true) else it }) })
        settings()
        open()
        search("berlin")
        compose.onNode(hasText("Berlin")).performClick()
        assertTrue(hosts.last().set.isEmpty())
        compose.onNodeWithText(string(Res.string.wm_confirm_title)).assertIsDisplayed()
    }

    /** With other fields on its page it is chosen as before */
    @Test
    fun onlyAPageOfItsOwnIsTheList() {
        schema = Schema(sampleSchema.pages.map { page ->
            if (page.id != "timezone") page else page.copy(fields = page.fields + page.fields.single().copy(key = "timezone.other"))
        })
        settings()
        compose.onNodeWithText("Time zone").performClick()
        compose.waitForIdle()
        assertEquals(2, compose.onAllNodes(hasText("Change")).fetchSemanticsNodes().size)
    }
}
