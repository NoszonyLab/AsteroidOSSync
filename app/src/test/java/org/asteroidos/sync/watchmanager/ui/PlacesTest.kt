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

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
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
    private val host = SampleHost()
    private var schema by mutableStateOf<Schema?>(sampleSchema)

    private fun string(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    private fun settings() = restoration.setContent {
        SyncTheme(dynamic = false) { SettingsPages(schema, 104.dp, {}, null, {}) { host } }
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
}
