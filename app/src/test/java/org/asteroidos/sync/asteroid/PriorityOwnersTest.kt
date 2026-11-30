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

package org.asteroidos.sync.asteroid

import org.junit.Assert.assertEquals
import org.junit.Test

class PriorityOwnersTest {
    private val asked = ArrayList<Boolean>()
    private val owners = PriorityOwners { asked += it }
    private val transfer = Any()

    // InternetService is the one that does not say who it is
    @Test
    fun internetEndsDuringATransfer() {
        owners.request(true)
        owners.request(transfer, true)
        owners.request(false)
        assertEquals(listOf(true, true), asked)
        owners.request(transfer, false)
        assertEquals(listOf(true, true, false), asked)
    }

    @Test
    fun aTransferEndsWhileInternetIsActive() {
        owners.request(transfer, true)
        owners.request(true)
        owners.request(transfer, false)
        assertEquals(listOf(true, true), asked)
        owners.request(false)
        assertEquals(listOf(true, true, false), asked)
    }

    @Test
    fun aloneEveryCallGoesThroughAsBefore() {
        val calls = listOf(false, true, true, false, false, true)
        calls.forEach { owners.request(it) }
        assertEquals(calls, asked)
    }

    @Test
    fun aLostConnectionForgetsItsOwners() {
        owners.request(transfer, true)
        owners.clear()
        owners.request(false)
        assertEquals(listOf(true, false), asked)
    }
}
