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
package org.asteroidos.sync.watchmanager.protocol

/** A value of a characteristic in a connection that carries bytes */
class Packet(val service: Int, val channel: Int, val value: ByteArray) {
    fun bytes() = ByteArray(HEADER + value.size).also {
        it[0] = service.toByte()
        it[1] = channel.toByte()
        it[2] = value.size.toByte()
        it[3] = (value.size ushr 8).toByte()
        value.copyInto(it, HEADER)
    }

    companion object {
        const val HEADER = 4
        const val MAX = 512

        const val BRIDGE = 0
        const val SETTINGS = 1
        const val FILES = 2

        const val REQUEST = 1
        const val RESPONSE = 2
        const val DATA = 3

        fun isValid(service: Int, channel: Int, size: Int) =
            service in BRIDGE..FILES && channel in REQUEST..DATA && (channel != DATA || service == FILES) && size in 1..MAX
    }
}

class PacketException(message: String) : Exception(message)

/** Takes packets out of a stream; after an exception nothing can be read from it any more */
class PacketReader {
    private val header = ByteArray(Packet.HEADER)
    private var value: ByteArray? = null
    private var have = 0
    private var broken = false

    fun add(bytes: ByteArray, count: Int = bytes.size, take: (Packet) -> Unit) {
        if (broken) throw PacketException("broken")
        var at = 0
        while (at < count) {
            val into = value ?: header
            val n = minOf(into.size - have, count - at)
            bytes.copyInto(into, have, at, at + n)
            at += n
            have += n
            if (have < into.size) return
            have = 0
            val complete = value
            if (complete == null) {
                val size = byte(2) or (byte(3) shl 8)
                if (!Packet.isValid(byte(0), byte(1), size)) {
                    broken = true
                    throw PacketException("not a packet")
                }
                value = ByteArray(size)
            } else {
                value = null
                take(Packet(byte(0), byte(1), complete))
            }
        }
    }

    private fun byte(at: Int) = header[at].toInt() and 0xFF
}
