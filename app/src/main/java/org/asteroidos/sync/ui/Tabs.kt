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
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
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
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun TabbedPage(
    tabs: Collection<WatchTab>,
    selected: WatchTab,
    onSelect: (WatchTab) -> Unit,
    content: @Composable (Dp) -> Unit
) {
    val scheme = MaterialTheme.motionScheme
    val hasBar = tabs.size > 1
    // The bar on its way out still has what it had
    val inBar = rememberLast(tabs.takeIf { hasBar })
    val space by animateDpAsState(if (hasBar) 104.dp else 16.dp, scheme.defaultSpatialSpec())
    Box(Modifier.fillMaxSize()) {
        content(space.coerceAtLeast(0.dp))
        AnimatedVisibility(
            hasBar,
            Modifier
                .align(Alignment.BottomCenter)
                .screenInsets()
                .padding(bottom = 16.dp),
            fadeIn(scheme.defaultEffectsSpec()) + slideInVertically(scheme.defaultSpatialSpec()) { it },
            fadeOut(scheme.fastEffectsSpec()) + slideOutVertically(scheme.defaultSpatialSpec()) { it }
        ) { if (inBar != null) TabBar(WatchTab.entries.filter { it in inBar }, selected, hasBar, onSelect) }
    }
}

private val TabWidth = 72.dp
private val TabGap = 4.dp

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun TabBar(tabs: List<WatchTab>, selected: WatchTab, enabled: Boolean, onSelect: (WatchTab) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val scheme = MaterialTheme.motionScheme
    val dark = colors.isDark
    val bar = if (dark) colors.primary else colors.onPrimaryContainer
    val onBar = if (dark) colors.onPrimary else colors.primaryContainer
    val chosen = if (dark) colors.onPrimary else colors.primaryContainer
    val onChosen = if (dark) colors.primary else colors.onPrimaryContainer
    BoxWithConstraints(
        Modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth()
            .height(72.dp)
            .clip(RoundedCornerShape(50))
            .background(bar)
            .padding(8.dp)
    ) {
        val wide = maxWidth - (TabWidth + TabGap) * (tabs.size - 1)
        val place by animateDpAsState((TabWidth + TabGap) * tabs.indexOf(selected).coerceAtLeast(0), scheme.defaultSpatialSpec())
        Box(
            Modifier
                .offset { IntOffset(place.roundToPx(), 0) }
                .width(wide)
                .fillMaxHeight()
                .clip(RoundedCornerShape(50))
                .background(chosen)
        )
        Row(Modifier.selectableGroup(), Arrangement.spacedBy(TabGap)) {
            tabs.forEach { tab ->
                key(tab) {
                    val isSelected = tab == selected
                    val width by animateDpAsState(if (isSelected) wide else TabWidth, scheme.defaultSpatialSpec())
                    val color by animateColorAsState(if (isSelected) onChosen else onBar, scheme.defaultEffectsSpec())
                    val title = stringResource(tab.title)
                    Row(
                        Modifier
                            .width(width.coerceAtLeast(0.dp))
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(50))
                            .selectable(isSelected, enabled, Role.Tab) { onSelect(tab) }
                            .padding(horizontal = 8.dp),
                        Arrangement.Center,
                        Alignment.CenterVertically
                    ) {
                        Icon(tab.icon, if (isSelected) null else title, tint = color)
                        AnimatedVisibility(
                            isSelected,
                            enter = fadeIn(scheme.defaultEffectsSpec()) + expandHorizontally(scheme.defaultSpatialSpec()),
                            exit = fadeOut(scheme.fastEffectsSpec()) + shrinkHorizontally(scheme.defaultSpatialSpec())
                        ) {
                            Text(
                                title, Modifier.padding(start = 8.dp), color = color, style = MaterialTheme.typography.titleSmall,
                                maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}
