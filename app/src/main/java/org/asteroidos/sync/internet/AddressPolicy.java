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

package org.asteroidos.sync.internet;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;

/** Where the watch may connect to through the phone */
public class AddressPolicy {
    public interface Settings {
        boolean allowLan();

        /** One of the phone's own addresses */
        boolean isOwn(InetAddress address);
    }

    private final Settings mSettings;

    public AddressPolicy(Settings settings) {
        mSettings = settings;
    }

    public boolean isAllowed(InetAddress a) {
        byte[] b = a.getAddress();
        int x = b[0] & 255;
        int y = b[1] & 255;
        if (a.isAnyLocalAddress() || a.isLoopbackAddress() || a.isMulticastAddress() || a.isLinkLocalAddress())
            return false;
        boolean lan;
        if (a instanceof Inet4Address) {
            if (x == 0 || x >= 224) return false;
            lan = x == 10 || (x == 172 && y >= 16 && y < 32) || (x == 192 && y == 168)
                    || (x == 100 && y >= 64 && y < 128) || (x == 198 && (y == 18 || y == 19));
        } else if (a instanceof Inet6Address) {
            // forms that carry an IPv4 address: ::/80, 64:ff9b::/32, 2002::/16
            boolean zero = true;
            for (int i = 0; i < 10; i++) zero &= b[i] == 0;
            if (zero || (x == 0 && y == 0x64) || (x == 0x20 && y == 2)) return false;
            lan = (x & 0xfe) == 0xfc || a.isSiteLocalAddress();
        } else {
            return false;
        }
        return !mSettings.isOwn(a) && (!lan || mSettings.allowLan());
    }
}
