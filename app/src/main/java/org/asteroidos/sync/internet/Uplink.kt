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

/** The phone's network, and what its owner allows */
public interface Uplink {
    interface Answer {
        /** null for none */
        void onAnswer(byte[] answer);
    }

    boolean isOnline();

    boolean isMetered();

    /** Bytes that may still go over a metered network */
    long remaining();

    void used(int bytes, boolean metered);

    /** The answer may come from any thread */
    void resolve(byte[] query, Answer answer);
}
