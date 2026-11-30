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
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import org.asteroidos.sync.R
import org.asteroidos.sync.ui.SyncTheme
import org.asteroidos.sync.watchmanager.protocol.Schema
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** A list is where it was when one comes back to it */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "en-w412dp-h500dp")
class PlacesTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()
    private val restoration by lazy { StateRestorationTester(compose) }
    private var schema by mutableStateOf<Schema?>(sampleSchema)

    private fun string(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    private fun settings() = restoration.setContent {
        SyncTheme(dynamic = false) { SettingsPages(schema, 104.dp, {}, { Text("send") }) { onPick -> remember { SampleHost(onPick = onPick) } } }
    }

    private fun place(text: String): Rect = compose.onNodeWithText(text).fetchSemanticsNode().boundsInRoot

    /** Not at the end, so that the offset counts too */
    private fun scroll() {
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Gestures"))
        compose.onRoot().performTouchInput { swipeUp(centerY, centerY - 37f) }
        compose.waitForIdle()
    }

    private fun staysWhere(text: String, leave: () -> Unit) {
        scroll()
        val before = place(text)
        assertTrue("$before", before.top > 0)
        leave()
        compose.waitForIdle()
        assertEquals(before, place(text))
    }

    private fun arrow() = compose.onNodeWithContentDescription(string(R.string.back)).performClick()

    @Test
    fun afterTheArrow() {
        settings()
        staysWhere("Time zone") {
            compose.onNodeWithText("Time zone").performClick()
            arrow()
        }
    }

    @Test
    fun afterTheBackKey() {
        settings()
        staysWhere("Time zone") {
            compose.onNodeWithText("Time zone").performClick()
            compose.waitForIdle()
            compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        }
    }

    @Test
    fun afterTheGesture() {
        settings()
        staysWhere("Time zone") {
            compose.onNodeWithText("Time zone").performClick()
            compose.waitForIdle()
            for (step in listOf(0f, 0.4f, 0.9f)) {
                compose.runOnUiThread {
                    val event = BackEventCompat(1f, 1f, step, BackEventCompat.EDGE_LEFT)
                    compose.activity.onBackPressedDispatcher.run { if (step == 0f) dispatchOnBackStarted(event) else dispatchOnBackProgressed(event) }
                }
                compose.waitForIdle()
            }
            compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        }
    }

    /** One page is still leaving when the next is opened */
    @Test
    fun theNextPageBeginsAtItsBeginning() {
        settings()
        open("Display")
        compose.onNodeWithText("Tap to wake", substring = true).performScrollTo()
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        repeat(6) { compose.mainClock.advanceTimeByFrame() }
        compose.onNodeWithText("Quick panel").performClick()
        compose.mainClock.autoAdvance = true
        compose.onNodeWithText("Fixed row").assertIsDisplayed()
        assertTrue(place("Quick panel").top > 0)
    }

    @Test
    fun afterRecreation() {
        settings()
        staysWhere("Time zone") { restoration.emulateSavedInstanceStateRestore() }
    }

    @Test
    fun afterRecreationOnThePage() {
        settings()
        staysWhere("Time zone") {
            compose.onNodeWithText("Time zone").performClick()
            restoration.emulateSavedInstanceStateRestore()
            arrow()
        }
    }

    @Test
    fun afterAValueWasChangedOnThePage() {
        settings()
        staysWhere("Time zone") {
            compose.onNodeWithText("Time zone").performClick()
            schema = Schema(sampleSchema.pages.map { page ->
                page.copy(fields = page.fields.map { if (it.key == "timezone.name") it.with("Europe/Berlin") else it })
            })
            compose.waitForIdle()
            arrow()
        }
    }

    @Test
    fun afterTheWatchDescribedItselfAgain() {
        settings()
        staysWhere("Time zone") {
            schema = null
            compose.waitForIdle()
            schema = sampleSchema
        }
    }

    @Test
    fun onAPage() {
        settings()
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Wi-Fi"))
        compose.onNodeWithText("Wi-Fi").performClick()
        compose.onNodeWithText("Forget a network").performScrollTo()
        val before = place("Forget a network")
        restoration.emulateSavedInstanceStateRestore()
        assertEquals(before, place("Forget a network"))
    }

    private fun open(page: String) {
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(page))
        compose.onNodeWithText(page).performClick()
    }

    @Test
    fun wallpapersOpenAtOnce() {
        settings()
        open("Wallpaper")
        compose.onNodeWithText("send").assertExists()
        compose.onAllNodesWithText("Change").assertCountEquals(0)
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("send").assertExists()
        arrow()
        compose.onNodeWithText("Display").assertExists()
    }

    @Test
    fun theFaceIsOnlyATab() {
        settings()
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Wallpaper"))
        compose.onAllNodesWithText("Watch face").assertCountEquals(0)
        // Nor among the pages that are not known
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Gestures"))
        compose.onAllNodesWithText("Watch face").assertCountEquals(0)
        compose.onAllNodesWithText("Face").assertCountEquals(0)
    }

    /** Nothing stays behind of a group that has no page */
    @Test
    fun aGroupWithoutPagesLeavesNoGap() {
        schema = Schema(sampleSchema.pages.filter { it.id in setOf("display", "face", "time") })
        settings()
        assertEquals(place("Display").bottom + 16, place("Time").top)
    }

    @Test
    fun withNothingButTheFaceTheListIsEmpty() {
        schema = Schema(sampleSchema.pages.filter { it.id == "face" })
        settings()
        compose.onAllNodesWithText("Watch face").assertCountEquals(0)
        compose.onNodeWithText("Settings").assertExists()
    }

    /** A face among other settings is still chosen behind its button */
    @Test
    fun theNightstandFaceKeepsItsPage() {
        settings()
        open("Nightstand")
        compose.onNodeWithText("Change").performScrollTo().performClick()
        compose.onAllNodesWithText("Circle Shades").onFirst().assertExists()
        arrow()
        compose.onNodeWithText("Change").assertExists()
        arrow()
        compose.onNodeWithText("Display").assertExists()
    }
}
