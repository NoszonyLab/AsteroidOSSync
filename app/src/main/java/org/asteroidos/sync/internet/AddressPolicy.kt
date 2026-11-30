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

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

/** Where the watch may connect to through the phone */
open class AddressPolicy(private val settings: Settings) {
    interface Settings {
        fun allowLan(): Boolean

        /** One of the phone's own addresses */
        fun isOwn(address: InetAddress): Boolean
    }

    open fun isAllowed(a: InetAddress): Boolean {
        val b = a.address
        val x = b[0].toInt() and 255
        val y = b[1].toInt() and 255
        if (a.isAnyLocalAddress || a.isLoopbackAddress || a.isMulticastAddress || a.isLinkLocalAddress) return false
        val lan = when (a) {
            is Inet4Address -> {
                if (x == 0 || x >= 224) return false
                x == 10 || (x == 172 && y in 16..31) || (x == 192 && y == 168) ||
                        (x == 100 && y in 64..127) || (x == 198 && (y == 18 || y == 19))
            }
            is Inet6Address -> {
                // forms that carry an IPv4 address: ::/80, 64:ff9b::/32, 2002::/16
                val zero = (0 until 10).all { b[it].toInt() == 0 }
                if (zero || (x == 0 && y == 0x64) || (x == 0x20 && y == 2)) return false
                (x and 0xfe) == 0xfc || a.isSiteLocalAddress
            }
            else -> return false
        }
        return !settings.isOwn(a) && (!lan || settings.allowLan())
    }
}
