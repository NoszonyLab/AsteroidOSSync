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
package org.asteroidos.desk.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import org.asteroidos.desk.texts.Res
import org.asteroidos.desk.texts.apps
import org.asteroidos.desk.texts.back
import org.asteroidos.desk.texts.cancel
import org.asteroidos.desk.texts.not_connected
import org.asteroidos.desk.texts.ok
import org.asteroidos.sync.ui.DarkColors
import org.asteroidos.sync.ui.HostTexts
import org.asteroidos.sync.ui.LightColors
import org.asteroidos.sync.ui.SharedTheme
import org.asteroidos.sync.ui.syncTypography
import org.jetbrains.compose.resources.stringResource

@OptIn(ExperimentalTextApi::class)
private fun robotoFlex(weight: Int, width: Float) = FontFamily(
    Font(
        "font/roboto_flex.ttf", FontWeight(weight),
        variationSettings = FontVariation.Settings(FontVariation.weight(weight), FontVariation.width(width)),
    ),
)

private val DeskTypography: Typography by lazy { syncTypography(::robotoFlex) }

@Composable
fun DeskTheme(dark: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val texts = HostTexts(
        stringResource(Res.string.ok), stringResource(Res.string.cancel), stringResource(Res.string.back), stringResource(Res.string.apps),
        stringResource(Res.string.not_connected),
    )
    SharedTheme(remember(dark) { if (dark) DarkColors else LightColors }, DeskTypography, texts) {
        Surface(modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceContainer, content = content)
    }
}
