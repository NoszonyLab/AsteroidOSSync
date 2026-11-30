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

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.asteroidos.sync.R

/** [names] of the watches found, null for one that has none */
@Composable
fun ScanScreen(
    names: List<String?>,
    scanning: Boolean,
    onScan: () -> Unit,
    onStop: () -> Unit,
    onSelect: (Int) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Page {
        Column(
            Modifier
                .screenInsets()
                .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 16.dp),
            Arrangement.spacedBy(16.dp)
        ) {
            Column(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(48.dp, 48.dp, 28.dp, 28.dp))
                    .verticalScroll(rememberScrollState()),
                Arrangement.spacedBy(24.dp)
            ) {
                Radar(scanning)
                Text(
                    when {
                        scanning -> stringResource(R.string.searching)
                        names.isEmpty() -> stringResource(R.string.nothing_found)
                        names.size == 1 -> stringResource(R.string.one_found)
                        else -> stringResource(R.string.n_found, names.size)
                    },
                    Modifier
                        .padding(horizontal = 8.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.headlineLarge
                )
                Segments {
                    names.forEachIndexed { index, name ->
                        LinkRow(
                            index, names.size,
                            if (name.isNullOrEmpty()) stringResource(R.string.unknown_device) else name,
                            { onSelect(index) },
                            MaterialTheme.typography.titleLarge, 80.dp
                        )
                    }
                }
            }
            if (scanning)
                BigButton(
                    onStop,
                    colors = ButtonDefaults.buttonColors(colors.surfaceContainerHighest, colors.onSurfaceVariant)
                ) { Text(stringResource(R.string.scanning)) }
            else
                BigButton(onScan) { Text(stringResource(R.string.search_again)) }
        }
    }
}

@Composable
private fun Radar(scanning: Boolean) {
    val colors = MaterialTheme.colorScheme
    val turn = if (scanning)
        rememberInfiniteTransition().animateFloat(
            0f, 360f, infiniteRepeatable(tween(12_000, easing = LinearEasing), RepeatMode.Restart)
        )
    else null
    Box(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 340.dp)
            .clip(RoundedCornerShape(48.dp))
            .background(colors.secondaryContainer),
        Alignment.Center
    ) {
        Box(
            Modifier
                .size(256.dp)
                .graphicsLayer { rotationZ = turn?.value ?: 0f }
                .clip(cookieShape())
                .background(if (colors.isDark) colors.primary else colors.hero)
        )
        Box(
            Modifier
                .size(120.dp)
                .clip(CircleShape)
                .background(if (colors.isDark) colors.onPrimary else colors.onHero),
            Alignment.Center
        ) {
            Icon(
                SyncIcons.Bluetooth, null, Modifier.size(56.dp),
                tint = if (colors.isDark) colors.primary else colors.secondaryContainer
            )
        }
    }
}
