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

import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedDispatcher
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

enum class Place { ONE, TWO, THREE }

/** Screens on their way; the clock stands until it is moved */
abstract class MotionCases(scale: Float?) {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>(
        if (scale == null) EmptyCoroutineContext else object : MotionDurationScale {
            override val scaleFactor: Float = scale
        }
    )
    private var target by mutableStateOf(Place.ONE)

    /** What the model says, and the screens show */
    private var value by mutableStateOf("first")

    protected fun start() {
        compose.setContent {
            SyncTheme(dynamic = false) {
                ScreenHost(
                    target, { from, to -> if (to > from) Move.FORWARD else Move.BACK },
                    back = if (target == Place.ONE) null else Place.ONE, onBack = { target = Place.ONE },
                    keep = { it != Place.THREE }
                ) { place ->
                    var taps by rememberSaveable { mutableIntStateOf(0) }
                    val shown = whileActive(value)
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                        Text("$place taps $taps $shown", Modifier.clickable { taps++ })
                        Text("to TWO from $place", Modifier.clickable { target = Place.TWO })
                        Text("to THREE from $place", Modifier.clickable { target = Place.THREE })
                        Box(Modifier.size(10.dp, 3000.dp))
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
    }

    protected fun go(to: Place) = compose.runOnUiThread { target = to }
    protected fun model(text: String) = compose.runOnUiThread { value = text }
    protected fun now() = target
    protected fun midway() = frames(6)
    protected fun rest() = frames(200)
    protected fun frames(count: Int) = repeat(count) {
        ShadowLooper.idleMainLooper()
        compose.mainClock.advanceTimeByFrame()
    }
    protected fun shows(text: String) = compose.onNodeWithText(text).assertIsDisplayed()
    protected fun hides(text: String) = compose.onAllNodesWithText(text).assertCountEquals(0)
    protected fun tap(text: String) = compose.onNodeWithText(text).performClick()
    protected fun back(block: OnBackPressedDispatcher.() -> Unit) = compose.runOnUiThread { compose.activity.onBackPressedDispatcher.block() }
    protected fun at(progress: Float) = BackEventCompat(1f, 1f, progress, BackEventCompat.EDGE_LEFT)
    protected fun x(text: String) = compose.onNodeWithText(text).fetchSemanticsNode().positionInRoot.x
    protected fun hasBack() = compose.activity.onBackPressedDispatcher.hasEnabledCallbacks()
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w412dp-h892dp")
class MotionTest : MotionCases(null) {
    @Test
    fun stateIsKeptOverASwitch() {
        start()
        tap("ONE taps 0 first")
        midway()
        compose.onRoot().performTouchInput { swipeUp(centerY, centerY - 100f) }
        rest()
        val before = compose.onNodeWithText("to TWO from ONE").fetchSemanticsNode().positionInRoot
        assertTrue("$before", before.y < 0)
        go(Place.TWO)
        rest()
        hides("ONE taps 1 first")
        shows("TWO taps 0 first")
        go(Place.ONE)
        rest()
        assertEquals(before, compose.onNodeWithText("to TWO from ONE").fetchSemanticsNode().positionInRoot)
    }

    @Test
    fun stateThatIsNotKeptBeginsAgain() {
        start()
        go(Place.THREE)
        rest()
        tap("THREE taps 0 first")
        rest()
        shows("THREE taps 1 first")
        go(Place.ONE)
        rest()
        go(Place.THREE)
        rest()
        shows("THREE taps 0 first")
    }

    @Test
    fun theLeavingScreenTakesNoTaps() {
        start()
        tap("to TWO from ONE")
        midway()
        hides("to THREE from ONE")
        // Where it still is
        compose.onRoot().performTouchInput { down(center.copy(x = 10f, y = 60f)); up() }
        rest()
        assertEquals(Place.TWO, now())
        shows("TWO taps 0 first")
    }

    @Test
    fun theNewScreenTakesTapsAtOnce() {
        start()
        go(Place.TWO)
        midway()
        tap("to THREE from TWO")
        rest()
        shows("THREE taps 0 first")
        hides("TWO taps 0 first")
    }

    @Test
    fun theLeavingScreenShowsWhatItHasShown() {
        start()
        model("second")
        go(Place.TWO)
        midway()
        shows("TWO taps 0 second")
        go(Place.ONE)
        rest()
        shows("ONE taps 0 second")
    }

    @Test
    fun backDuringATransitionTurnsRound() {
        start()
        go(Place.TWO)
        midway()
        back { onBackPressed() }
        rest()
        assertEquals(Place.ONE, now())
        shows("ONE taps 0 first")
        hides("TWO taps 0 first")
        assertEquals(false, hasBack())
    }

    @Test
    fun theGestureFollowsTheFinger() {
        start()
        go(Place.TWO)
        rest()
        back {
            dispatchOnBackStarted(at(0f))
            dispatchOnBackProgressed(at(0.3f))
        }
        midway()
        val some = x("TWO taps 0 first")
        assertTrue("$some", some > 0)
        assertEquals(Place.TWO, now())
        back { dispatchOnBackProgressed(at(0.8f)) }
        midway()
        assertTrue(x("TWO taps 0 first") > 2 * some)
        // And back with it
        back { dispatchOnBackProgressed(at(0.3f)) }
        midway()
        assertEquals(some, x("TWO taps 0 first"), 1f)
        assertEquals(Place.TWO, now())
        back { onBackPressed() }
        rest()
        assertEquals(Place.ONE, now())
        shows("ONE taps 0 first")
        hides("TWO taps 0 first")
    }

    @Test
    fun aGestureDuringATransitionTurnsItRound() {
        start()
        go(Place.TWO)
        midway()
        back {
            dispatchOnBackStarted(at(0f))
            dispatchOnBackProgressed(at(0.3f))
        }
        midway()
        back { dispatchOnBackProgressed(at(0.8f)) }
        midway()
        assertEquals(Place.TWO, now())
        back { onBackPressed() }
        midway()
        assertEquals(Place.ONE, now())
        rest()
        shows("ONE taps 0 first")
        assertEquals(0f, x("ONE taps 0 first"), 0f)
        hides("TWO taps 0 first")
    }

    @Test
    fun aSecondGestureDoesNotUndoTheFirst() {
        start()
        go(Place.TWO)
        midway()
        back {
            dispatchOnBackStarted(at(0f))
            dispatchOnBackProgressed(at(0.8f))
        }
        midway()
        back { onBackPressed() }
        midway()
        assertEquals(Place.ONE, now())
        assertEquals(false, hasBack())
        back {
            dispatchOnBackStarted(at(0f))
            dispatchOnBackCancelled()
        }
        rest()
        assertEquals(Place.ONE, now())
        shows("ONE taps 0 first")
    }

    /** Wherever in the transition the gesture begins, and it goes on when that has ended */
    @Test
    fun nothingJumpsToTheFinger() {
        start()
        for (begin in listOf(3, 10, 20, 25, 30, 40, 60)) {
            go(Place.TWO)
            frames(begin)
            back { dispatchOnBackStarted(at(0f)) }
            frames(1)
            var last = x("TWO taps 0 first")
            repeat(40) {
                back { dispatchOnBackProgressed(at(it * 0.025f)) }
                frames(1)
                val now = x("TWO taps 0 first")
                assertTrue("from $last to $now after $begin and $it", abs(now - last) < 14)
                last = now
            }
            back { onBackPressed() }
            rest()
            assertEquals(Place.ONE, now())
        }
    }

    private enum class Colour { RED, BLUE }

    /** The colours go over into each other, whichever lies above */
    @Test
    fun nothingPopsOnRelease() {
        var target by mutableStateOf(Colour.BLUE)
        compose.setContent {
            SyncTheme(dynamic = false) {
                ScreenHost(target, { _, _ -> Move.BACK }, back = Colour.RED.takeIf { target == Colour.BLUE }, onBack = { target = Colour.RED }) {
                    Box(Modifier.fillMaxSize().background(if (it == Colour.RED) Color.Red else Color.Blue))
                }
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        back { dispatchOnBackStarted(at(0f)) }
        for (step in 1..10) {
            back { dispatchOnBackProgressed(at(step * 0.05f)) }
            frames(2)
        }
        fun blue() = compose.onRoot().captureToImage().let { it.toPixelMap()[it.width / 2, it.height / 2].blue }
        var last = blue()
        back { onBackPressed() }
        repeat(30) {
            frames(1)
            val now = blue()
            assertTrue("from $last to $now at $it", abs(now - last) < 0.15f)
            last = now
        }
        rest()
        assertEquals(0f, blue(), 0.02f)
    }

    private enum class Outer { A, B }

    @Test
    fun aHiddenHostDoesNotGoBack() {
        var outer by mutableStateOf(Outer.A)
        var inner by mutableStateOf(Place.TWO)
        compose.setContent {
            SyncTheme(dynamic = false) {
                ScreenHost(outer, { _, _ -> Move.UP }) { where ->
                    if (where == Outer.B) Text("B")
                    else ScreenHost(inner, { _, _ -> Move.BACK }, back = Place.ONE.takeIf { inner == Place.TWO }, onBack = { inner = Place.ONE }) { Text("$it") }
                }
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        back {
            dispatchOnBackStarted(at(0f))
            dispatchOnBackProgressed(at(0.5f))
        }
        midway()
        compose.runOnUiThread { outer = Outer.B }
        midway()
        back { onBackPressed() }
        rest()
        assertEquals(Place.TWO, inner)
        shows("B")
    }

    @Test
    fun theScreenThatStaysTakesTapsAtOnce() {
        start()
        go(Place.TWO)
        rest()
        back {
            dispatchOnBackStarted(at(0f))
            dispatchOnBackProgressed(at(0.6f))
        }
        midway()
        back { dispatchOnBackCancelled() }
        midway()
        tap("TWO taps 0 first")
        rest()
        shows("TWO taps 1 first")
    }

    @Test
    fun aGestureThatIsGivenUpChangesNothing() {
        start()
        go(Place.TWO)
        rest()
        tap("TWO taps 0 first")
        rest()
        back {
            dispatchOnBackStarted(at(0f))
            dispatchOnBackProgressed(at(0.6f))
        }
        midway()
        back { dispatchOnBackCancelled() }
        rest()
        assertEquals(Place.TWO, now())
        shows("TWO taps 1 first")
        hides("ONE taps 0 first")
        tap("TWO taps 1 first")
        rest()
        shows("TWO taps 2 first")
    }

    /** As when the connection is lost while the finger is down */
    @Test
    fun aScreenThatGoesDuringTheGestureEndsIt() {
        start()
        go(Place.TWO)
        rest()
        back {
            dispatchOnBackStarted(at(0f))
            dispatchOnBackProgressed(at(0.5f))
        }
        midway()
        go(Place.THREE)
        midway()
        back {
            dispatchOnBackProgressed(at(0.7f))
            onBackPressed()
        }
        rest()
        assertEquals(Place.THREE, now())
        shows("THREE taps 0 first")
        hides("TWO taps 0 first")
        hides("ONE taps 0 first")
    }

    @Test
    fun manySwitchesEndWhereTheyShould() {
        start()
        repeat(3) {
            go(Place.TWO)
            midway()
            go(Place.THREE)
            midway()
            go(Place.ONE)
            midway()
        }
        go(Place.TWO)
        rest()
        shows("TWO taps 0 first")
        hides("ONE taps 0 first")
        hides("THREE taps 0 first")
    }
}

/** With the animations of the system removed */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w412dp-h892dp")
class NoMotionTest : MotionCases(0f) {
    @Test
    fun aSwitchIsThereAtOnce() {
        start()
        go(Place.TWO)
        midway()
        shows("TWO taps 0 first")
        hides("ONE taps 0 first")
        go(Place.ONE)
        midway()
        shows("ONE taps 0 first")
        hides("TWO taps 0 first")
    }

    @Test
    fun theGestureOnlyDecides() {
        start()
        go(Place.TWO)
        midway()
        back {
            dispatchOnBackStarted(at(0f))
            dispatchOnBackProgressed(at(0.6f))
        }
        midway()
        shows("TWO taps 0 first")
        hides("ONE taps 0 first")
        back { dispatchOnBackCancelled() }
        midway()
        shows("TWO taps 0 first")
        back { onBackPressed() }
        midway()
        shows("ONE taps 0 first")
    }
}
