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
import android.bluetooth.BluetoothManager
import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.Messenger
import org.asteroidos.sync.asteroid.IAsteroidDevice.ConnectionState
import org.asteroidos.sync.services.SynchronizationService
import org.asteroidos.sync.ui.WatchTab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MainViewModelTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val received = mutableListOf<Int>()
    private var replyTo: Messenger? = null
    private val service = Messenger(Handler(Looper.getMainLooper()) {
        received.add(it.what)
        replyTo = it.replyTo
        true
    })
    private val device = app.getSystemService(BluetoothManager::class.java).adapter
        .getRemoteDevice("00:11:22:33:44:55")

    private fun model(mac: String = ""): MainViewModel {
        app.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(MainActivity.PREFS_DEFAULT_MAC_ADDR, mac)
            .putString(MainActivity.PREFS_DEFAULT_LOC_NAME, if (mac.isEmpty()) "" else "fresh").commit()
        shadowOf(app).setComponentNameAndServiceForBindService(
            ComponentName(app, SynchronizationService::class.java), service.binder
        )
        return MainViewModel(app)
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun tell(what: Int, obj: Any? = null, arg: Int = 0) {
        replyTo!!.send(Message.obtain(null, what, arg, 0, obj))
        idle()
    }

    private fun bound(model: MainViewModel) {
        model.bind()
        idle()
    }

    @Test
    fun asksForTheStateWhenBound() {
        val model = model("00:11:22:33:44:55")
        assertTrue(model.hasDevice)
        assertEquals("fresh", model.name)
        bound(model)
        assertEquals(listOf(SynchronizationService.MSG_UPDATE), received)
    }

    @Test
    fun selectingSetsTheDeviceAndConnects() {
        val model = model()
        bound(model)
        received.clear()
        model.select(MainViewModel.FoundWatch(device, "fresh"))
        idle()
        assertEquals(listOf(SynchronizationService.MSG_SET_DEVICE, SynchronizationService.MSG_CONNECT), received)
        assertTrue(model.hasDevice)
        assertEquals("fresh", model.name)
    }

    @Test
    fun whatIsAskedBeforeBindingIsNotLost() {
        val model = model()
        model.select(MainViewModel.FoundWatch(device, "fresh"))
        idle()
        assertTrue(received.isEmpty())
        bound(model)
        assertEquals(
            listOf(
                SynchronizationService.MSG_SET_DEVICE, SynchronizationService.MSG_CONNECT,
                SynchronizationService.MSG_UPDATE
            ), received
        )
    }

    @Test
    fun batteryIsAskedForOnConnectionAndForgottenAfterIt() {
        val model = model("00:11:22:33:44:55")
        bound(model)
        received.clear()
        tell(SynchronizationService.MSG_SET_STATUS, ConnectionState.STATUS_CONNECTED)
        assertEquals(listOf(SynchronizationService.MSG_REQUEST_BATTERY_LIFE), received)
        tell(SynchronizationService.MSG_SET_BATTERY_PERCENTAGE, arg = 0)
        assertNull(model.battery)
        tell(SynchronizationService.MSG_SET_BATTERY_PERCENTAGE, arg = 78)
        assertEquals(78, model.battery)
        tell(SynchronizationService.MSG_SET_STATUS, ConnectionState.STATUS_CONNECTING)
        assertNull(model.battery)
    }

    @Test
    fun theNameComesFromTheService() {
        val model = model("00:11:22:33:44:55")
        bound(model)
        tell(SynchronizationService.MSG_SET_LOCAL_NAME, "other")
        assertEquals("other", model.name)
        tell(SynchronizationService.MSG_SET_LOCAL_NAME, null)
        assertEquals("", model.name)
    }

    @Test
    fun unpairingForgetsWhatIsStillSaid() {
        val model = model("00:11:22:33:44:55")
        bound(model)
        tell(SynchronizationService.MSG_SET_STATUS, ConnectionState.STATUS_CONNECTED)
        received.clear()
        model.unpair()
        idle()
        assertEquals(listOf(SynchronizationService.MSG_UNSET_DEVICE), received)
        assertFalse(model.hasDevice)
        tell(SynchronizationService.MSG_SET_STATUS, ConnectionState.STATUS_CONNECTED)
        assertEquals(ConnectionState.STATUS_DISCONNECTED, model.status)
    }

    @Test
    fun tabsComeAndGoButTheWatchStays() {
        val model = model()
        assertEquals(setOf(WatchTab.WATCH), model.tabs)
        model.show(WatchTab.FACES, true)
        assertEquals(setOf(WatchTab.WATCH, WatchTab.FACES), model.tabs)
        model.show(WatchTab.FACES, false)
        model.show(WatchTab.WATCH, false)
        assertEquals(setOf(WatchTab.WATCH), model.tabs)
    }
}
