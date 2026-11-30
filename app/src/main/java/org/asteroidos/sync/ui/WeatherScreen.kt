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

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.lifecycle.compose.LifecycleResumeEffect
import org.asteroidos.sync.R
import org.asteroidos.sync.connectivity.WeatherService
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.mylocation.GpsMyLocationProvider
import org.osmdroid.views.overlay.mylocation.MyLocationNewOverlay

// Android 12 and later give the exact location only along with the approximate one
private val LOCATION =
    arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

private fun hasLocation(context: Context) =
    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

@Composable
fun WeatherScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences(WeatherService.PREFS_NAME, Context.MODE_PRIVATE) }
    val map = remember { weatherMap(context) }
    var own by remember { mutableStateOf<MyLocationNewOverlay?>(null) }
    var permitted by remember { mutableStateOf(hasLocation(context)) }
    var automatic by rememberSwitch(
        WeatherService.PREFS_NAME, WeatherService.PREFS_SYNC_WEATHER, WeatherService.PREFS_SYNC_WEATHER_DEFAULT
    )
    var key by remember {
        mutableStateOf(prefs.getString(WeatherService.PREFS_OWM_API_KEY, null) ?: WeatherService.PREFS_OWM_API_KEY_DEFAULT)
    }

    fun update() =
        context.sendBroadcast(Intent(WeatherService.WEATHER_SYNC_INTENT).setPackage(context.packageName))

    val askToShow = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        permitted = hasLocation(context)
    }
    val askToFollow = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        permitted = hasLocation(context)
        automatic = permitted
        update()
    }

    LaunchedEffect(Unit) {
        if (!permitted) askToShow.launch(LOCATION)
    }
    LifecycleResumeEffect(permitted) {
        map.onResume()
        if (permitted) {
            val overlay = own ?: MyLocationNewOverlay(GpsMyLocationProvider(context), map).also {
                own = it
                map.overlays.add(it)
            }
            overlay.enableMyLocation()
        }
        onPauseOrDispose {
            own?.disableMyLocation()
            map.onPause()
        }
    }
    DisposableEffect(map) { onDispose { map.onDetach() } }

    WeatherScreen(
        automatic = automatic,
        onAutomatic = { on ->
            if (on && !hasLocation(context))
                askToFollow.launch(LOCATION)
            else {
                automatic = on
                update()
            }
        },
        apiKey = key,
        onApiKey = {
            key = it.ifEmpty { WeatherService.PREFS_OWM_API_KEY_DEFAULT }
            prefs.edit { putString(WeatherService.PREFS_OWM_API_KEY, key) }
        },
        onUseArea = {
            val center = map.mapCenter
            prefs.edit {
                putFloat(WeatherService.PREFS_LATITUDE, center.latitude.toFloat())
                putFloat(WeatherService.PREFS_LONGITUDE, center.longitude.toFloat())
                putFloat(WeatherService.PREFS_ZOOM, map.zoomLevelDouble.toFloat())
            }
            update()
            onBack()
        },
        onBack = onBack
    ) { AndroidView({ map }, Modifier.fillMaxSize()) }
}

