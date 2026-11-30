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

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

private fun icon(path: String, width: Float = 2f, mirror: Boolean = false) =
    ImageVector.Builder(
        defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f, autoMirror = mirror
    ).addPath(
        addPathNodes(path),
        stroke = SolidColor(Color.Black),
        strokeLineWidth = width,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round
    ).build()

object SyncIcons {
    val Unpair = icon("M9 17H7A5 5 0 0 1 7 7h1M15 7h2a5 5 0 0 1 3.5 8.5M4 4l16 16")
    val Vibrate = icon("M11 6h2a3 3 0 0 1 3 3v6a3 3 0 0 1-3 3h-2a3 3 0 0 1-3-3V9a3 3 0 0 1 3-3M4 9v6M20 9v6M1.5 11v2M22.5 11v2")
    val Screenshot = icon("M4 8V6a2 2 0 0 1 2-2h2M16 4h2a2 2 0 0 1 2 2v2M20 16v2a2 2 0 0 1-2 2h-2M8 20H6a2 2 0 0 1-2-2v-2M12 8.5a3.5 3.5 0 1 0 0 7a3.5 3.5 0 1 0 0-7")
    val Bell = icon("M6 17V11a6 6 0 0 1 12 0v6M4 17h16M10 21h4")
    val Cloud = icon("M7 18a4 4 0 0 1 0-8 5.5 5.5 0 0 1 10.6 1.2A3.5 3.5 0 0 1 17.5 18z")
    val Forward = icon("M9 5l7 7-7 7", 2.5f, mirror = true)
    val Back = icon("M20 12H4M11 5l-7 7 7 7", 2.2f, mirror = true)
    val Clock = icon("M12 3a9 9 0 1 0 0 18a9 9 0 1 0 0-18M12 7v5l3 2")
    val Silence = icon("M6 17V11a6 6 0 0 1 9-5.2M18 11v3M4 17h13M10 21h4M4 4l16 16")
    val Call = icon("M5 4h4l2 5-2.5 1.5a11 11 0 0 0 5 5L15 13l5 2v4a2 2 0 0 1-2 2A15 15 0 0 1 3 6a2 2 0 0 1 2-2M15 4a5 5 0 0 1 5 5")
    val Globe = icon("M12 3a9 9 0 1 0 0 18a9 9 0 1 0 0-18M3 12h18M12 3c5 5 5 13 0 18c-5-5-5-13 0-18")
    val Fast = icon("M13 3L5 14h6l-1 7 8-11h-6z")
    val Backup = icon("M7 18a4 4 0 0 1 0-8 5.5 5.5 0 0 1 10.6 1.2A3.5 3.5 0 0 1 17.5 18M12 21v-8M9 15.5l3-3 3 3")
    val Bluetooth = icon("M7 7l10 10-5 4V3l5 4L7 17")
    val Key = icon("M8 11a4 4 0 1 0 0 8a4 4 0 1 0 0-8M11 12l8-8M16 7l3 3")
    val Watch = icon("M12 6a6 6 0 1 0 0 12a6 6 0 1 0 0-12M9 6l.7-4h4.6l.7 4M9 18l.7 4h4.6l.7-4")
    val Apps = icon("M12 3l8 4.5v9L12 21l-8-4.5v-9zM4 7.5l8 4.5 8-4.5M12 12v9")
    val Sliders = icon("M4 7h9M19 7h1M4 17h1M11 17h9M16 4a3 3 0 1 0 0 6a3 3 0 1 0 0-6M8 14a3 3 0 1 0 0 6a3 3 0 1 0 0-6")
}
