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

/** Numbers of the protocol spoken with phone-linkd on the watch */
final class Protocol {
    static final int HELLO = 1;
    static final int OPEN = 2;
    static final int OPEN_OK = 3;
    static final int OPEN_FAIL = 4;
    static final int DATA = 5;
    static final int WINDOW = 6;
    static final int FIN = 7;
    static final int RESET = 8;
    static final int DGRAM = 9;
    static final int DNS = 10;
    static final int DNS_REPLY = 11;
    static final int POLICY = 12;
    static final int PING = 13;
    static final int PONG = 14;
    static final int CLOSE = 15;
    /** Unknown frames from here on are skipped */
    static final int FIRST_OPTIONAL = 0x80;

    static final int VERSION = 1;
    static final int STREAMS = 32;
    static final int WINDOW_SIZE = 16384;
    /** While the fast path is in use */
    static final int WINDOW_FAST = 65536;
    static final int FEATURE_FAST = 1;
    /** Confirms the last records of the fast path as well, soon */
    static final int FEATURE_ACKS = 2;
    static final int MAX_DATA = 1024;
    static final int MAX_DGRAM = 1472;
    static final int FRAME_HEADER = 5;

    static final int RECORD_HEADER = 4;
    static final int RECORD_MAX = 2044;
    static final int RECORD_SEND = FRAME_HEADER + MAX_DGRAM;

    /** Set in the length: a record without a number, for the session itself */
    static final int RECORD_CONTROL = 0x8000;
    static final int CONTROL_ACK = 1;
    static final int CONTROL_REQUEST = 2;
    static final int CONTROL_OFFER = 3;
    static final int CONTROL_REFUSE = 4;
    static final int CONTROL_HELLO = 5;
    static final int CONTROL_READY = 6;
    static final int CONTROL_CANCEL = 7;
    static final int CONTROL_RESUME = 8;
    static final int TOKEN = 16;
    static final int REFUSE_OFF = 1;
    static final int REFUSE_POWER_SAVING = 2;

    static final int KIND_TCP = 1;
    static final int KIND_UDP = 2;
    static final int KIND_SOURCE = 3;
    static final int KIND_SINK = 4;

    static final int OK = 0;
    static final int REFUSED = 1;
    static final int UNREACHABLE = 2;
    static final int TIMEOUT = 3;
    static final int DENIED = 4;
    static final int QUOTA = 5;
    static final int LIMIT = 6;
    static final int ABORT = 7;
    static final int LINK = 8;

    static final int POLICY_ONLINE = 1;
    static final int POLICY_METERED = 2;

    private Protocol() {
    }

    static int get16(byte[] p, int at) {
        return (p[at] & 255) << 8 | (p[at + 1] & 255);
    }

    static int get32(byte[] p, int at) {
        return get16(p, at) << 16 | get16(p, at + 2);
    }

    static void put16(byte[] p, int at, int v) {
        p[at] = (byte) (v >> 8);
        p[at + 1] = (byte) v;
    }

    static void put32(byte[] p, int at, int v) {
        put16(p, at, v >> 16);
        put16(p, at + 2, v);
    }
}
