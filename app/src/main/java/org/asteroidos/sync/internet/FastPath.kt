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

/** Where the watch can reach the phone with a second, faster connection */
public interface FastPath {
    interface Listener {
        /** From any thread. What was accepted can be somebody else. */
        void onAccepted(Transport transport);
    }

    /** Switched off by the user, or not possible here */
    boolean isAllowed();

    boolean isPowerSaving();

    /** Waits for connections until {@link #close}; false if that is not possible. It can be reached from then on. */
    boolean open(Listener listener);

    /** The RFCOMM channel it can be reached on, so that the watch need not look it up; 0 if not known */
    int channel();

    void close();
}
