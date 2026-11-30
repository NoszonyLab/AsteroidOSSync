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
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlin.math.sign
import org.asteroidos.sync.R

/** What the bar can lead to. Only [WATCH] needs nothing from the watch. */
enum class WatchTab(@StringRes val title: Int, val icon: ImageVector) {
    WATCH(R.string.watch, SyncIcons.Watch),
    FACES(R.string.watch_faces, SyncIcons.Clock),
    APPS(R.string.apps, SyncIcons.Apps),
    SETTINGS(R.string.action_settings, SyncIcons.Sliders)
}

/** What the bar covers */
val TabBarSpace = 104.dp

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
    val space by animateDpAsState(if (hasBar) TabBarSpace else 16.dp, scheme.defaultSpatialSpec())
    Box(Modifier.fillMaxSize()) {
        content(space.coerceAtLeast(0.dp))
        AnimatedVisibility(
            hasBar,
            Modifier
                .align(Alignment.BottomCenter)
                // Stays below the keyboard
                .windowInsetsPadding(WindowInsets.safeDrawing.exclude(WindowInsets.ime))
                .padding(bottom = 16.dp),
            fadeIn(scheme.defaultEffectsSpec()) + slideInVertically(scheme.defaultSpatialSpec()) { it },
            fadeOut(scheme.fastEffectsSpec()) + slideOutVertically(scheme.defaultSpatialSpec()) { it }
        ) { if (inBar != null) TabBar(WatchTab.entries.filter { it in inBar }, selected, hasBar, onSelect) }
    }
}

private val TabGap = 4.dp

/** The share of the chosen tab, for every one that the others have */
private const val CHOSEN = 2.4f

/** What the bar gives the chosen tab at [index], as a Row does: where it begins and how wide it is */
private fun chosenPart(index: Int, count: Int, width: Int, gap: Int): IntOffset {
    val room = width - gap * (count - 1)
    val unit = room / (count - 1 + CHOSEN)
    val sizes = List(count) { ((if (it == index) CHOSEN else 1f) * unit).roundToInt() }
    var left = room - sizes.sum()
    val exact = sizes.map { size -> size + left.sign.also { left -= it } }
    return IntOffset(exact.take(index).sum() + gap * index, exact[index])
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun TabBar(tabs: List<WatchTab>, selected: WatchTab, enabled: Boolean, onSelect: (WatchTab) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val scheme = MaterialTheme.motionScheme
    val dark = colors.isDark
    val bar = if (dark) colors.primary else colors.onHero
    val onBar = if (dark) colors.onPrimary else colors.hero
    val chosen = if (dark) colors.onPrimary else colors.hero
    val onChosen = if (dark) colors.primary else colors.onHero
    BoxWithConstraints(
        Modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth()
            .height(72.dp)
            .clip(RoundedCornerShape(50))
            .background(bar)
            .padding(8.dp)
    ) {
        val density = LocalDensity.current
        val part = with(density) {
            chosenPart(tabs.indexOf(selected).coerceAtLeast(0), tabs.size, constraints.maxWidth, TabGap.roundToPx())
        }
        // Moves to another tab, and is there at once when the bar itself is another
        val place by key(tabs.size, constraints.maxWidth) { animateIntAsState(part.x, scheme.defaultSpatialSpec()) }
        Box(
            Modifier
                .offset { IntOffset(place, 0) }
                .width(with(density) { part.y.toDp() })
                .fillMaxHeight()
                .clip(RoundedCornerShape(50))
                .background(chosen)
        )
        Row(Modifier.selectableGroup(), Arrangement.spacedBy(TabGap)) {
            tabs.forEach { tab ->
                key(tab) {
                    val isSelected = tab == selected
                    val weight by animateFloatAsState(if (isSelected) CHOSEN else 1f, scheme.defaultSpatialSpec())
                    val color by animateColorAsState(if (isSelected) onChosen else onBar, scheme.defaultEffectsSpec())
                    val title = stringResource(tab.title)
                    Row(
                        Modifier
                            .weight(weight.coerceAtLeast(0.1f))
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
                            enter = fadeIn(scheme.defaultEffectsSpec()) + expandHorizontally(scheme.defaultSpatialSpec(), Alignment.Start),
                            exit = fadeOut(scheme.fastEffectsSpec()) + shrinkHorizontally(scheme.defaultSpatialSpec(), Alignment.Start)
                        ) {
                            Text(
                                title, Modifier.padding(start = 8.dp), color = color, style = MaterialTheme.typography.titleSmall,
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}
