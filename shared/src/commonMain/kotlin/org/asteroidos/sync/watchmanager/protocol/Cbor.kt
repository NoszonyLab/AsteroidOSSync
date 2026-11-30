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

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

class CborException(message: String) : Exception(message)

/**
 * The part of CBOR that the watch manager uses. Values are Long, ByteArray, String, List, Map with
 * String keys, Boolean and null; Int is written too.
 */
object Cbor {
    private const val MAX_DEPTH = 8

    fun encode(map: Map<String, Any?>): ByteArray = ByteArrayOutputStream().also { write(it, map, 1) }.toByteArray()

    fun decode(data: ByteArray): Map<String, Any?> {
        val reader = Reader(data)
        if (reader.peekMajor() != 5) throw CborException("not a map")
        @Suppress("UNCHECKED_CAST")
        val map = reader.value(0) as Map<String, Any?>
        if (!reader.atEnd()) throw CborException("bytes after the map")
        return map
    }

    private fun write(out: ByteArrayOutputStream, value: Any?, depth: Int) {
        when (value) {
            null -> out.write(0xF6)
            true -> out.write(0xF5)
            false -> out.write(0xF4)
            is Int -> write(out, value.toLong(), depth)
            is Long -> if (value >= 0) head(out, 0, value) else head(out, 1, -1 - value)
            is ByteArray -> {
                head(out, 2, value.size.toLong())
                out.write(value, 0, value.size)
            }
            is String -> text(out, value)
            is List<*> -> {
                if (depth > MAX_DEPTH) throw CborException("too deep")
                head(out, 4, value.size.toLong())
                value.forEach { write(out, it, depth + 1) }
            }
            is Map<*, *> -> {
                if (depth > MAX_DEPTH) throw CborException("too deep")
                head(out, 5, value.size.toLong())
                value.forEach { (key, item) ->
                    text(out, key as? String ?: throw CborException("key is not text"))
                    write(out, item, depth + 1)
                }
            }
            else -> throw CborException("no CBOR for " + value.javaClass.simpleName)
        }
    }

    private fun text(out: ByteArrayOutputStream, value: String) {
        if (value.indexOf('\u0000') >= 0) throw CborException("NUL in text")
        val buffer = try {
            Charsets.UTF_8.newEncoder().encode(java.nio.CharBuffer.wrap(value))
        } catch (_: CharacterCodingException) {
            throw CborException("not Unicode")
        }
        head(out, 3, buffer.remaining().toLong())
        out.write(buffer.array(), buffer.position(), buffer.remaining())
    }

    private fun head(out: ByteArrayOutputStream, major: Int, value: Long) {
        val (info, size) = when {
            value < 24 -> value.toInt() to 0
            value < 1L shl 8 -> 24 to 1
            value < 1L shl 16 -> 25 to 2
            value < 1L shl 32 -> 26 to 4
            else -> 27 to 8
        }
        out.write(major shl 5 or info)
        for (i in size - 1 downTo 0) out.write((value ushr 8 * i).toInt() and 0xFF)
    }

    private class Reader(private val data: ByteArray) {
        private var at = 0

        fun atEnd() = at == data.size

        fun peekMajor(): Int = if (atEnd()) -1 else data[at].toInt() and 0xFF ushr 5

        private fun byte(): Int {
            if (atEnd()) throw CborException("torn")
            return data[at++].toInt() and 0xFF
        }

        /** The argument of a head; what does not fit in 63 bits is refused */
        private fun argument(info: Int): Long {
            if (info < 24) return info.toLong()
            if (info > 27) throw CborException("indefinite or reserved length")
            var value = 0L
            repeat(1 shl info - 24) { value = value shl 8 or byte().toLong() }
            if (value < 0) throw CborException("too large")
            return value
        }

        /** A count of things that take at least [least] bytes each */
        private fun count(info: Int, least: Int): Int {
            val count = argument(info)
            if (count > (data.size - at) / least) throw CborException("longer than the body")
            return count.toInt()
        }

        private fun text(info: Int): String {
            val size = count(info, 1)
            val text = try {
                Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(data, at, size)).toString()
            } catch (_: CharacterCodingException) {
                throw CborException("bad UTF-8")
            }
            if (text.indexOf('\u0000') >= 0) throw CborException("NUL in text")
            at += size
            return text
        }

        fun value(depth: Int): Any? {
            val first = byte()
            val info = first and 0x1F
            when (first ushr 5) {
                0 -> return argument(info)
                1 -> return -1 - argument(info)
                2 -> {
                    val size = count(info, 1)
                    at += size
                    return data.copyOfRange(at - size, at)
                }
                3 -> return text(info)
                4 -> {
                    if (depth >= MAX_DEPTH) throw CborException("too deep")
                    val count = count(info, 1)
                    return ArrayList<Any?>().apply { repeat(count) { add(value(depth + 1)) } }
                }
                5 -> {
                    if (depth >= MAX_DEPTH) throw CborException("too deep")
                    val count = count(info, 2)
                    val map = LinkedHashMap<String, Any?>()
                    repeat(count) {
                        val head = byte()
                        if (head ushr 5 != 3) throw CborException("key is not text")
                        val key = text(head and 0x1F)
                        if (map.containsKey(key)) throw CborException("same key twice")
                        map[key] = value(depth + 1)
                    }
                    return map
                }
                7 -> return when (info) {
                    20 -> false
                    21 -> true
                    22 -> null
                    else -> throw CborException("float or simple value")
                }
                else -> throw CborException("tag")
            }
        }
    }
}
