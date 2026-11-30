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

package org.asteroidos.sync.internet

/** The phone's network, and what its owner allows */
interface Uplink {
    fun interface Answer {
        /** null for none */
        fun onAnswer(answer: ByteArray?)
    }

    val isOnline: Boolean

    val isMetered: Boolean

    /** Bytes that may still go over a metered network */
    fun remaining(): Long

    fun used(bytes: Int, metered: Boolean)

    /** The answer may come from any thread */
    fun resolve(query: ByteArray, answer: Answer)
}
