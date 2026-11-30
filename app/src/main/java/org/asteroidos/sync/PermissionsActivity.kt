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
import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import kotlinx.coroutines.launch
import org.asteroidos.sync.services.NLService
import org.asteroidos.sync.ui.Move
import org.asteroidos.sync.ui.PermissionRow
import org.asteroidos.sync.ui.PermissionsScreen
import org.asteroidos.sync.ui.ScreenHost
import org.asteroidos.sync.ui.SyncTheme
import org.asteroidos.sync.ui.UnsupportedScreen
import org.asteroidos.sync.ui.WelcomeScreen

/** The launcher's way in: asks for what is missing, if anything, and goes on to MainActivity */
class PermissionsActivity : ComponentActivity() {
    /** [needed] decides whether the row is done, [extra] is asked for along with it */
    private class Request(val title: Int, val text: Int, val needed: List<String>, val extra: List<String> = emptyList())

    private val requests = buildList {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q)
            add(Request(R.string.intro_slide2_title, R.string.intro_slide2_subtitle,
                listOf(Manifest.permission.WRITE_EXTERNAL_STORAGE)))
        add(Request(R.string.intro_slide3_title, R.string.intro_slide3_subtitle, buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Manifest.permission.BLUETOOTH_CONNECT)
                add(Manifest.permission.BLUETOOTH_SCAN)
            }
        }, buildList {
            // Android 12 and later give the exact location only along with the approximate one
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
                add(Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
                add(Manifest.permission.NEARBY_WIFI_DEVICES)
        }))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
            add(Request(R.string.intro_slide6_title, R.string.intro_slide6_subtitle,
                listOf(Manifest.permission.POST_NOTIFICATIONS)))
    }
    private val phone = Request(
        R.string.intro_phonestateslide_title, R.string.intro_phonestateslide_subtitle,
        listOf(Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CALL_LOG, Manifest.permission.READ_CONTACTS)
    )

    private var rows by mutableStateOf(emptyList<PermissionRow>())
    private var asked: List<String> = emptyList()
    private val refusedSilently = mutableSetOf<List<String>>()
    private var couldExplain = false

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            val refused = asked.filterNot(::isGranted)
            // Either dismissed, or the system no longer asks and only its settings are left
            if (refused.isNotEmpty() && !couldExplain && !canExplain(refused) && !refusedSilently.add(asked))
                openAppSettings()
            refresh()
        }
    private val settingsLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val lowRam = (getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).isLowRamDevice
        val noBle = !packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)
        if (!noBle && !lowRam) {
            refresh()
            if (rows.all { it.granted }) {
                startMainActivity()
                return
            }
        }
        setContent {
            SyncTheme {
                when {
                    noBle -> UnsupportedScreen(
                        stringResource(R.string.intro_slideerror_title), stringResource(R.string.intro_slideerror_subtitle)
                    )
                    lowRam -> UnsupportedScreen(
                        stringResource(R.string.intro_slideandroidgo_title),
                        stringResource(R.string.intro_slideandroidgo_subtitle)
                    )
                    else -> Intro()
                }
            }
        }
    }

    private enum class Step { WELCOME, PERMISSIONS }

    @Composable
    private fun Intro() {
        var step by rememberSaveable { mutableStateOf(Step.WELCOME) }
        ScreenHost(
            step, { _, to -> if (to == Step.PERMISSIONS) Move.FORWARD else Move.BACK },
            back = Step.WELCOME.takeIf { step == Step.PERMISSIONS }, onBack = { step = Step.WELCOME }
        ) { if (it == Step.WELCOME) WelcomeScreen { step = Step.PERMISSIONS } else Permissions() }
    }

    @Composable
    private fun Permissions() {
        val snackbars = remember { SnackbarHostState() }
        val scope = rememberCoroutineScope()
        val hasDevice = remember {
            !getSharedPreferences(MainActivity.PREFS_NAME, MODE_PRIVATE)
                .getString(MainActivity.PREFS_DEFAULT_MAC_ADDR, "").isNullOrEmpty()
        }
        PermissionsScreen(
            rows, stringResource(if (hasDevice) R.string.go_on else R.string.find_a_watch), snackbars
        ) {
            if (rows.all { it.granted }) startMainActivity()
            else scope.launch {
                snackbars.currentSnackbarData?.dismiss()
                snackbars.showSnackbar(getString(R.string.please_grant_permissions))
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (rows.isNotEmpty()) refresh()
    }

    private fun refresh() {
        rows = buildList {
            requests.mapTo(this, ::row)
            add(PermissionRow(
                getString(R.string.intro_slide4_title), getString(R.string.intro_slide4_subtitle),
                isListener()
            ) { open(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")) })
            add(PermissionRow(
                getString(R.string.intro_slide5_title), getString(R.string.intro_slide5_subtitle),
                isUnrestricted(), ::askToStayAwake
            ))
            add(row(phone))
        }
    }

    private fun row(request: Request) = PermissionRow(
        getString(request.title), getString(request.text), request.needed.all(::isGranted)
    ) {
        asked = request.needed
        couldExplain = canExplain(asked)
        permissionLauncher.launch((request.needed + request.extra).toTypedArray())
    }

    private fun isGranted(permission: String) =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun canExplain(permissions: List<String>) =
        permissions.any { ActivityCompat.shouldShowRequestPermissionRationale(this, it) }

    private fun isListener(): Boolean {
        val listeners = Settings.Secure.getString(contentResolver, "enabled_notification_listeners")
        return listeners != null && listeners.contains(ComponentName(this, NLService::class.java).flattenToString())
    }

    private fun isUnrestricted(): Boolean {
        val power = getSystemService(Context.POWER_SERVICE) as PowerManager?
        return power == null || power.isIgnoringBatteryOptimizations(packageName)
    }

    // Ignore violation of play store content since
    // we rely on it to get notifications while the phone is in sleep mode.
    @SuppressLint("BatteryLife")
    private fun askToStayAwake() = open(
        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, "package:$packageName".toUri())
    )

    private fun openAppSettings() =
        open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:$packageName".toUri()))

    private fun open(intent: Intent) {
        try {
            settingsLauncher.launch(intent)
        } catch (_: ActivityNotFoundException) {
        }
    }

    private fun startMainActivity() {
        startActivity(
            Intent(this, MainActivity::class.java)
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_TASK_ON_HOME)
        )
        finish()
    }
}
