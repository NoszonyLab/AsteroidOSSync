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

import android.annotation.SuppressLint
import android.app.Application
import android.bluetooth.BluetoothDevice
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.ParcelUuid
import android.os.RemoteException
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import no.nordicsemi.android.support.v18.scanner.BluetoothLeScannerCompat
import no.nordicsemi.android.support.v18.scanner.ScanCallback
import no.nordicsemi.android.support.v18.scanner.ScanFilter
import no.nordicsemi.android.support.v18.scanner.ScanResult
import no.nordicsemi.android.support.v18.scanner.ScanSettings
import org.asteroidos.sync.asteroid.IAsteroidDevice.ConnectionState
import org.asteroidos.sync.services.SynchronizationService
import org.asteroidos.sync.ui.WatchTab
import org.asteroidos.sync.utils.AsteroidUUIDS
import org.asteroidos.sync.watchmanager.android.WatchManager

/** What the screens show of the watch, and the way to the SynchronizationService */
class MainViewModel(app: Application) : AndroidViewModel(app) {
    class FoundWatch(val device: BluetoothDevice, val name: String?)

    private val prefs = app.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
    private val handler = Handler(Looper.getMainLooper(), ::handle)
    private val ownMessenger = Messenger(handler)
    private var service: Messenger? = null
    private val waiting = ArrayDeque<Message>()

    /** A watch has been chosen */
    var hasDevice by mutableStateOf(!prefs.getString(MainActivity.PREFS_DEFAULT_MAC_ADDR, "").isNullOrEmpty())
        private set
    var name by mutableStateOf(prefs.getString(MainActivity.PREFS_DEFAULT_LOC_NAME, "") ?: "")
        private set
    var status by mutableStateOf(ConnectionState.STATUS_DISCONNECTED)
        private set

    /** null until the watch has told */
    var battery by mutableStateOf<Int?>(null)
        private set

    /** What the watch has a service for */
    var tabs by mutableStateOf(setOf(WatchTab.WATCH))
        private set

    fun show(tab: WatchTab, available: Boolean) {
        tabs = if (available) tabs + tab else tabs - tab + WatchTab.WATCH
    }

    init {
        val manager = WatchManager.of(app)
        viewModelScope.launch {
            manager.hasSettings.combine(manager.settings.schema) { has, schema -> has to (schema?.field("face.current") != null) }
                .collect { (settings, faces) ->
                    show(WatchTab.SETTINGS, settings)
                    show(WatchTab.FACES, settings && faces)
                }
        }
        viewModelScope.launch { manager.hasFiles.collect { show(WatchTab.APPS, it) } }
    }

    val found = mutableStateListOf<FoundWatch>()
    var scanning by mutableStateOf(false)
        private set

    /** Scanning waits for the location service */
    var locationMissing by mutableStateOf(false)
    var connectPermissionMissing: () -> Unit = {}

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(component: ComponentName, binder: IBinder) {
            service = Messenger(binder)
            while (waiting.isNotEmpty()) deliver(waiting.removeFirst())
            request(SynchronizationService.MSG_UPDATE)
        }

        override fun onServiceDisconnected(component: ComponentName) {
            service = null
        }
    }

    fun bind() {
        val app = getApplication<Application>()
        app.bindService(Intent(app, SynchronizationService::class.java), connection, Context.BIND_AUTO_CREATE)
    }

    fun unbind() {
        getApplication<Application>().unbindService(connection)
        service = null
    }

    private fun request(what: Int, obj: Any? = null) {
        val message = Message.obtain(null, what, obj)
        message.replyTo = ownMessenger
        deliver(message)
    }

    private fun deliver(message: Message) {
        val target = service
        if (target == null) {
            waiting.add(message)
            return
        }
        try {
            target.send(message)
        } catch (_: RemoteException) {
        }
    }

    private fun handle(message: Message): Boolean {
        // about a watch that has been unpaired
        if (!hasDevice) return true
        when (message.what) {
            SynchronizationService.MSG_SET_LOCAL_NAME -> name = message.obj as? String ?: ""
            SynchronizationService.MSG_SET_STATUS -> {
                status = message.obj as ConnectionState
                if (status != ConnectionState.STATUS_CONNECTED)
                    battery = null
                // told again when bound again
                else if (service != null)
                    request(SynchronizationService.MSG_REQUEST_BATTERY_LIFE)
            }
            // the service says 0 until it has read the level
            SynchronizationService.MSG_SET_BATTERY_PERCENTAGE -> battery = message.arg1.takeIf { it > 0 }
            else -> return false
        }
        return true
    }

    fun connect() = request(SynchronizationService.MSG_CONNECT)

    fun disconnect() = request(SynchronizationService.MSG_DISCONNECT)

    fun select(watch: FoundWatch) {
        stopScan()
        hasDevice = true
        name = watch.name ?: ""
        status = ConnectionState.STATUS_DISCONNECTED
        request(SynchronizationService.MSG_SET_DEVICE, watch.device)
        connect()
    }

    fun unpair() {
        request(SynchronizationService.MSG_UNSET_DEVICE, "")
        hasDevice = false
        name = ""
        battery = null
        status = ConnectionState.STATUS_DISCONNECTED
        found.clear()
    }

    private val startScan = Runnable {
        try {
            scanner.stopScan(scanCallback)
            scanner.startScan(filters, settings, scanCallback)
        } catch (e: IllegalStateException) {
            // Bluetooth is off
            Log.w(TAG, e)
            scanning = false
        } catch (e: SecurityException) {
            Log.w(TAG, e)
            scanning = false
        }
    }
    private val scanner by lazy { BluetoothLeScannerCompat.getScanner() }
    private val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
    private val filters =
        listOf(ScanFilter.Builder().setServiceUuid(ParcelUuid(AsteroidUUIDS.SERVICE_UUID)).build())
    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            if (scanning && !hasDevice) add(result.device)
        }
    }

    private fun add(device: BluetoothDevice) {
        if (!SynchronizationService.hasBluetoothConnectPermission(getApplication())) connectPermissionMissing()
        val watch = FoundWatch(device, nameOf(device))
        val index = found.indexOfFirst { it.device == device }
        if (index < 0) found.add(watch)
        else if (found[index].name != watch.name) found[index] = watch
    }

    @SuppressLint("MissingPermission")
    private fun nameOf(device: BluetoothDevice) = try {
        device.name
    } catch (_: SecurityException) {
        null
    }

    /** Bluetooth may just have been switched on and needs a moment */
    fun scan() {
        scanning = true
        handler.removeCallbacks(startScan)
        handler.postDelayed(startScan, SCAN_DELAY_MS)
    }

    fun stopScan() {
        handler.removeCallbacks(startScan)
        scanning = false
        try {
            scanner.stopScan(scanCallback)
        } catch (e: IllegalStateException) {
            Log.w(TAG, e)
        } catch (e: SecurityException) {
            Log.w(TAG, e)
        }
    }

    override fun onCleared() {
        stopScan()
    }

    private companion object {
        const val TAG = "MainViewModel"
        const val SCAN_DELAY_MS = 5000L
    }
}
