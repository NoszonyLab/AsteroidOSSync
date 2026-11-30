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

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import org.asteroidos.sync.asteroid.IAsteroidDevice.ConnectionState
import org.asteroidos.sync.services.SynchronizationService
import org.asteroidos.sync.ui.DeviceActions
import org.asteroidos.sync.ui.DeviceScreen
import org.asteroidos.sync.ui.Move
import org.asteroidos.sync.ui.NotificationsScreen
import org.asteroidos.sync.ui.ScanScreen
import org.asteroidos.sync.ui.ScreenHost
import org.asteroidos.sync.ui.SyncTheme
import org.asteroidos.sync.ui.TabBarSpace
import org.asteroidos.sync.ui.TabbedPage
import org.asteroidos.sync.ui.WatchTab
import org.asteroidos.sync.ui.WeatherScreen
import org.asteroidos.sync.ui.whileActive
import org.asteroidos.sync.watchmanager.android.WatchManager
import org.asteroidos.sync.watchmanager.ui.AppsTab
import org.asteroidos.sync.watchmanager.ui.CropPage
import org.asteroidos.sync.watchmanager.ui.FacesTab
import org.asteroidos.sync.watchmanager.ui.Pickers
import org.asteroidos.sync.watchmanager.ui.SettingsTab
import org.asteroidos.sync.watchmanager.ui.rememberPickers

class MainActivity : ComponentActivity() {
    /** In the order in which they lead on */
    private enum class Screen { SCAN, WATCH, NOTIFICATIONS, WEATHER, CROP }

    private val model by viewModels<MainViewModel>()
    private val serviceIntent by lazy { Intent(this, SynchronizationService::class.java) }
    private var askedForConnect = false
    private var scanOnStart = false

