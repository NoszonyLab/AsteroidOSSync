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

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The page every screen is drawn on */
@Composable
fun Page(color: Color = MaterialTheme.colorScheme.surfaceContainer, content: @Composable () -> Unit) {
    Surface(Modifier.fillMaxSize(), color = color, content = content)
}

/** Room for the bars and the camera hole */
@Composable
fun Modifier.screenInsets() = windowInsetsPadding(WindowInsets.safeDrawing)

@Composable
fun Segments(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth(), Arrangement.spacedBy(ListItemDefaults.SegmentedGap), content = content)
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun segmentColors() = ListItemDefaults.segmentedColors(
    containerColor = MaterialTheme.colorScheme.surfaceBright,
    selectedContainerColor = MaterialTheme.colorScheme.surfaceBright,
    selectedContentColor = MaterialTheme.colorScheme.onSurface,
    selectedSupportingContentColor = MaterialTheme.colorScheme.onSurfaceVariant
)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun segmentShapes(index: Int, count: Int): ListItemShapes {
    val shapes = ListItemDefaults.segmentedShapes(index, count)
    return shapes.copy(selectedShape = shapes.shape)
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun LinkRow(
    index: Int,
    count: Int,
    title: String,
    onClick: () -> Unit,
    textStyle: TextStyle = MaterialTheme.typography.bodyLarge,
    minHeight: Dp = 64.dp,
    leading: @Composable (() -> Unit)? = null
) {
    SegmentedListItem(
        onClick = onClick,
        shapes = segmentShapes(index, count),
        modifier = Modifier.heightIn(min = minHeight),
        leadingContent = leading,
        trailingContent = { Icon(SyncIcons.Forward, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
        verticalAlignment = Alignment.CenterVertically,
        colors = segmentColors()
    ) { Text(title, style = textStyle) }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SwitchRow(
    index: Int,
    count: Int,
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    icon: ImageVector? = null,
    summary: String? = null
) {
    SegmentedListItem(
        checked = checked,
        onCheckedChange = onCheckedChange,
        shapes = segmentShapes(index, count),
        modifier = Modifier
            .heightIn(min = 62.dp)
            .semantics { role = Role.Switch },
        leadingContent = icon?.let { { Icon(it, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) } },
        trailingContent = { Switch(checked, null) },
        supportingContent = summary?.let { { Text(it, style = MaterialTheme.typography.bodyMedium) } },
        verticalAlignment = Alignment.CenterVertically,
        colors = segmentColors()
    ) { Text(title, style = MaterialTheme.typography.bodyLarge) }
}

/** The main action of a screen; its corners give way when pressed */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun BigButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 72.dp,
    colors: ButtonColors = ButtonDefaults.buttonColors(),
    style: TextStyle = MaterialTheme.typography.titleLarge,
    content: @Composable RowScope.() -> Unit
) {
    Button(
        onClick = onClick,
        shapes = ButtonDefaults.shapes(RoundedCornerShape(50), RoundedCornerShape(height / 4)),
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = height),
        colors = colors,
    ) {
        ProvideTextStyle(style.copy(textAlign = TextAlign.Center)) { content() }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun RoundButton(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(50),
    container: Color = MaterialTheme.colorScheme.surfaceBright,
    content: Color = MaterialTheme.colorScheme.onSurfaceVariant
) {
    FilledIconButton(
        onClick = onClick,
        shapes = IconButtonDefaults.shapes(shape, RoundedCornerShape(12.dp)),
        modifier = modifier,
        colors = IconButtonDefaults.filledIconButtonColors(container, content)
    ) { Icon(icon, description) }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun cookieShape(): Shape = MaterialShapes.Cookie12Sided.toShape()

/** The watch of the pictures: a cookie with a dial. Without hands a cross. */
@Composable
fun WatchPicture(
    body: Color,
    ring: Color,
    dial: Color,
    hands: Color,
    modifier: Modifier = Modifier,
    crossed: Boolean = false,
    description: String? = null
) {
    val shape = cookieShape()
    Box(
        modifier.clearAndSetSemantics { if (description != null) contentDescription = description },
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .clip(shape)
                .background(body)
        )
        Canvas(Modifier.fillMaxSize()) {
            // the drawing is 116 units wide
            val unit = size.minDimension / 116
            fun at(x: Float, y: Float) = center + Offset(x * unit, y * unit)
            drawCircle(ring, 40 * unit)
            drawCircle(dial, 34 * unit)
            fun line(x1: Float, y1: Float, x2: Float, y2: Float) =
                drawLine(hands, at(x1, y1), at(x2, y2), 5 * unit, StrokeCap.Round)
            if (crossed) {
                line(-10f, 10f, 10f, -10f)
                line(-10f, -10f, 10f, 10f)
            } else {
                line(0f, 0f, 0f, -22f)
                line(0f, 0f, 15f, 9f)
                drawCircle(hands, 4 * unit)
            }
        }
    }
}

/** One line that gets smaller rather than wrapping */
@Composable
fun FittingText(
    text: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified
) {
    Text(
        text, modifier, color = color, style = style, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
        autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = style.fontSize, stepSize = 1.sp)
    )
}
