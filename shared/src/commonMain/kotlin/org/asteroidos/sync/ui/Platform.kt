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
import kotlinx.coroutines.flow.Flow
import java.text.DateFormat
import java.util.Locale

/**
 * The gesture or key that leads back. [onGesture] collects how far it is, from 0 to 1; when that ends the
 * user means it, and when it is cancelled not.
 */
@Composable
expect fun BackGesture(enabled: Boolean, onGesture: suspend (Flow<Float>) -> Unit)

/** Runs while somebody can see it */
@Composable
expect fun WhileShown(block: suspend () -> Unit)

@Composable
expect fun currentLocale(): Locale

/** How the user wants the time of day; made again with [key] */
@Composable
expect fun rememberTimeFormat(key: Any?): DateFormat

/** A size for people */
@Composable
expect fun fileSize(bytes: Long): String
