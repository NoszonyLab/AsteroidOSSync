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

import android.bluetooth.BluetoothSocket

/** A connected socket to the watch: an L2CAP channel or RFCOMM */
class BluetoothTransport(private val socket: BluetoothSocket) : Transport {
    private val input = socket.inputStream
    private val output = socket.outputStream

    override fun read(buf: ByteArray): Int = input.read(buf)

    override fun write(data: ByteArray) = output.write(data)

    override fun mtu(): Int = socket.maxTransmitPacketSize

    override fun close() = socket.close()
}
