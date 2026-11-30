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

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.Messenger
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import org.asteroidos.sync.watchmanager.ui.string
import org.asteroidos.sync.shared.*
import org.asteroidos.sync.asteroid.IAsteroidDevice.ConnectionState
import org.asteroidos.sync.connectivity.IConnectivityService
import org.asteroidos.sync.services.SynchronizationService
import org.asteroidos.sync.utils.AsteroidUUIDS
import org.asteroidos.sync.watchmanager.android.FakeDevice
import org.asteroidos.sync.watchmanager.android.WatchManager
import org.asteroidos.sync.watchmanager.protocol.Type
import org.asteroidos.sync.watchmanager.ui.sampleBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config

/** The lists of the real activity, with a connected watch */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "en-w412dp-h500dp")
class MainPlacesTest {
    @get:Rule
    val compose = createEmptyComposeRule()
    private val app: Application = RuntimeEnvironment.getApplication()
    private var replyTo: Messenger? = null
    private val service = Messenger(Handler(Looper.getMainLooper()) {
        replyTo = it.replyTo
        if (it.what == SynchronizationService.MSG_UPDATE) status(ConnectionState.STATUS_CONNECTED)
        true
    })
    private val device = FakeDevice(sampleBody).apply {
        ready = true
        services = setOf(AsteroidUUIDS.SETTINGS_REQUEST_CHAR, AsteroidUUIDS.FILES_REQUEST_CHAR, AsteroidUUIDS.FILES_DATA_CHAR)
    }
    private lateinit var connections: List<IConnectivityService>
    private lateinit var activity: ActivityController<MainActivity>

    private fun status(state: ConnectionState) = replyTo!!.send(Message.obtain(null, SynchronizationService.MSG_SET_STATUS, state))

    @Before
    fun start() {
        app.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(MainActivity.PREFS_DEFAULT_MAC_ADDR, "00:11:22:33:44:55").commit()
        shadowOf(app).setComponentNameAndServiceForBindService(ComponentName(app, SynchronizationService::class.java), service.binder)
        repeat(30) { i ->
            val name = "app.a%02d".format(i)
            shadowOf(app.packageManager).installPackage(PackageInfo().apply {
                packageName = name
                applicationInfo = ApplicationInfo().apply {
                    packageName = name
                    nonLocalizedLabel = "Notifier %02d".format(i)
                }
            })
            NotificationPreferences.putPackageToSeen(app, name)
        }
        connections = WatchManager.of(app).services(device)
        connections.forEach { it.sync() }
        activity = Robolectric.buildActivity(MainActivity::class.java).setup()
        settle()
    }

    /** The messages of the service too */
    private fun settle() {
        shadowOf(Looper.getMainLooper()).idle()
        compose.waitForIdle()
    }

