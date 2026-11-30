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

@file:JvmName("Protocol")

package org.asteroidos.sync.internet

// Numbers of the protocol spoken with phone-linkd on the watch

internal const val HELLO = 1
internal const val OPEN = 2
internal const val OPEN_OK = 3
internal const val OPEN_FAIL = 4
internal const val DATA = 5
internal const val WINDOW = 6
internal const val FIN = 7
internal const val RESET = 8
internal const val DGRAM = 9
internal const val DNS = 10
internal const val DNS_REPLY = 11
internal const val POLICY = 12
internal const val PING = 13
internal const val PONG = 14
internal const val CLOSE = 15

/** Unknown frames from here on are skipped */
internal const val FIRST_OPTIONAL = 0x80

internal const val VERSION = 1
internal const val STREAMS = 32
internal const val WINDOW_SIZE = 16384

/** While the fast path is in use */
internal const val WINDOW_FAST = 65536
internal const val FEATURE_FAST = 1

/** Confirms the last records of the fast path as well, soon */
internal const val FEATURE_ACKS = 2
internal const val MAX_DATA = 1024
internal const val MAX_DGRAM = 1472
internal const val FRAME_HEADER = 5

internal const val RECORD_HEADER = 4
internal const val RECORD_MAX = 2044
internal const val RECORD_SEND = FRAME_HEADER + MAX_DGRAM

/** Set in the length: a record without a number, for the session itself */
internal const val RECORD_CONTROL = 0x8000
internal const val CONTROL_ACK = 1
internal const val CONTROL_REQUEST = 2
internal const val CONTROL_OFFER = 3
internal const val CONTROL_REFUSE = 4
internal const val CONTROL_HELLO = 5
internal const val CONTROL_READY = 6
internal const val CONTROL_CANCEL = 7
internal const val CONTROL_RESUME = 8
internal const val TOKEN = 16
internal const val REFUSE_OFF = 1
internal const val REFUSE_POWER_SAVING = 2

internal const val KIND_TCP = 1
internal const val KIND_UDP = 2
internal const val KIND_SOURCE = 3
internal const val KIND_SINK = 4

internal const val OK = 0
internal const val REFUSED = 1
internal const val UNREACHABLE = 2
internal const val TIMEOUT = 3
internal const val DENIED = 4
internal const val QUOTA = 5
internal const val LIMIT = 6
internal const val ABORT = 7
internal const val LINK = 8

internal const val POLICY_ONLINE = 1
internal const val POLICY_METERED = 2

internal fun ByteArray.get16(at: Int): Int = ((this[at].toInt() and 255) shl 8) or (this[at + 1].toInt() and 255)

internal fun ByteArray.get32(at: Int): Int = (get16(at) shl 16) or get16(at + 2)

internal fun ByteArray.put16(at: Int, v: Int) {
    this[at] = (v shr 8).toByte()
    this[at + 1] = v.toByte()
}

internal fun ByteArray.put32(at: Int, v: Int) {
    put16(at, v shr 16)
    put16(at + 2, v)
}
