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
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import org.asteroidos.sync.R

private val Ink = Color(0xFF2E1500)
private val Orange = Color(0xFFFF9A3D)
private val Peach = Color(0xFFFFDCC2)
private val Brown = Color(0xFF8A4A00)

private val LightColors = lightColorScheme(
    primary = Brown,
    onPrimary = Color.White,
    primaryContainer = Orange,
    onPrimaryContainer = Ink,
    inversePrimary = Color(0xFFFFB77C),
    primaryFixed = Peach,
    primaryFixedDim = Orange,
    onPrimaryFixed = Ink,
    onPrimaryFixedVariant = Color(0xFF5A2F00),
    secondary = Color(0xFF6F5B4C),
    onSecondary = Color.White,
    secondaryContainer = Peach,
    onSecondaryContainer = Color(0xFF5A2F00),
    tertiary = Color(0xFF2C6389),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFBFE3FF),
    onTertiaryContainer = Color(0xFF0B2F47),
    background = Color(0xFFF3EDF0),
    onBackground = Color(0xFF1E1A1D),
    surface = Color(0xFFFBF5F8),
    onSurface = Color(0xFF1E1A1D),
    surfaceVariant = Color(0xFFE8E0E4),
    onSurfaceVariant = Color(0xFF5B5257),
    surfaceTint = Brown,
    inverseSurface = Color(0xFF332F32),
    inverseOnSurface = Color(0xFFF7F0F3),
    outline = Color(0xFF7C7278),
    outlineVariant = Color(0xFFCFC4C9),
    surfaceBright = Color(0xFFFFFBFD),
    surfaceDim = Color(0xFFDFD8DB),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF8F2F5),
    surfaceContainer = Color(0xFFF3EDF0),
    surfaceContainerHigh = Color(0xFFE8E0E4),
    surfaceContainerHighest = Color(0xFFE0D6DB),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFFFB77C),
    onPrimary = Color(0xFF4A2500),
    primaryContainer = Color(0xFF5C3000),
    onPrimaryContainer = Peach,
    inversePrimary = Brown,
    secondary = Color(0xFFE2C0A8),
    onSecondary = Color(0xFF412C1B),
    secondaryContainer = Color(0xFF5C3000),
    onSecondaryContainer = Peach,
    tertiary = Color(0xFF9BCBF3),
    onTertiary = Color(0xFF00344F),
    tertiaryContainer = Color(0xFF1C4B6C),
    onTertiaryContainer = Color(0xFFCDE7FF),
    background = Color(0xFF141115),
    onBackground = Color(0xFFEDE5E9),
    surface = Color(0xFF141115),
    onSurface = Color(0xFFEDE5E9),
    surfaceVariant = Color(0xFF3A343B),
    onSurfaceVariant = Color(0xFFC9BEC4),
    surfaceTint = Color(0xFFFFB77C),
    inverseSurface = Color(0xFFEDE5E9),
    inverseOnSurface = Color(0xFF332F32),
    outline = Color(0xFF9C9197),
    outlineVariant = Color(0xFF4D464B),
    surfaceBright = Color(0xFF252127),
    surfaceDim = Color(0xFF141115),
    surfaceContainerLowest = Color(0xFF0E0B0F),
    surfaceContainerLow = Color(0xFF1C181D),
    surfaceContainer = Color(0xFF141115),
    surfaceContainerHigh = Color(0xFF2F2A31),
    surfaceContainerHighest = Color(0xFF3A343B),
)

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

// Every weight is its own family: the variable font is set here, not picked by FontWeight
private fun TextStyle.flex(weight: Int, width: Float = 100f) =
    copy(fontFamily = robotoFlex(weight, width), fontWeight = FontWeight(weight))

private fun TextStyle.hyphenated() = copy(hyphens = Hyphens.Auto, lineBreak = LineBreak.Paragraph)

private val AppTypography = Typography().run {
    copy(
        displayLarge = displayLarge.flex(800, 115f).copy(fontSize = 80.sp, lineHeight = 80.sp, letterSpacing = (-0.04).em),
        displayMedium = displayMedium.flex(800, 120f).copy(fontSize = 45.sp, lineHeight = 52.sp, letterSpacing = (-0.02).em),
        displaySmall = displaySmall.flex(800, 118f).copy(fontSize = 40.sp, lineHeight = 46.sp, letterSpacing = (-0.025).em),
        headlineLarge = headlineLarge.flex(800, 115f).copy(fontSize = 36.sp, lineHeight = 42.sp, letterSpacing = (-0.015).em),
        headlineMedium = headlineMedium.flex(750, 112f).copy(fontSize = 26.sp, lineHeight = 32.sp),
        headlineSmall = headlineSmall.flex(700).copy(fontSize = 24.sp, lineHeight = 32.sp),
        titleLarge = titleLarge.hyphenated().flex(700).copy(fontSize = 20.sp, lineHeight = 26.sp),
        titleMedium = titleMedium.hyphenated().flex(650).copy(fontSize = 17.sp, lineHeight = 22.sp),
        titleSmall = titleSmall.flex(650).copy(fontSize = 15.sp),
        bodyLarge = bodyLarge.hyphenated().flex(550).copy(fontSize = 16.sp, lineHeight = 22.sp, letterSpacing = 0.sp),
        bodyMedium = bodyMedium.hyphenated().flex(450).copy(fontSize = 14.sp, lineHeight = 19.sp, letterSpacing = 0.sp),
        bodySmall = bodySmall.flex(450),
        labelLarge = labelLarge.flex(650).copy(fontSize = 15.sp, letterSpacing = 0.sp),
        labelMedium = labelMedium.flex(600).copy(fontSize = 14.sp, lineHeight = 17.sp, letterSpacing = 0.sp),
        labelSmall = labelSmall.flex(600),
    )
}

/** The one-word welcome, larger than any text style */
val WelcomeStyle = TextStyle(fontSize = 88.sp, lineHeight = 84.sp, letterSpacing = (-0.045).em).flex(850, 125f)

val ColorScheme.isDark get() = surface.luminance() < 0.5f

/** The most colourful surface, a strong tone also with the pale containers of dynamic colours */
val ColorScheme.hero get() = if (isDark) primaryContainer else primaryFixedDim
val ColorScheme.onHero get() = if (isDark) onPrimaryContainer else onPrimaryFixed

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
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
    MaterialExpressiveTheme(
        colorScheme = colors,
        motionScheme = MotionScheme.expressive(),
        typography = AppTypography,
    ) { CompositionLocalProvider(LocalHostTexts provides texts, content = content) }
}