private fun weatherMap(context: Context): MapView {
    val prefs = context.getSharedPreferences(WeatherService.PREFS_NAME, Context.MODE_PRIVATE)
    var zoom = prefs.getFloat(WeatherService.PREFS_ZOOM, WeatherService.PREFS_ZOOM_DEFAULT)
    val chosen = prefs.contains(WeatherService.PREFS_LATITUDE) && prefs.contains(WeatherService.PREFS_LONGITUDE)
    // No location chosen yet: the phone's own rather than the default city
    val here = if (chosen) null else WeatherService.getLastKnownLocation(context)
    if (here != null) zoom = zoom.coerceAtLeast(10f)
    val start = if (here != null) GeoPoint(here.latitude, here.longitude) else GeoPoint(
        prefs.getFloat(WeatherService.PREFS_LATITUDE, WeatherService.PREFS_LATITUDE_DEFAULT).toDouble(),
        prefs.getFloat(WeatherService.PREFS_LONGITUDE, WeatherService.PREFS_LONGITUDE_DEFAULT).toDouble()
    )
    return MapView(context).apply {
        setTileSource(TileSourceFactory.MAPNIK)
        setMultiTouchControls(true)
        zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
        setZoomRounding(true)
        maxZoomLevel = 13.0
        minZoomLevel = 5.0
        controller.setZoom(zoom.toDouble())
        controller.setCenter(start)
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun WeatherScreen(
    automatic: Boolean,
    onAutomatic: (Boolean) -> Unit,
    apiKey: String,
    onApiKey: (String) -> Unit,
    onUseArea: () -> Unit,
    onBack: () -> Unit,
    map: @Composable () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val scheme = MaterialTheme.motionScheme
    var keyOpen by rememberSaveable { mutableStateOf(false) }
    Page {
        Box(Modifier.fillMaxSize()) {
            map()
            // The clock and the icons of the system, above a map that is light in both themes
            Box(
                Modifier
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(colors.surfaceContainer, Color.Transparent)))
                    .windowInsetsTopHeight(WindowInsets.statusBars)
            )
            // The middle of the map is what is saved
            AnimatedVisibility(
                !automatic, Modifier.align(Alignment.Center),
                fadeIn(scheme.defaultEffectsSpec()) + scaleIn(scheme.defaultSpatialSpec()),
                fadeOut(scheme.fastEffectsSpec()) + scaleOut(scheme.defaultSpatialSpec())
            ) { PositionMark() }
            Row(
                Modifier
                    .screenInsets()
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                Arrangement.spacedBy(8.dp), Alignment.CenterVertically
            ) {
                RoundButton(SyncIcons.Back, stringResource(R.string.back), onBack, Modifier.size(56.dp))
                Surface(Modifier.weight(1f), RoundedCornerShape(50), colors.surfaceBright) {
                    Box(
                        Modifier
                            .heightIn(min = 56.dp)
                            .padding(horizontal = 24.dp),
                        Alignment.CenterStart
                    ) {
                        FittingText(
                            stringResource(R.string.weather_settings), MaterialTheme.typography.titleLarge,
                            modifier = Modifier.semantics { heading() }
                        )
                    }
                }
                RoundButton(
                    SyncIcons.Key, stringResource(R.string.set_owm_api_key), { keyOpen = true },
                    Modifier.size(56.dp), RoundedCornerShape(18.dp),
                    colors.tertiaryContainer, colors.onTertiaryContainer
                )
            }
            Surface(
                Modifier
                    .align(Alignment.BottomCenter)
                    .screenInsets()
                    .padding(horizontal = 12.dp, vertical = 16.dp)
                    .fillMaxWidth(),
                RoundedCornerShape(40.dp), colors.surfaceContainer
            ) {
                Column(Modifier.padding(12.dp)) {
                    SwitchRow(0, 1, stringResource(R.string.synchronize_weather), automatic, onAutomatic)
                    AnimatedVisibility(
                        !automatic,
                        enter = fadeIn(scheme.defaultEffectsSpec()) + expandVertically(scheme.defaultSpatialSpec()),
                        exit = fadeOut(scheme.fastEffectsSpec()) + shrinkVertically(scheme.defaultSpatialSpec())
                    ) { BigButton(onUseArea, Modifier.padding(top = 8.dp)) { Text(stringResource(R.string.use_this_area)) } }
                }
            }
        }
    }
    if (keyOpen) KeyDialog(apiKey, { keyOpen = false }) {
        keyOpen = false
        onApiKey(it)
    }
}

@Composable
private fun PositionMark(modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val description = stringResource(R.string.position_indicator)
    Box(modifier.semantics { contentDescription = description }, Alignment.Center) {
        Box(
            Modifier
                .size(76.dp)
                .clip(cookieShape())
                .background(colors.primary)
        )
        Box(
            Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(colors.secondaryContainer)
        )
        Box(
            Modifier
                .size(12.dp)
                .clip(CircleShape)
                .background(colors.primary)
        )
    }
}

@Composable
private fun KeyDialog(key: String, onCancel: () -> Unit, onApply: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf(key) }
    val label = stringResource(R.string.OWM_API_KEY)
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(label, style = MaterialTheme.typography.headlineMedium) },
        text = {
            OutlinedTextField(
                text, { text = it },
                Modifier
                    .fillMaxWidth()
                    .semantics { contentDescription = label },
                singleLine = true, shape = RoundedCornerShape(18.dp)
            )
        },
        confirmButton = { Button({ onApply(text) }) { Text(stringResource(R.string.apply)) } },
        dismissButton = { FilledTonalButton(onCancel) { Text(stringResource(R.string.cancel)) } },
        shape = RoundedCornerShape(36.dp)
    )
}
