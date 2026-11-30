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

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.asteroidos.sync.R

/** A thing the app wants from the system */
data class PermissionRow(val title: String, val text: String, val granted: Boolean, val ask: () -> Unit)

@Composable
fun WelcomeScreen(onStart: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Page(colors.hero) {
        BoxWithConstraints(
            Modifier
                .screenInsets()
                .padding(24.dp)
        ) {
            val textHeight = maxHeight * 0.6f
            Column {
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clipToBounds()
                ) {
                    WatchPicture(
                        body = colors.onHero, ring = colors.hero,
                        dial = colors.onHero, hands = colors.hero,
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .padding(vertical = 16.dp)
                            .aspectRatio(1f)
                    )
                }
                Column(
                    Modifier
                        .heightIn(max = textHeight)
                        .verticalScroll(rememberScrollState()),
                    Arrangement.spacedBy(16.dp)
                ) {
                    FittingText(stringResource(R.string.intro_slide1_title), WelcomeStyle, color = colors.onHero)
                    Text(
                        stringResource(R.string.intro_slide1_subtitle),
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.onHero
                    )
                    Spacer(Modifier.height(8.dp))
                }
                BigButton(
                    onStart, height = 80.dp,
                    colors = ButtonDefaults.buttonColors(colors.onHero, colors.hero),
                ) { Text(stringResource(R.string.get_started)) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun PermissionsScreen(
    rows: List<PermissionRow>,
    goOn: String,
    snackbars: SnackbarHostState = remember { SnackbarHostState() },
    onGoOn: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    Page {
        Box(Modifier.screenInsets()) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 16.dp)) {
                Row(
                    Modifier.padding(start = 8.dp, end = 8.dp, bottom = 20.dp),
                    Arrangement.spacedBy(8.dp), Alignment.Bottom
                ) {
                    Text(stringResource(R.string.permissions), Modifier.weight(1f), style = type.displaySmall)
                    Text(
                        stringResource(R.string.permissions_granted, rows.count { it.granted }, rows.size),
                        style = type.titleLarge, color = colors.primary
                    )
                }
                Segments(
                    Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                ) {
                    rows.forEachIndexed { index, row ->
                        SegmentedListItem(
                            shapes = ListItemDefaults.segmentedShapes(index, rows.size),
                            modifier = Modifier.heightIn(min = 100.dp),
                            colors = ListItemDefaults.segmentedColors(containerColor = colors.surfaceBright),
                            verticalAlignment = Alignment.CenterVertically,
                            supportingContent = { Text(row.text, style = type.bodyMedium) },
                            trailingContent = { PermissionButton(row) }
                        ) { Text(row.title, style = type.titleMedium) }
                    }
                }
                Spacer(Modifier.height(16.dp))
                BigButton(onGoOn) { Text(goOn) }
            }
            SnackbarHost(
                snackbars,
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 96.dp)
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PermissionButton(row: PermissionRow) {
    val colors = MaterialTheme.colorScheme
    val label = stringResource(if (row.granted) R.string.done else R.string.allow)
    Button(
        onClick = row.ask,
        enabled = !row.granted,
        shapes = ButtonDefaults.shapes(
            RoundedCornerShape(if (row.granted) 18.dp else 28.dp), RoundedCornerShape(16.dp)
        ),
        modifier = Modifier
            .widthIn(min = 96.dp)
            .heightIn(min = 56.dp)
            .semantics { contentDescription = "$label, ${row.title}" },
        colors = ButtonDefaults.buttonColors(
            disabledContainerColor = colors.tertiaryContainer, disabledContentColor = colors.onTertiaryContainer
        )
    ) { Text(label, style = MaterialTheme.typography.labelLarge) }
}

/** A phone that cannot run the app */
@Composable
fun UnsupportedScreen(title: String, text: String) {
    val colors = MaterialTheme.colorScheme
    Page {
        Column(
            Modifier
                .fillMaxSize()
                .screenInsets()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 32.dp),
            Arrangement.spacedBy(24.dp, Alignment.CenterVertically),
            Alignment.CenterHorizontally
        ) {
            WatchPicture(
                body = colors.surfaceContainerHighest, ring = colors.surfaceContainer,
                dial = colors.onSurfaceVariant, hands = colors.surfaceContainerHighest,
                modifier = Modifier.size(240.dp), crossed = true
            )
            Text(title, style = MaterialTheme.typography.displaySmall, textAlign = TextAlign.Center)
            Text(
                text, style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}
