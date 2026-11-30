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
package org.asteroidos.sync.watchmanager.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.asteroidos.sync.shared.*
import org.asteroidos.sync.ui.hostTexts
import org.asteroidos.sync.ui.Fade
import org.asteroidos.sync.ui.Page
import org.asteroidos.sync.ui.RoundButton
import org.asteroidos.sync.ui.SyncIcons
import org.asteroidos.sync.ui.cookieShape
import org.asteroidos.sync.ui.entryMotion
import org.asteroidos.sync.ui.hero
import org.asteroidos.sync.ui.onHero
import org.asteroidos.sync.ui.rememberGridPlace
import org.asteroidos.sync.ui.screenInsets
import org.asteroidos.sync.watchmanager.protocol.Item

/** Items with pictures: the chosen one large, all of them below. [onBack] is null on a tab. */
@Composable
fun PicturesScreen(
    title: String,
    list: String,
    items: List<Item>?,
    selected: String?,
    host: FieldHost,
    bottomSpace: Dp,
    onBack: (() -> Unit)?,
    enabled: Boolean = true,
    onPick: (String) -> Unit,
    extra: (@Composable () -> Unit)? = null,
) = Page {
    LazyVerticalGrid(
        GridCells.Adaptive(112.dp),
        Modifier
            .fillMaxSize()
            .screenInsets(),
        rememberGridPlace(items != null),
        contentPadding = PaddingValues(16.dp, if (onBack == null) 24.dp else 8.dp, 16.dp, bottomSpace),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column(Modifier.padding(bottom = 12.dp), Arrangement.spacedBy(20.dp)) {
                if (onBack != null) RoundButton(SyncIcons.Back, hostTexts.back, onBack, Modifier.size(48.dp))
                Title(title)
                Chosen(list, items?.find { it.id == selected }, host)
                extra?.invoke()
            }
        }
        if (items == null || items.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
            Note(stringResource(if (items == null) Res.string.wm_loading else Res.string.wm_nothing_found))
        }
        items(items.orEmpty(), { it.id }) { item -> PreviewTile(list, item, item.id == selected, enabled, host, entryMotion()) { onPick(item.id) } }
    }
}

@Composable
private fun Chosen(list: String, item: Item?, host: FieldHost) {
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth(), RoundedCornerShape(44.dp), colors.hero, colors.onHero) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(16.dp),
            Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally,
        ) {
            Box(Modifier.height(196.dp), Alignment.Center) {
                Box(
                    Modifier
                        .size(212.dp)
                        .clip(cookieShape())
                        .background(colors.onHero),
                )
                PreviewImage(list, item, host, Modifier.size(148.dp))
            }
            Fade(item?.label ?: "", alignment = Alignment.Center) {
                Text(
                    it, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center,
                )
            }
        }
    }
}
