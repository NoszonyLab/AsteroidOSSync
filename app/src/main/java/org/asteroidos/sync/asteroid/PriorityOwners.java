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

package org.asteroidos.sync.asteroid;

import java.util.HashSet;
import java.util.Set;

/** The short connection interval, for as long as anybody wants it */
public class PriorityOwners {
    public interface Connection {
        void requestHighPriority(boolean high);
    }

    private static final Object NOBODY = new Object();

    private final Connection mConnection;
    private final Set<Object> mOwners = new HashSet<>();

    public PriorityOwners(Connection connection) {
        mConnection = connection;
    }

    /** For those that do not say who they are */
    public void request(boolean high) {
        request(NOBODY, high);
    }

    /** Asks the connection every time, as it can have been refused; only others that still want it keep it */
    public void request(Object owner, boolean high) {
        if (high)
            mOwners.add(owner);
        else
            mOwners.remove(owner);
        if (high || mOwners.isEmpty())
            mConnection.requestHighPriority(high);
    }

    /** The connection is gone, and the priority with it */
    public void clear() {
        mOwners.clear();
    }
}
