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

import java.util.Locale

/** What is known of time zones here */
interface ZoneData {
    /** Milliseconds east of UTC */
    fun offset(now: Long): Int
}

interface ZoneNames {
    fun city(id: String): String?
}

/** Null when it is not known */
expect fun zoneData(id: String): ZoneData?

expect fun zoneNames(locale: Locale): ZoneNames

/** The code of its country, "001" for the world */
expect fun zoneRegion(id: String): String?

expect fun canonicalZone(id: String): String?
