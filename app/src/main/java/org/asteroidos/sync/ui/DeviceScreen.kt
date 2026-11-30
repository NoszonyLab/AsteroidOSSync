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

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.asteroidos.sync.R
import org.asteroidos.sync.asteroid.IAsteroidDevice.ConnectionState
import org.asteroidos.sync.backup.SettingsBackup
import org.asteroidos.sync.connectivity.InternetService
import org.asteroidos.sync.connectivity.SilentModeService
import org.asteroidos.sync.connectivity.TimeService
import org.asteroidos.sync.internet.RfcommPath
import org.asteroidos.sync.services.PhoneStateReceiver

class DeviceActions(
    val connect: () -> Unit = {},
    val disconnect: () -> Unit = {},
    val unpair: () -> Unit = {},
    val find: () -> Unit = {},
    val screenshot: () -> Unit = {},
    val notifications: () -> Unit = {},
    val weather: () -> Unit = {}
)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun DeviceScreen(
    name: String,
    status: ConnectionState,
    battery: Int?,
    actions: DeviceActions,
    bottomSpace: Dp = 16.dp
) {
    val scheme = MaterialTheme.motionScheme
    Page {
        SharedTransitionLayout {
            // Around the whole body: one of them scrolls, the others fill the height
            AnimatedContent(
                status,
                transitionSpec = { fadeIn(scheme.defaultEffectsSpec()) togetherWith fadeOut(scheme.fastEffectsSpec()) using null }
            ) { shown ->
                val motion = remember(this@SharedTransitionLayout, this, scheme) { StateMotion(this@SharedTransitionLayout, this, scheme) }
                val connected = shown == ConnectionState.STATUS_CONNECTED
                Column(
                    Modifier
                        .fillMaxSize()
                        .screenInsets()
                        .padding(horizontal = 16.dp)
                        .then(if (connected) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                        .padding(top = 8.dp, bottom = bottomSpace),
                    Arrangement.spacedBy(12.dp)
                ) {
                    CompositionLocalProvider(LocalStateMotion provides motion) {
                        Header(name, actions.unpair)
                        when (shown) {
                            ConnectionState.STATUS_CONNECTED -> Connected(battery, actions)
                            ConnectionState.STATUS_CONNECTING -> Connecting()
                            ConnectionState.STATUS_DISCONNECTED -> Disconnected(actions.connect)
                        }
                    }
                }
            }
        }
    }
}

/** Parts that the connection states have in common go over from one to the other */
private class StateMotion(
    private val shared: SharedTransitionScope,
    private val visibility: AnimatedVisibilityScope,
    private val scheme: MotionScheme
) {
    @Composable
    fun part(modifier: Modifier, key: String): Modifier = with(shared) {
        modifier.sharedBounds(
            rememberSharedContentState(key), visibility,
            enter = fadeIn(scheme.defaultEffectsSpec()), exit = fadeOut(scheme.fastEffectsSpec()),
            boundsTransform = { _, _ -> scheme.defaultSpatialSpec() }
        )
    }
}

private val LocalStateMotion = compositionLocalOf<StateMotion?> { null }

@Composable
private fun Modifier.part(key: String) = LocalStateMotion.current?.part(this, key) ?: this

@Composable
private fun Header(name: String, onUnpair: () -> Unit) {
    Row(
        Modifier
            .part("header")
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .padding(start = 8.dp),
        Arrangement.spacedBy(8.dp),
        Alignment.CenterVertically
    ) {
        Text(
            name.ifEmpty { stringResource(R.string.unknown_device) },
            Modifier
                .weight(1f)
                .semantics { heading() },
            style = MaterialTheme.typography.headlineLarge,
            maxLines = 1, overflow = TextOverflow.Ellipsis
        )
        RoundButton(
            SyncIcons.Unpair, stringResource(R.string.unpair), onUnpair,
            Modifier.size(48.dp), RoundedCornerShape(16.dp)
        )
    }
}

@Composable
private fun ColumnScope.Connecting() {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier
            .weight(1f)
            .fillMaxWidth(),
        Arrangement.spacedBy(40.dp, Alignment.CenterVertically),
        Alignment.CenterHorizontally
    ) {
        Box(
            Modifier
                .part("picture")
                .size(280.dp)
                .clip(CircleShape)
                .background(colors.secondaryContainer),
            Alignment.Center
        ) {
            @OptIn(ExperimentalMaterial3ExpressiveApi::class)
            LoadingIndicator(Modifier.size(200.dp), colors.primary)
        }
        FittingText(
            stringResource(R.string.connecting), MaterialTheme.typography.displayMedium,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
        )
    }
}

@Composable
private fun ColumnScope.Disconnected(onConnect: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier
            .weight(1f)
            .fillMaxWidth(),
        Arrangement.spacedBy(32.dp, Alignment.CenterVertically),
        Alignment.CenterHorizontally
    ) {
        WatchPicture(
            body = colors.surfaceContainerHighest, ring = colors.surfaceContainer,
            dial = colors.onSurfaceVariant, hands = colors.surfaceContainerHighest,
            modifier = Modifier.part("picture").size(240.dp), crossed = true
        )
        FittingText(
            stringResource(R.string.disconnected), MaterialTheme.typography.displayMedium,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
        )
    }
    BigButton(onConnect, height = 96.dp, style = MaterialTheme.typography.headlineSmall) {
        Icon(SyncIcons.Bluetooth, null, Modifier.size(32.dp))
        Text(stringResource(R.string.connect), Modifier.padding(start = 16.dp))
    }
}