    private val locationLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { scan() }
    private val bluetoothLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            if (it.resultCode == RESULT_OK && !model.hasDevice) scan()
        }
    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
            if (results.isNotEmpty() && results.values.all { it }) {
                // The service could neither promote itself nor connect without the
                // permission; starting it again lets it retry both.
                startService(serviceIntent)
                if (model.hasDevice) enableBluetooth() else scan()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        model.connectPermissionMissing = ::askForConnect

        startService(serviceIntent)
        if (savedInstanceState == null) {
            if (model.hasDevice) enableBluetooth() else scan()
        }

        setContent { SyncTheme { Content() } }
    }

    @Composable
    private fun Content() {
        var chosen by rememberSaveable { mutableStateOf<Screen?>(null) }
        val manager = WatchManager.of(this)
        val picture by manager.picture.collectAsState()
        val pickers = rememberPickers()
        val screen = chosen ?: when {
            !model.hasDevice -> Screen.SCAN
            picture != null -> Screen.CROP
            else -> Screen.WATCH
        }
        val leave = { chosen = null }
        val leaveCrop = { manager.picture.value = null }
        ScreenHost(
            screen,
            { from, to -> if (Screen.CROP in listOf(from, to)) (if (to == Screen.CROP) Move.UP else Move.DOWN) else if (to > from) Move.FORWARD else Move.BACK },
            back = when (screen) {
                Screen.NOTIFICATIONS, Screen.WEATHER -> if (!model.hasDevice) Screen.SCAN else if (picture != null) Screen.CROP else Screen.WATCH
                Screen.CROP -> Screen.WATCH
                else -> null
            },
            onBack = if (screen == Screen.CROP) leaveCrop else leave,
            // Another watch begins at the beginning
            keep = { it == Screen.WATCH && model.hasDevice }
        ) {
            when (it) {
                Screen.SCAN -> {
                    val found = whileActive(model.found.toList())
                    ScanScreen(
                        found.map { watch -> watch.name }, whileActive(model.scanning), ::scan, model::stopScan,
                        { index -> model.select(found[index]) }
                    ) { index -> found[index].device.address }
                }
                Screen.WATCH -> Watch(pickers) { next -> chosen = next }
                Screen.NOTIFICATIONS -> NotificationsScreen(leave)
                Screen.WEATHER -> WeatherScreen(leave)
                Screen.CROP -> CropPage()
            }
        }
        if (model.locationMissing) LocationDialog()
    }

    @Composable
    private fun Watch(pickers: Pickers, onScreen: (Screen) -> Unit) {
        var chosen by rememberSaveable { mutableStateOf(WatchTab.WATCH) }
        val name = whileActive(model.name)
        val status = whileActive(model.status)
        val battery = whileActive(model.battery)
        val tabs = whileActive(if (status == ConnectionState.STATUS_CONNECTED) model.tabs else setOf(WatchTab.WATCH))
        val tab = if (chosen in tabs) chosen else WatchTab.WATCH
        TabbedPage(tabs, tab, { chosen = it }) { bottomSpace ->
            ScreenHost(
                tab, { from, to -> if (to > from) Move.FORWARD else Move.BACK },
                back = WatchTab.WATCH.takeIf { tab != WatchTab.WATCH }, onBack = { chosen = WatchTab.WATCH }
            ) {
                when (it) {
                    WatchTab.WATCH -> DeviceScreen(
                        name, status, battery,
                        DeviceActions(
                            connect = model::connect,
                            disconnect = model::disconnect,
                            unpair = {
                                model.unpair()
                                scan()
                            },
                            find = { findWatch() },
                            screenshot = { sendToServices(Intent("org.asteroidos.sync.SCREENSHOT_REQUEST_LISTENER")) },
                            notifications = { onScreen(Screen.NOTIFICATIONS) },
                            weather = { onScreen(Screen.WEATHER) }
                        ),
                        bottomSpace
                    )
                    // Only there with the bar; with less space for a moment a list would lose its place
                    WatchTab.FACES -> FacesTab(TabBarSpace)
                    WatchTab.APPS -> AppsTab(TabBarSpace, pickers.choosePackage)
                    WatchTab.SETTINGS -> SettingsTab(TabBarSpace, pickers.choosePicture)
                }
            }
        }
    }

    @Composable
    private fun LocationDialog() {
        AlertDialog(
            onDismissRequest = { model.locationMissing = false },
            title = { Text(stringResource(R.string.location_disabled_title)) },
            text = { Text(stringResource(R.string.location_disabled_message)) },
            confirmButton = {
                Button({
                    model.locationMissing = false
                    locationLauncher.launch(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                }) { Text(stringResource(android.R.string.ok)) }
            },
            dismissButton = {
                FilledTonalButton({ finishAffinity() }) { Text(stringResource(android.R.string.cancel)) }
            }
        )
    }

    private fun sendToServices(intent: Intent) = sendBroadcast(intent.setPackage(packageName))

    private fun findWatch() {
        val id = 0xa57e401d.toInt()
        sendToServices(
            Intent("org.asteroidos.sync.NOTIFICATION_LISTENER")
                .putExtra("event", "removed")
                .putExtra("id", id)
        )
        sendToServices(
            Intent("org.asteroidos.sync.NOTIFICATION_LISTENER")
                .putExtra("event", "posted")
                .putExtra("packageName", "org.asteroidos.sync.findmywatch")
                .putExtra("id", id)
                .putExtra("appName", getString(R.string.app_name))
                .putExtra("appIcon", "ios-watch-vibrating")
                .putExtra("summary", getString(R.string.watch_finder))
                .putExtra("body", getString(R.string.phone_is_searching))
        )
    }

    private fun askForConnect() {
        if (askedForConnect || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        askedForConnect = true
        permissionLauncher.launch(
            arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
        )
    }

    private fun bluetooth() = (getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager?)?.adapter

    private fun enableBluetooth() {
        val adapter = bluetooth() ?: return
        if (adapter.isEnabled) return
        if (!SynchronizationService.hasBluetoothConnectPermission(this)) {
            askForConnect()
            return
        }
        // Apps cannot switch Bluetooth on by themselves since Android 13
        bluetoothLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
    }

    private fun scan() {
        if (bluetooth() == null) return
        askedForConnect = false
        if (!SynchronizationService.hasBluetoothConnectPermission(this)) {
            askForConnect()
            return
        }
        val location = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        if (!location.isProviderEnabled(LocationManager.GPS_PROVIDER) &&
            !location.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
        ) {
            model.locationMissing = true
            return
        }
        enableBluetooth()
        model.scan()
    }

    override fun onStart() {
        super.onStart()
        if (scanOnStart && !model.hasDevice) model.scan()
        scanOnStart = false
    }

    override fun onStop() {
        super.onStop()
        if (model.scanning && !isChangingConfigurations) {
            scanOnStart = true
            model.stopScan()
        }
    }

    override fun onResume() {
        super.onResume()
        model.bind()
    }

    override fun onPause() {
        super.onPause()
        model.unbind()
    }

    override fun onDestroy() {
        super.onDestroy()
        model.connectPermissionMissing = {}
        if (!isChangingConfigurations && model.status != ConnectionState.STATUS_CONNECTED)
            stopService(serviceIntent)
    }

    companion object {
        const val PREFS_NAME = "MainPreferences"
        const val PREFS_DEFAULT_MAC_ADDR = "defaultMacAddress"
        const val PREFS_DEFAULT_LOC_NAME = "defaultLocalName"
    }
}
