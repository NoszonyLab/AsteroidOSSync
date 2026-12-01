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
package org.asteroidos.desk

/** What can end the connection to this computer. The watch does not know how it is reached. */
object Cuts {
    private val actions = setOf("wifi.disconnect", "wifi.forget", "wifi.connect", "wifi.hidden")

    fun byValue(key: String, value: Any) = key == "wifi.powered" && value == false

    fun byAction(key: String) = key in actions
}