    @After
    fun stop() {
        activity.pause().stop().destroy()
        // The manager lives as long as the process
        device.services = emptySet()
        connections.forEach { it.sync() }
        connections.forEach { it.unsync() }
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun place(text: String): Rect = compose.onNodeWithText(text).fetchSemanticsNode().boundsInRoot

    private fun list(): SemanticsNodeInteraction = compose.onNode(hasScrollToNodeAction())

    private fun nudge() {
        compose.onRoot().performTouchInput { swipeUp(centerY, centerY - 41f) }
        compose.waitForIdle()
    }

    private fun tab(id: Int) = compose.onNodeWithContentDescription(app.getString(id)).performClick()

    private fun arrow() = compose.onNodeWithContentDescription(app.getString(R.string.back)).performClick()

    private fun key() {
        compose.waitForIdle()
        compose.runOnUiThread { activity.get().onBackPressedDispatcher.onBackPressed() }
    }

    private fun staysWhere(text: String, leave: () -> Unit) {
        val before = place(text)
        assertTrue("$before", before.height > 0)
        leave()
        settle()
        assertEquals(before, place(text))
    }

    @Test
    fun theMainScreen() {
        compose.onNodeWithText(app.getString(R.string.weather_settings)).performScrollTo()
        nudge()
        val entry = app.getString(R.string.notifications_settings)
        staysWhere(entry) {
            compose.onNodeWithText(entry).performClick()
            arrow()
        }
        staysWhere(entry) {
            compose.onNodeWithText(entry).performClick()
            key()
        }
        staysWhere(entry) {
            compose.onNodeWithText(entry).performClick()
            activity.recreate()
            settle()
            arrow()
        }
        staysWhere(entry) {
            tab(R.string.apps)
            tab(R.string.watch)
        }
    }

    @Test
    fun settings() {
        tab(R.string.action_settings)
        list().performScrollToNode(hasText("Gestures"))
        nudge()
        staysWhere("Time zone") {
            compose.onNodeWithText("Time zone").performClick()
            arrow()
        }
        staysWhere("Time zone") {
            compose.onNodeWithText("Time zone").performClick()
            key()
        }
        staysWhere("Time zone") { activity.recreate() }
        staysWhere("Time zone") {
            tab(R.string.watch)
            tab(R.string.action_settings)
        }
    }

    @Test
    fun faces() {
        tab(R.string.watch_faces)
        list().performScrollToNode(hasText("faces 31"))
        nudge()
        staysWhere("faces 31") {
            tab(R.string.apps)
            tab(R.string.watch_faces)
        }
        staysWhere("faces 31") { activity.recreate() }
        staysWhere("faces 31") { compose.onNodeWithText("faces 31").performClick() }
        // The value of the field, which the settings do not show, reaches the tab
        compose.onNode(hasText("faces 31") and isSelected()).assertExists()
        assertTrue(device.written.any { it.first == Type.SET })
    }

    @Test
    fun apps() {
        tab(R.string.apps)
        list().performScrollToNode(hasText("App 25"))
        nudge()
        staysWhere("App 25") {
            tab(R.string.watch)
            tab(R.string.apps)
        }
        staysWhere("App 25") { activity.recreate() }
        staysWhere("App 25") {
            compose.onNodeWithText("App 25").performClick()
            compose.onNodeWithText(app.getString(R.string.cancel)).performClick()
        }
    }

    @Test
    fun notifications() {
        // Above the bar of the tabs
        compose.onNodeWithText(app.getString(R.string.synchronize_time)).performScrollTo()
        compose.onNodeWithText(app.getString(R.string.notifications_settings)).performClick()
        compose.waitUntil(5000) { compose.onAllNodes(hasText("Notifier 00")).fetchSemanticsNodes().isNotEmpty() }
        list().performScrollToNode(hasText("Notifier 20"))
        nudge()
        val before = place("Notifier 20")
        activity.recreate()
        compose.waitUntil(5000) { compose.onAllNodes(hasText("Notifier 20")).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(before, place("Notifier 20"))
    }

    @Test
    fun aLostConnection() {
        tab(R.string.action_settings)
        list().performScrollToNode(hasText("Gestures"))
        nudge()
        staysWhere("Time zone") {
            connections.forEach { it.unsync() }
            status(ConnectionState.STATUS_DISCONNECTED)
            settle()
            status(ConnectionState.STATUS_CONNECTED)
            connections.forEach { it.sync() }
        }
    }

    private fun frames(count: Int) = repeat(count) {
        shadowOf(Looper.getMainLooper()).idle()
        compose.mainClock.advanceTimeByFrame()
    }

    @Test
    fun aConnectionLostDuringATransition() {
        compose.mainClock.autoAdvance = false
        tab(R.string.action_settings)
        frames(5)
        status(ConnectionState.STATUS_DISCONNECTED)
        frames(5)
        status(ConnectionState.STATUS_CONNECTED)
        frames(5)
        status(ConnectionState.STATUS_DISCONNECTED)
        frames(200)
        compose.onNodeWithText(app.getString(R.string.disconnected)).assertExists()
        compose.onAllNodes(hasText("Time zone")).assertCountEquals(0)
        status(ConnectionState.STATUS_CONNECTED)
        frames(200)
        // Where one was
        compose.onNodeWithText("Display").assertExists()
    }

    @Test
    fun aChosenPictureOutlivesTheConnection() {
        WatchManager.of(app).picture.value = Bitmap.createBitmap(20, 20, Bitmap.Config.ARGB_8888)
        settle()
        val title = string(Res.string.wm_crop_title)
        compose.onNodeWithText(title).assertExists()
        status(ConnectionState.STATUS_DISCONNECTED)
        settle()
        compose.onNodeWithText(title).assertExists()
        status(ConnectionState.STATUS_CONNECTED)
        settle()
        compose.onNodeWithText(title).assertExists()
        key()
        settle()
        compose.onAllNodes(hasText(title)).assertCountEquals(0)
        compose.onNodeWithText(app.getString(R.string.disconnect)).assertExists()
    }

    @Test
    fun twoTapsAreOneStep() {
        compose.onNodeWithText(app.getString(R.string.synchronize_time)).performScrollTo()
        compose.mainClock.autoAdvance = false
        val where = compose.onNodeWithText(app.getString(R.string.notifications_settings)).fetchSemanticsNode().boundsInRoot.center
        repeat(3) {
            compose.onRoot().performTouchInput {
                down(where)
                up()
            }
            frames(3)
        }
        frames(200)
        compose.onNodeWithContentDescription(app.getString(R.string.back)).assertExists()
        key()
        frames(200)
        compose.onNodeWithText(app.getString(R.string.notifications_settings)).assertExists()
    }
}
