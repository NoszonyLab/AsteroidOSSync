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

import android.content.SharedPreferences

/** What has gone over metered networks today, for all links: an old one can end after the new one has begun */
class MeteredUse(private val prefs: SharedPreferences) {
    private var day = prefs.getLong(PREF_USED_DAY, 0)
    private var used = prefs.getLong(PREF_USED, 0)

    @Synchronized
    fun add(bytes: Int) {
        used += bytes
    }

    @Synchronized
    fun remaining(): Long {
        val today = System.currentTimeMillis() / DAY_MS
        if (today != day) {
            day = today
            used = 0
        }
        val limit = prefs.getInt(PhoneUplink.PREF_METERED_LIMIT, PhoneUplink.PREF_METERED_LIMIT_DEFAULT)
        return if (limit <= 0) Long.MAX_VALUE else limit * 1000000L - used
    }

    /** Writes the counter, which is not done for every packet */
    @Synchronized
    fun save() = prefs.edit().putLong(PREF_USED, used).putLong(PREF_USED_DAY, day).apply()

    private companion object {
        const val PREF_USED = "meteredUsed"
        const val PREF_USED_DAY = "meteredUsedDay"
        const val DAY_MS = 24 * 60 * 60 * 1000L
    }
}
