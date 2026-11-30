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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.asteroidos.sync.R
import org.asteroidos.sync.ui.LinkRow
import org.asteroidos.sync.ui.Page
import org.asteroidos.sync.ui.RoundButton
import org.asteroidos.sync.ui.Segments
import org.asteroidos.sync.ui.SyncIcons
import org.asteroidos.sync.ui.hero
import org.asteroidos.sync.ui.onHero
import org.asteroidos.sync.ui.screenInsets
import org.asteroidos.sync.watchmanager.protocol.Schema

private val groups = listOf(
    listOf("display", "nightstand", "quickpanel", "sound"),
    listOf("wallpaper", "face", "launcher"),
    listOf("time", "date", "units", "language", "timezone"),
    listOf("bluetooth", "wifi", "usb", "power", "about"),
)

@Composable
fun Title(text: String, modifier: Modifier = Modifier) = Text(
    text,
    modifier
        .padding(horizontal = 8.dp)
        .semantics { heading() },
    style = MaterialTheme.typography.displaySmall,
)

/** Where there is nothing to show (yet) */
@Composable
fun Note(text: String) = Text(
    text,
    Modifier
        .fillMaxWidth()
        .padding(horizontal = 24.dp, vertical = 48.dp),
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    style = MaterialTheme.typography.bodyLarge,
    textAlign = TextAlign.Center,
)

@Composable
fun Badge(icon: ImageVector, shape: Shape, container: Color, content: Color, size: Dp = 40.dp) = Box(
    Modifier
        .size(size)
        .clip(shape)
        .background(container),
    contentAlignment = Alignment.Center,
) { Icon(icon, null, Modifier.size(size * 0.55f), tint = content) }

/** The pages of the settings; pages that the app does not know come last */
@Composable
fun SettingsScreen(schema: Schema?, bottomSpace: Dp, onPage: (String) -> Unit) = Page {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .screenInsets()
            .padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = bottomSpace),
        Arrangement.spacedBy(16.dp),
    ) {
        Title(stringResource(R.string.wm_settings))
        if (schema == null) Note(stringResource(R.string.wm_loading))
        else {
            val known = groups.flatten()
            val others = schema.pages.filter { it.id !in known }
            groups.forEachIndexed { index, ids ->
                val pages = ids.mapNotNull { id -> schema.pages.find { it.id == id } } + if (index == groups.lastIndex) others else emptyList()
                if (pages.isNotEmpty()) PageGroup(index, pages, onPage)
            }
        }
    }
}

@Composable
private fun PageGroup(group: Int, pages: List<Schema.Page>, onPage: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = when (group) {
        0 -> RoundedCornerShape(20.dp)
        1 -> RoundedCornerShape(14.dp)
        2 -> RoundedCornerShape(20.dp, 20.dp, 20.dp, 8.dp)
        else -> RoundedCornerShape(16.dp, 8.dp, 16.dp, 8.dp)
    }
    val (container, content) = when (group) {
        0 -> colors.secondaryContainer to colors.onSecondaryContainer
        1 -> colors.hero to colors.onHero
        2 -> colors.tertiaryContainer to colors.onTertiaryContainer
        else -> colors.surfaceContainerHighest to colors.onSurface
    }
    Segments {
        pages.forEachIndexed { index, page ->
            LinkRow(index, pages.size, page.title, { onPage(page.id) }) { Badge(WatchIcons.page(page.id), shape, container, content) }
        }
    }
}

/** One page, as the watch describes it */
@Composable
fun SettingsPageScreen(page: Schema.Page, schema: Schema, host: FieldHost, bottomSpace: Dp, onBack: () -> Unit) = Page {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .screenInsets()
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = bottomSpace),
        Arrangement.spacedBy(16.dp),
    ) {
        RoundButton(SyncIcons.Back, stringResource(R.string.back), onBack, Modifier.size(48.dp))
        Title(page.title, Modifier.padding(bottom = 8.dp))
        Segments {
            page.fields.forEachIndexed { index, field ->
                // A dialog stays with its field when the watch describes itself again
                key(field.key) { Field(field, index, page.fields.size, schema.canSet(field), host) }
            }
        }
    }
}
