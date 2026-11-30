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

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

/** The last value that was there */
@Composable
fun <T : Any> rememberLast(value: T?): T? {
    val kept = remember { arrayOfNulls<Any?>(1) }
    if (value != null) kept[0] = value
    @Suppress("UNCHECKED_CAST")
    return kept[0] as T?
}

/** The place in a list; one that is not there yet would be too short for it */
@Composable
fun rememberPlace(loaded: Boolean): LazyListState = if (loaded) rememberLazyListState() else remember { LazyListState() }

@Composable
fun rememberGridPlace(loaded: Boolean): LazyGridState = if (loaded) rememberLazyGridState() else remember { LazyGridState() }
