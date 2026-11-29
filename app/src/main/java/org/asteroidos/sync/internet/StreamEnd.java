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

/** The phone's end of a stream. Calls come from the thread of the {@link Mux}. */
interface StreamEnd {
    /** The watch's answer to a stream that was opened here */
    default void opened(int code) {
    }

    /** Bytes taken, -1 if the far end is gone */
    default int write(byte[] data, int off, int len) {
        return len;
    }

    /** Bytes, 0 for nothing now, -1 at the end, -2 if the far end is gone */
    default int read(byte[] out, int off, int len) {
        return -1;
    }

    /** The watch has finished and everything was written */
    default void fin() {
    }

    default void datagram(byte[] data) {
    }

    /** Last call, unless {@link MuxStream#reset} was called */
    default void closed(int code) {
    }
}
