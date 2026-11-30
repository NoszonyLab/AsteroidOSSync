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

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf

/** Texts that the app has in more languages than the screens here */
class HostTexts(
    val ok: String = "OK",
    val cancel: String = "Cancel",
    val back: String = "Back",
    val apps: String = "Apps",
    val disconnected: String = "Disconnected",
)

val LocalHostTexts = staticCompositionLocalOf { HostTexts() }

val hostTexts @Composable get() = LocalHostTexts.current
