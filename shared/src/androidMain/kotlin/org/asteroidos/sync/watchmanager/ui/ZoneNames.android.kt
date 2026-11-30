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

import android.icu.text.TimeZoneNames
import android.icu.util.TimeZone
import java.util.Locale

actual fun zoneData(id: String): ZoneData? {
    val zone = TimeZone.getTimeZone(id).takeIf { it.id != TimeZone.UNKNOWN_ZONE_ID } ?: return null
    return object : ZoneData {
        override fun offset(now: Long) = zone.getOffset(now)
    }
}

actual fun zoneNames(locale: Locale): ZoneNames {
    val names = TimeZoneNames.getInstance(locale)
    return object : ZoneNames {
        override fun city(id: String): String? = names.getExemplarLocationName(id)
    }
}

actual fun zoneRegion(id: String): String? = TimeZone.getRegion(id)

actual fun canonicalZone(id: String): String? = TimeZone.getCanonicalID(id)
