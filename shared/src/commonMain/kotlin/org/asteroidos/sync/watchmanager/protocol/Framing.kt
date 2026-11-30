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

/** A message of the watch manager; the body is CBOR that was not looked at yet */
class Message(val type: Int, val id: Int, val body: ByteArray) {
    /** The values to write, each at most [chunkSize] bytes */
    fun chunks(chunkSize: Int): List<ByteArray> {
        val whole = ByteArray(HEADER + body.size)
        whole[0] = body.size.toByte()
        whole[1] = (body.size ushr 8).toByte()
        whole[2] = type.toByte()
        whole[3] = id.toByte()
        whole[4] = (id ushr 8).toByte()
        body.copyInto(whole, HEADER)
        val room = chunkSize - 1
        return (whole.indices step room).mapIndexed { i, start ->
            val end = minOf(start + room, whole.size)
            ByteArray(1 + end - start).also {
                it[0] = ((if (i == 0) FIRST else 0) or (i and COUNT)).toByte()
                whole.copyInto(it, 1, start, end)
            }
        }
    }

    companion object {
        const val HEADER = 5
        const val FIRST = 0x80
        const val COUNT = 0x7F
        const val MAX_TO_WATCH = 4096
        const val MAX_TO_PHONE = 60000

        /** The largest value of a characteristic for an MTU */
        fun chunkSize(mtu: Int) = minOf(mtu - 3, 512)
    }
}

/** Puts messages together; whatever does not fit is dropped with the unfinished message */
class Assembler(private val limit: Int, private val clock: () -> Long) {
    private var body: ByteArray? = null
    private var have = 0
    private var type = 0
    private var id = 0
    private var expected = 0
    private var lastChunk = 0L

    fun reset() {
        body = null
    }

    /** The message that this chunk completes */
    fun add(chunk: ByteArray): Message? {
        if (body != null && clock() - lastChunk >= UNFINISHED_MS) reset()
        val control = if (chunk.isEmpty()) -1 else chunk[0].toInt() and 0xFF
        if (chunk.size < 2) return drop()
        var from = 1
        if (control and Message.FIRST != 0) {
            reset()
            if (control != Message.FIRST || chunk.size < 1 + Message.HEADER) return null
            val length = byte(chunk, 1) or (byte(chunk, 2) shl 8)
            if (length > limit) return null
            type = byte(chunk, 3)
            id = byte(chunk, 4) or (byte(chunk, 5) shl 8)
            body = ByteArray(length)
            have = 0
            expected = 0
            from += Message.HEADER
        } else if (control != expected) return drop()
        val into = body ?: return null
        if (chunk.size - from > into.size - have) return drop()
        chunk.copyInto(into, have, from)
        have += chunk.size - from
        expected = expected + 1 and Message.COUNT
        lastChunk = clock()
        if (have < into.size) return null
        reset()
        return Message(type, id, into)
    }

    private fun drop(): Message? {
        reset()
        return null
    }

    private fun byte(chunk: ByteArray, at: Int) = chunk[at].toInt() and 0xFF

    companion object {
        const val UNFINISHED_MS = 10_000L
    }
}
