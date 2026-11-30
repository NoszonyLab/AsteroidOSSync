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

import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.asteroidos.sync.R

/** What the bar can lead to. Only [WATCH] needs nothing from the watch. */
enum class WatchTab(@StringRes val title: Int, val icon: ImageVector) {
    WATCH(R.string.watch, SyncIcons.Watch),
    FACES(R.string.watch_faces, SyncIcons.Clock),
    APPS(R.string.apps, SyncIcons.Apps),
    SETTINGS(R.string.action_settings, SyncIcons.Sliders)
}

/**
 * The screens of the watch above their bar. [content] gets the height to keep free at its end.
 * With fewer than two [tabs] there is nothing to choose from and no bar.
 */
@Composable
fun TabbedPage(
    tabs: Collection<WatchTab>,
    selected: WatchTab,
    onSelect: (WatchTab) -> Unit,
    content: @Composable (Dp) -> Unit
) {
    Box(Modifier.fillMaxSize()) {
        content(if (tabs.size > 1) 104.dp else 16.dp)
        TabBar(
            tabs, selected, onSelect,
            Modifier
                .align(Alignment.BottomCenter)
                .screenInsets()
                .padding(bottom = 16.dp)
        )
    }
}

@Composable
private fun TabBar(tabs: Collection<WatchTab>, selected: WatchTab, onSelect: (WatchTab) -> Unit, modifier: Modifier) {
    if (tabs.size < 2) return
    val colors = MaterialTheme.colorScheme
    val dark = colors.isDark
    val bar = if (dark) colors.primary else colors.onHero
    val onBar = if (dark) colors.onPrimary else colors.hero
    val chosen = if (dark) colors.onPrimary else colors.hero
    val onChosen = if (dark) colors.primary else colors.onHero
    Row(
        modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth()
            .height(72.dp)
            .clip(RoundedCornerShape(50))
            .background(bar)
            .padding(8.dp)
            .selectableGroup(),
        Arrangement.spacedBy(4.dp)
    ) {
        WatchTab.entries.filter { it in tabs }.forEach { tab ->
            val isSelected = tab == selected
            val background by animateColorAsState(if (isSelected) chosen else bar)
            Row(
                Modifier
                    .weight(if (isSelected) 2.4f else 1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(50))
                    .background(background)
                    .selectable(isSelected, role = Role.Tab) { onSelect(tab) }
                    .padding(horizontal = 8.dp),
                Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                Alignment.CenterVertically
            ) {
                val title = stringResource(tab.title)
                Icon(tab.icon, if (isSelected) null else title, tint = if (isSelected) onChosen else onBar)
                if (isSelected)
                    Text(
                        title, color = onChosen, style = MaterialTheme.typography.titleSmall,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
            }
        }
    }
}
