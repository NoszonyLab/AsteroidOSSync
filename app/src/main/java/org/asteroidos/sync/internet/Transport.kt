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

import java.io.Closeable;
import java.io.IOException;

/** The channel to the watch. close() ends the other two, from any thread. */
public interface Transport extends Closeable {
    /** Bytes, -1 at the end */
    int read(byte[] buf) throws IOException;

    void write(byte[] data) throws IOException;

    /** Largest packet to write at once */
    int mtu();
}
