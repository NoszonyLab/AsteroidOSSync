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

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import org.asteroidos.sync.shared.*
import org.asteroidos.sync.ui.hostTexts
import org.asteroidos.sync.ui.BigButton
import org.asteroidos.sync.ui.Page
import org.asteroidos.sync.ui.RoundButton
import org.asteroidos.sync.ui.SyncIcons
import org.asteroidos.sync.ui.screenInsets
import org.asteroidos.sync.watchmanager.model.Crop
import kotlin.math.roundToInt

/** [aspect] is the width of the screen of the watch by its height; not [enabled] while the watch is not there */
@Composable
fun CropScreen(picture: ImageBitmap, aspect: Float, enabled: Boolean, onBack: () -> Unit, onDone: (Crop) -> Unit) = Page {
    var crop by remember(picture) { mutableStateOf(Crop.middle(picture.width, picture.height)) }
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .screenInsets()
            .padding(16.dp, 8.dp, 16.dp, 16.dp),
        Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally,
    ) {
        RoundButton(
            SyncIcons.Back, hostTexts.back, onBack,
            Modifier
                .size(48.dp)
                .align(Alignment.Start),
        )
        Title(stringResource(Res.string.wm_crop_title), Modifier.align(Alignment.Start))
        Text(
            stringResource(Res.string.wm_crop_explain), Modifier.padding(horizontal = 8.dp).align(Alignment.Start),
            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge,
        )
        Canvas(
            Modifier
                .widthIn(max = 380.dp)
                .fillMaxWidth()
                .aspectRatio(aspect)
                // Most watches are round; what is outside is only not seen on those
                .clip(if (aspect == 1f) CircleShape else RoundedCornerShape(44.dp))
                .background(Color.Black)
                .pointerInput(picture, aspect) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        val rect = crop.rect(picture.width, picture.height, aspect)
                        val scale = (rect[2] - rect[0]) / size.width
                        crop = Crop(crop.centerX - pan.x * scale, crop.centerY - pan.y * scale, crop.zoom * zoom)
                            .within(picture.width, picture.height, aspect)
                    }
                },
        ) {
            val rect = crop.rect(picture.width, picture.height, aspect)
            drawImage(
                picture,
                IntOffset(rect[0].roundToInt(), rect[1].roundToInt()),
                IntSize((rect[2] - rect[0]).roundToInt().coerceAtLeast(1), (rect[3] - rect[1]).roundToInt().coerceAtLeast(1)),
                dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
                filterQuality = FilterQuality.Medium,
            )
        }
        val zoom = stringResource(Res.string.wm_zoom)
        Slider(
            crop.zoom, { crop = crop.copy(zoom = it).within(picture.width, picture.height, aspect) },
            Modifier.semantics { contentDescription = zoom }, valueRange = 1f..Crop.MAX_ZOOM,
        )
        BigButton({ if (enabled) onDone(crop) }, colors = if (enabled) ButtonDefaults.buttonColors() else ButtonDefaults.filledTonalButtonColors()) {
            Text(if (enabled) stringResource(Res.string.wm_set_wallpaper) else hostTexts.disconnected)
        }
    }
}
