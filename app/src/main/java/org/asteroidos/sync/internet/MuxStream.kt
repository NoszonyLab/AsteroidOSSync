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

import java.util.ArrayDeque

/** A stream of the [Mux] */
internal class MuxStream(
    private val mux: Mux,
    @JvmField val id: Int,
    @JvmField val kind: Int,
    @JvmField var txWindow: Int,
) {
    private object NoEnd : StreamEnd

    @JvmField var end: StreamEnd = NoEnd

    var open = false
    @JvmField var answered = false
    @JvmField var live = true
    var ready = false
    var txFin = false
    var rxFin = false
    var finTold = false
    var rxWindow = WINDOW_SIZE

    /** What the far end has not taken yet; never more than a window */
    val waiting = ArrayDeque<ByteArray>()
    var waitingOff = 0
    var waitingBytes = 0

    fun wantsRead(): Boolean = live && open && !txFin && !ready && txWindow > 0

    fun wantsWrite(): Boolean = !waiting.isEmpty()

    /** Accepts a stream that the watch has opened */
    fun accept() {
        if (!live || answered) return
        answered = true
        open = true
        mux.control(OPEN_OK, id)
    }

    fun refuse(code: Int) {
        if (!live || answered) return
        answered = true
        mux.control(OPEN_FAIL, id, code.toByte())
        mux.drop(this)
    }

    /** [StreamEnd.read] has something to say */
    fun readable() {
        ready = true
    }

    fun writable() = mux.flush(this)

    fun datagram(data: ByteArray, len: Int): Boolean =
        live && open && len <= MAX_DGRAM && mux.bulk(DGRAM, id, data, len)

    fun reset(code: Int) {
        if (!live) return
        mux.control(RESET, id, code.toByte())
        mux.drop(this)
    }
}
