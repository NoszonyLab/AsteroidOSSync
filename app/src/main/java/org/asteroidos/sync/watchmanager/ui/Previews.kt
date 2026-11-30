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

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.asteroidos.sync.watchmanager.protocol.Item

private val Dial = Color(0xFF141115)

/** A round picture of the watch, loaded while it is shown */
@Composable
fun PreviewImage(list: String, item: Item?, host: FieldHost, modifier: Modifier = Modifier) {
    val image by produceState<ImageBitmap?>(null, list, item?.id, host) {
        value = null
        if (item?.preview == true) value = host.preview(list, item.id)
    }
    Box(
        modifier
            .clip(CircleShape)
            .background(Dial),
        Alignment.Center,
    ) { image?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) } }
}

/** An item of a list with pictures */
@Composable
fun PreviewTile(list: String, item: Item, selected: Boolean, enabled: Boolean, host: FieldHost, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val top by animateDpAsState(if (selected) 48.dp else 20.dp)
    val bottom by animateDpAsState(if (selected) 28.dp else 20.dp)
    val shape = RoundedCornerShape(top, top, bottom, bottom)
    Surface(
        Modifier
            .alpha(if (enabled) 1f else DISABLED)
            .clip(shape)
            .selectable(selected, enabled, role = Role.RadioButton, onClick = onClick),
        shape, if (selected) colors.primary else colors.surfaceBright, if (selected) colors.onPrimary else colors.onSurface,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(10.dp, 10.dp, 10.dp, 12.dp),
            Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally,
        ) {
            PreviewImage(
                list, item, host,
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .border(1.dp, colors.outlineVariant, CircleShape),
            )
            Text(
                item.label, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center,
                minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
