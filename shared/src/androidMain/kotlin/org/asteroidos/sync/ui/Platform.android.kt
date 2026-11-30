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

import android.annotation.SuppressLint
import android.text.format.Formatter
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.text.DateFormat
import java.util.Locale

// Collected by onGesture
@SuppressLint("NoCollectCallFound")
@Composable
actual fun BackGesture(enabled: Boolean, onGesture: suspend (Flow<Float>) -> Unit) =
    PredictiveBackHandler(enabled) { events -> onGesture(events.map { it.progress }) }

@Composable
actual fun WhileShown(block: suspend () -> Unit) {
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner) { owner.repeatOnLifecycle(Lifecycle.State.STARTED) { block() } }
}

@Composable
actual fun currentLocale(): Locale = LocalConfiguration.current.locales[0]

@Composable
actual fun rememberTimeFormat(key: Any?): DateFormat {
    val context = LocalContext.current
    return remember(context, currentLocale(), key) { android.text.format.DateFormat.getTimeFormat(context) }
}

@Composable
actual fun fileSize(bytes: Long): String = Formatter.formatShortFileSize(LocalContext.current, bytes)
