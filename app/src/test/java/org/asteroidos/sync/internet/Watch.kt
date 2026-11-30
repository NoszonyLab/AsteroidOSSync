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

import org.junit.Assert.assertEquals
import java.io.ByteArrayOutputStream

/** Records as the watch writes them, frames as it reads them */
internal class Watch {
    /** The type is negative for what is for the session */
    class Frame(val type: Int, val id: Int, val data: ByteArray)

    private val frames = ByteArrayOutputStream()
    private val input = ByteArrayOutputStream()
    private var seq = 0
    private var rxSeq = 0

    /** All that has come, of all streams */
    val data = ByteArrayOutputStream()

    /** Records may come twice */
    var again = false

    val isEmpty: Boolean
        get() = size == 0

    val size: Int
        get() = frames.size()

    fun frame(type: Int, id: Int, vararg data: Byte) = apply {
        frames.write(type)
        frames.write(id shr 8)
        frames.write(id)
        frames.write(data.size shr 8)
        frames.write(data.size)
        frames.write(data, 0, data.size)
    }

    fun hello(window: Int, streams: Int): Watch {
        val p = ByteArray(7)
        p[0] = VERSION.toByte()
        p.put32(1, window)
        p.put16(5, streams)
        return frame(HELLO, 0, *p)
    }

    fun window(id: Int, n: Int): Watch = frame(WINDOW, id, *ByteArray(4).apply { put32(0, n) })

    fun open(kind: Int, id: Int, port: Int, vararg address: Int): Watch {
        val p = ByteArray(4 + address.size)
        p[0] = kind.toByte()
        p.put16(1, port)
        p[3] = address.size.toByte()
        for (i in address.indices) p[4 + i] = address[i].toByte()
        return frame(OPEN, id, *p)
    }

    fun openTest(kind: Int, id: Int, bytes: Int): Watch {
        val p = ByteArray(5)
        p[0] = kind.toByte()
        p.put32(1, bytes)
        return frame(OPEN, id, *p)
    }

    /** A record for the session itself; confirms everything so far */
    fun control(type: Int, vararg data: Byte): ByteArray {
        val r = ByteArray(5 + data.size)
        r.put16(0, RECORD_CONTROL or (1 + data.size))
        r.put16(2, rxSeq)
        r[4] = type.toByte()
        data.copyInto(r, 5)
        return r
    }

    /** One record with the frames so far */
    fun record(): ByteArray {
        val f = frames.toByteArray()
        val r = ByteArray(4 + f.size)
        frames.reset()
        r.put16(0, f.size)
        r.put16(2, seq++)
        f.copyInto(r, 4)
        return r
    }

    /** The frames of the records that are complete */
    fun read(data: ByteArray): List<Frame> {
        val out = ArrayList<Frame>()
        input.write(data, 0, data.size)
        val p = input.toByteArray()
        var at = 0
        while (p.size - at >= 4 && p.size - at >= 4 + (p.get16(at) and RECORD_CONTROL.inv())) {
            val end = at + 4 + (p.get16(at) and RECORD_CONTROL.inv())
            if ((p.get16(at) and RECORD_CONTROL) != 0) {
                out.add(Frame(-p[at + 4], 0, p.copyOfRange(at + 5, end)))
                at = end
                continue
            }
            if (p.get16(at + 2) != (rxSeq and 0xffff) && again) {
                at = end
                continue
            }
            assertEquals(rxSeq++ and 0xffff, p.get16(at + 2))
            at += 4
            while (at < end) {
                val f = Frame(p[at].toInt(), p.get16(at + 1), p.copyOfRange(at + 5, at + 5 + p.get16(at + 3)))
                at += 5 + f.data.size
                out.add(f)
                if (f.type == DATA) this.data.write(f.data, 0, f.data.size)
            }
            assertEquals(end, at)
        }
        input.reset()
        input.write(p, at, p.size - at)
        return out
    }
}
