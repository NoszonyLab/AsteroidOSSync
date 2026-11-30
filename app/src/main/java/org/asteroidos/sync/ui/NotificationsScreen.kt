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

import android.content.Context
import android.content.pm.PackageManager
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.asteroidos.sync.NotificationPreferences
import org.asteroidos.sync.NotificationPreferences.NotificationOption
import org.asteroidos.sync.R

class AppEntry(val packageName: String, val label: String, val icon: ImageBitmap?, val option: NotificationOption)

private const val ICON_PX = 132

/** The installed apps that have notified, by name */
fun loadNotifyingApps(context: Context): List<AppEntry> {
    val pm = context.packageManager
    return NotificationPreferences.seenPackageNames(context).mapNotNull { name ->
        val info = try {
            pm.getApplicationInfo(name, 0)
        } catch (_: PackageManager.NameNotFoundException) {
            return@mapNotNull null
        }
        AppEntry(
            name, info.loadLabel(pm).toString(),
            runCatching { info.loadIcon(pm).toBitmap(ICON_PX, ICON_PX).asImageBitmap() }.getOrNull(),
            NotificationPreferences.getNotificationPreferenceForApp(context, name)
        )
    }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label })
}

@get:StringRes
private val NotificationOption.title
    get() = when (this) {
        NotificationOption.DEFAULT -> R.string.notification_type_default
        NotificationOption.NO_NOTIFICATIONS -> R.string.notification_type_no_notif
        NotificationOption.SILENT_NOTIFICATION -> R.string.notification_type_silent
        NotificationOption.NORMAL_VIBRATION -> R.string.notification_type_vibra
        NotificationOption.STRONG_VIBRATION -> R.string.notification_type_strong_vibra
        NotificationOption.RINGTONE_VIBRATION -> R.string.notification_type_ringtone
    }

@Composable
fun NotificationsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val apps by produceState<List<AppEntry>?>(null) {
        value = withContext(Dispatchers.IO) { loadNotifyingApps(context.applicationContext) }
    }
    NotificationsScreen(apps, onBack) { app, option ->
        NotificationPreferences.saveNotificationPreferenceForApp(context, app.packageName, option.asInt())
    }
}

/** [apps] is null while they are being looked up */
@Composable
fun NotificationsScreen(
    apps: List<AppEntry>?,
    onBack: () -> Unit,
    onPick: (AppEntry, NotificationOption) -> Unit
) {
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    Page {
        LazyColumn(
            Modifier
                .fillMaxSize()
                .screenInsets(),
            rememberPlace(apps != null),
            contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 16.dp),
            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)
        ) {
            item {
                Column(Modifier.padding(bottom = 22.dp), Arrangement.spacedBy(16.dp)) {
                    RoundButton(SyncIcons.Back, stringResource(R.string.back), onBack, Modifier.size(48.dp))
                    Text(
                        stringResource(R.string.intro_slide4_title),
                        Modifier
                            .padding(start = 8.dp)
                            .semantics { heading() },
                        style = MaterialTheme.typography.displaySmall
                    )
                }
            }
            if (apps != null && apps.isEmpty()) item {
                Text(
                    stringResource(R.string.explain_app_prefs),
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 96.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center
                )
            }
            if (apps != null) itemsIndexed(apps, { _, app -> app.packageName }) { index, app ->
                AppCard(
                    entryMotion(), app, index, apps.size, open == app.packageName,
                    { open = if (open == app.packageName) null else app.packageName }
                ) { onPick(app, it) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AppCard(
    modifier: Modifier, app: AppEntry, index: Int, count: Int, expanded: Boolean, onToggle: () -> Unit, onPick: (NotificationOption) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    var picked by remember(app) { mutableStateOf(app.option) }
    val scheme = MaterialTheme.motionScheme
    val top by animateDpAsState(if (expanded) 28.dp else if (index == 0) 24.dp else 6.dp, scheme.fastSpatialSpec())
    val bottom by animateDpAsState(if (expanded) 28.dp else if (index == count - 1) 24.dp else 6.dp, scheme.fastSpatialSpec())
    val color by animateColorAsState(
        if (expanded) colors.secondaryContainer.copy(alpha = 0.6f) else colors.surfaceBright, scheme.defaultEffectsSpec()
    )
    Surface(
        modifier.fillMaxWidth(), RoundedCornerShape(top.coerceAtLeast(0.dp), top.coerceAtLeast(0.dp), bottom.coerceAtLeast(0.dp), bottom.coerceAtLeast(0.dp)),
        color, colors.onSurface
    ) {
        Column {
            val option = stringResource(picked.title)
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button, onClick = onToggle)
                    .semantics {
                        stateDescription = option
                        if (expanded) collapse { onToggle(); true } else expand { onToggle(); true }
                    }
                    .heightIn(min = 72.dp)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                Arrangement.spacedBy(16.dp), Alignment.CenterVertically
            ) {
                if (app.icon != null)
                    Image(app.icon, null, Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(14.dp)))
                else
                    Box(Modifier.size(44.dp))
                Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
                    Text(app.label, style = MaterialTheme.typography.bodyLarge)
                    Text(option, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                }
            }
            AnimatedVisibility(expanded) {
                Column(
                    Modifier
                        .padding(start = 12.dp, end = 12.dp, bottom = 12.dp)
                        .selectableGroup(),
                    Arrangement.spacedBy(4.dp)
                ) {
                    val columns = optionColumns()
                    val lastRow = (NotificationOption.entries.size - 1) / columns
                    NotificationOption.entries.chunked(columns).forEachIndexed { row, options ->
                        Row(Modifier.height(IntrinsicSize.Min), Arrangement.spacedBy(4.dp)) {
                            options.forEachIndexed { column, it ->
                                val selected = it == picked
                                fun corner(r: Int, c: Int) =
                                    if (selected) 28.dp else if (row == r && column == c) 20.dp else 8.dp
                                OptionButton(
                                    stringResource(it.title), selected,
                                    RoundedCornerShape(
                                        corner(0, 0), corner(0, columns - 1),
                                        corner(lastRow, columns - 1), corner(lastRow, 0)
                                    ),
                                    Modifier.weight(1f)
                                ) {
                                    picked = it
                                    onPick(it)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Three in a row as long as a long word fits */
@Composable
private fun optionColumns() = with(LocalDensity.current) {
    if (LocalWindowInfo.current.containerSize.width.toDp().value / fontScale < 400) 2 else 3
}

@Composable
private fun OptionButton(
    label: String, selected: Boolean, shape: Shape, modifier: Modifier, onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier
            .fillMaxHeight()
            .heightIn(min = 56.dp)
            .clip(shape)
            .selectable(selected, role = Role.RadioButton, onClick = onClick),
        shape,
        if (selected) colors.primary else colors.surfaceBright,
        if (selected) colors.onPrimary else colors.onSurfaceVariant
    ) {
        Box(Modifier.padding(horizontal = 6.dp, vertical = 8.dp), Alignment.Center) {
            Text(
                label, textAlign = TextAlign.Center,
                style = MaterialTheme.typography.labelMedium.copy(
                    hyphens = Hyphens.Auto, lineBreak = LineBreak.Paragraph
                )
            )
        }
    }
}
