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

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import org.asteroidos.sync.R

// Android 7 cannot set the axes and would draw every text in the regular weight
@OptIn(ExperimentalTextApi::class)
private fun robotoFlex(weight: Int, width: Float) =
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) FontFamily.Default
    else FontFamily(
        Font(
            R.font.roboto_flex, FontWeight(weight),
            variationSettings = FontVariation.Settings(FontVariation.weight(weight), FontVariation.width(width))
        )
    )

private val AppTypography = syncTypography(::robotoFlex)

/** The one-word welcome, larger than any text style */
val WelcomeStyle = TextStyle(fontSize = 88.sp, lineHeight = 84.sp, letterSpacing = (-0.045).em).flex(::robotoFlex, 850, 125f)

@Composable
fun SyncTheme(
    dark: Boolean = isSystemInDarkTheme(),
    dynamic: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val colors = when {
        dynamic && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> DarkColors
        else -> LightColors
    }
    val texts = HostTexts(
        stringResource(android.R.string.ok), stringResource(R.string.cancel), stringResource(R.string.back), stringResource(R.string.apps),
        stringResource(R.string.disconnected),
    )
    SharedTheme(colors, AppTypography, texts, content)
}
