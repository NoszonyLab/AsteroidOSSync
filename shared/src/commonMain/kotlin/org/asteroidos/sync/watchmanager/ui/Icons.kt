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

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp
import org.asteroidos.sync.ui.SyncIcons

private fun icon(path: String, width: Float = 2f) =
    ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f).addPath(
        addPathNodes(path), stroke = SolidColor(Color.Black), strokeLineWidth = width,
        strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
    ).build()

object WatchIcons {
    val Plus = icon("M12 5v14M5 12h14", 2.2f)
    val Minus = icon("M5 12h14", 2.2f)
    val Search = icon("M10.5 4a6.5 6.5 0 1 0 0 13a6.5 6.5 0 1 0 0-13M15.5 15.5L20 20")
    val Check = icon("M5 13l5 5 9-11", 2.2f)
    val Cross = icon("M6 6l12 12M18 6L6 18", 2.2f)
    val Download = icon("M12 4v11M7 10l5 5 5-5M5 20h14", 2.2f)
    val Up = icon("M12 19V5M6 11l6-6 6 6")
    val Down = icon("M12 5v14M6 13l6 6 6-6")
    val Wifi = icon("M3 9a13 13 0 0 1 18 0M6.5 13a8 8 0 0 1 11 0M12 18h.01")
    private val Display = icon("M7 3h10v18H7zM11 18h2")
    private val Moon = icon("M20 14A8 8 0 1 1 10 4a6.5 6.5 0 0 0 10 10")
    private val Panel = icon("M4 4h6v6H4zM14 4h6v6h-6zM4 14h6v6H4zM14 14h6v6h-6z")
    private val Sound = icon("M4 9v6h4l5 4V5L8 9zM17 9a4 4 0 0 1 0 6")
    private val Picture = icon("M4 4h16v16H4zM4 16l5-5 4 4 3-3 4 4")
    private val Launcher = icon("M5 5h3v3H5zM16 5h3v3h-3zM5 16h3v3H5zM16 16h3v3h-3z")
    private val Date = icon("M4 6h16v14H4zM4 11h16M8 3v4M16 3v4")
    private val Units = icon("M4 9h16v6H4zM8 9v3M12 9v3M16 9v3")
    private val Usb = icon("M12 21V4M9 7l3-3 3 3M7 11v3l5 3M17 10v3l-5 3")
    private val Key = icon("M8 11a4 4 0 1 0 0 8a4 4 0 1 0 0-8M11 12l9-9M16 7l3 3")
    private val Power = icon("M12 3v9M7 6a8 8 0 1 0 10 0")
    private val About = icon("M12 3a9 9 0 1 0 0 18a9 9 0 1 0 0-18M12 11v5M12 8h.01")

    private val pages = mapOf(
        "display" to Display, "nightstand" to Moon, "quickpanel" to Panel, "sound" to Sound, "wallpaper" to Picture,
        "launcher" to Launcher, "time" to SyncIcons.Clock, "date" to Date, "units" to Units,
        "language" to SyncIcons.Globe, "timezone" to SyncIcons.Globe, "bluetooth" to SyncIcons.Bluetooth, "wifi" to Wifi,
        "usb" to Usb, "ssh" to Key, "power" to Power, "about" to About,
    )

    fun page(id: String) = pages[id] ?: SyncIcons.Sliders
}
