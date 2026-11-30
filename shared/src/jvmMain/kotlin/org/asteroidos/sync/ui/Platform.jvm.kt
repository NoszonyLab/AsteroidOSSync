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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.text.NumberFormat
import java.util.Locale

/** What the key for back leads to: the last that is there */
class BackKey {
    private val handlers = mutableListOf<() -> Unit>()

    internal fun add(handler: () -> Unit) {
        handlers += handler
    }

    internal fun remove(handler: () -> Unit) {
        handlers -= handler
    }

    /** False when there is nothing to go back to */
    fun pressed(): Boolean {
        val last = handlers.lastOrNull() ?: return false
        last()
        return true
    }
}

val LocalBackKey = staticCompositionLocalOf { BackKey() }

@Composable
actual fun BackGesture(enabled: Boolean, onGesture: suspend (Flow<Float>) -> Unit) {
    val key = LocalBackKey.current
    val scope = rememberCoroutineScope()
    val current by rememberUpdatedState(onGesture)
    if (enabled) DisposableEffect(key) {
        val handler: () -> Unit = { scope.launch { current(emptyFlow()) } }
        key.add(handler)
        onDispose { key.remove(handler) }
    }
}

@Composable
actual fun WhileShown(block: suspend () -> Unit) = LaunchedEffect(Unit) { block() }

@Composable
actual fun currentLocale(): Locale = Locale.getDefault()

@Composable
actual fun rememberTimeFormat(key: Any?): DateFormat {
    val locale = currentLocale()
    return remember(locale, key) { DateFormat.getTimeInstance(DateFormat.SHORT, locale) }
}

private val UNITS = listOf("B", "kB", "MB", "GB")

@Composable
actual fun fileSize(bytes: Long): String {
    var value = bytes.toDouble()
    var unit = 0
    while (value >= 1000 && unit < UNITS.lastIndex) {
        value /= 1000
        unit++
    }
    val format = NumberFormat.getInstance(currentLocale()).apply { maximumFractionDigits = if (unit == 0 || value >= 100) 0 else 1 }
    return format.format(value) + "\u00a0" + UNITS[unit]
}