@Composable
private fun Connected(battery: Int?, actions: DeviceActions) {
    BatteryCard(battery, actions.disconnect)
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        BigButton(actions.find, Modifier.weight(1f), 64.dp, style = MaterialTheme.typography.titleMedium) {
            Icon(SyncIcons.Vibrate, null)
            Text(stringResource(R.string.find_my_watch), Modifier.padding(start = 10.dp))
        }
        RoundButton(
            SyncIcons.Screenshot, stringResource(R.string.grab_a_screenshot), actions.screenshot,
            Modifier.size(88.dp, 64.dp), RoundedCornerShape(20.dp),
            MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer
        )
    }
    Segments {
        LinkRow(0, 2, stringResource(R.string.notifications_settings), actions.notifications) {
            Badge(
                SyncIcons.Bell, CircleShape,
                MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer
            )
        }
        LinkRow(1, 2, stringResource(R.string.weather_settings), actions.weather) {
            Badge(
                SyncIcons.Cloud, RoundedCornerShape(14.dp),
                MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer
            )
        }
    }
    Switches()
}

@Composable
private fun Badge(icon: ImageVector, shape: Shape, container: Color, content: Color) {
    Box(
        Modifier
            .size(40.dp)
            .clip(shape)
            .background(container),
        Alignment.Center
    ) { Icon(icon, null, Modifier.size(22.dp), content) }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun BatteryCard(battery: Int?, onDisconnect: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val strong = if (colors.isDark) colors.primary else colors.onHero
    val level by animateFloatAsState((battery ?: 0) / 100f, MaterialTheme.motionScheme.slowSpatialSpec())
    Surface(
        Modifier.fillMaxWidth(), RoundedCornerShape(44.dp), colors.hero, colors.onHero
    ) {
        Column(Modifier.padding(24.dp), Arrangement.spacedBy(16.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.connected), style = MaterialTheme.typography.bodyLarge)
                    FittingText(if (battery == null) "–" else "$battery%", MaterialTheme.typography.displayLarge, color = strong)
                    Text(stringResource(R.string.watch_battery), style = MaterialTheme.typography.bodyMedium)
                }
                WatchPicture(
                    body = strong, ring = colors.hero, dial = strong,
                    hands = if (colors.isDark) colors.onPrimary else colors.hero,
                    modifier = Modifier.part("picture").size(116.dp)
                )
            }
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                LinearWavyProgressIndicator(
                    { level.coerceIn(0f, 1f) },
                    Modifier.weight(1f),
                    color = strong,
                    trackColor = strong.copy(alpha = 0.25f),
                    // a level, not something that is going on
                    waveSpeed = 0.dp
                )
                Button(
                    onDisconnect,
                    shapes = ButtonDefaults.shapes(RoundedCornerShape(50), RoundedCornerShape(16.dp)),
                    modifier = Modifier.heightIn(min = 48.dp),
                    colors = ButtonDefaults.buttonColors(
                        strong, if (colors.isDark) colors.onPrimary else colors.hero
                    )
                ) {
                    Text(
                        stringResource(R.string.disconnect),
                        style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}

@Composable
private fun Switches() {
    var time by rememberSwitch(TimeService.PREFS_NAME, TimeService.PREFS_SYNC_TIME, TimeService.PREFS_SYNC_TIME_DEFAULT)
    var silence by rememberSwitch(SilentModeService.PREFS_NAME, SilentModeService.PREF_RINGER, false)
    var calls by rememberSwitch(PhoneStateReceiver.PREFS_NAME, PhoneStateReceiver.PREF_SEND_CALL_STATE, true)
    var internet by rememberSwitch(
        InternetService.PREFS_NAME, InternetService.PREF_ENABLED, InternetService.PREF_ENABLED_DEFAULT
    )
    var fast by rememberSwitch(InternetService.PREFS_NAME, RfcommPath.PREF_FAST, RfcommPath.PREF_FAST_DEFAULT)
    var backup by rememberSwitch(SettingsBackup.PREFS_NAME, SettingsBackup.PREF_ENABLED, SettingsBackup.PREF_ENABLED_DEFAULT)
    val count = if (InternetService.isSupported()) 6 else 4
    Segments {
        SwitchRow(0, count, stringResource(R.string.synchronize_time), time, { time = it }, SyncIcons.Clock)
        SwitchRow(1, count, stringResource(R.string.switch_phone_notifications), silence, { silence = it }, SyncIcons.Silence)
        SwitchRow(2, count, stringResource(R.string.show_calls_on_watch), calls, { calls = it }, SyncIcons.Call)
        if (InternetService.isSupported()) {
            SwitchRow(3, count, stringResource(R.string.share_internet), internet, { internet = it }, SyncIcons.Globe)
            SwitchRow(
                4, count, stringResource(R.string.share_internet_fast), fast, { fast = it }, SyncIcons.Fast,
                stringResource(R.string.share_internet_fast_summary)
            )
        }
        SwitchRow(
            count - 1, count, stringResource(R.string.backup), backup, { backup = it }, SyncIcons.Backup,
            stringResource(if (backup) R.string.backup_on else R.string.backup_off)
        )
    }
}
