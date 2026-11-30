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

import org.junit.Assert.assertEquals
import org.junit.Test
import java.net.InetAddress

class AddressPolicyTest {
    private fun check(outside: Boolean, withLan: Boolean, vararg addresses: String) {
        for (a in addresses) {
            assertEquals(a, outside, policy(false).isAllowed(InetAddress.getByName(a)))
            assertEquals("$a with LAN", withLan, policy(true).isAllowed(InetAddress.getByName(a)))
        }
    }

    private fun policy(lan: Boolean) = AddressPolicy(object : AddressPolicy.Settings {
        override fun allowLan() = lan

        override fun isOwn(address: InetAddress) = address.hostAddress == "203.0.113.7"
    })

    @Test
    fun internet() = check(true, true, "1.1.1.1", "93.184.215.14", "172.15.0.1", "172.32.0.1", "100.63.0.1",
        "198.17.0.1", "223.255.255.255", "2606:4700:4700::1111")

    @Test
    fun lan() = check(false, true, "10.0.0.1", "172.16.0.1", "172.31.255.255", "192.168.1.1", "100.64.0.1",
        "198.18.55.2", "fd00::1", "fec0::1")

    @Test
    fun never() {
        check(false, false, "127.0.0.1", "127.1.2.3", "0.0.0.0", "0.1.2.3", "169.254.1.1", "224.0.0.1", "239.1.1.1",
            "240.0.0.1", "255.255.255.255", "::1", "::", "fe80::1", "ff02::1", "64:ff9b::7f00:1", "2002:7f00:1::",
            "203.0.113.7")
        // Java makes an IPv4 address of this one; nothing gets around the rules above
        check(false, false, "::ffff:127.0.0.1", "::127.0.0.1")
    }
}
