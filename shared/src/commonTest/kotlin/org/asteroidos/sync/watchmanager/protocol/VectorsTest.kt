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

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** Against the test vectors of the protocol */
class VectorsTest {
    private val vectors = javaClass.getResourceAsStream("/watchmanager/vectors.json")!!.reader()
        .use { JsonParser.parseReader(it).asJsonObject }

    private fun each(name: String, block: (JsonObject) -> Unit) {
        val entries = vectors.getAsJsonArray(name)
        assertTrue(entries.size() > 0)
        entries.forEach { entry ->
            try {
                block(entry.asJsonObject)
            } catch (e: Throwable) {
                throw AssertionError(name + ": " + entry.asJsonObject["name"], e)
            }
        }
    }

    private fun JsonObject.hex(name: String) = get(name).asString.unhex()

    /** Lists of bytes and numbers compare by content */
    private fun plain(value: Any?): Any? = when (value) {
        is ByteArray -> "hex:" + value.hex()
        is Int -> value.toLong()
        is List<*> -> value.map(::plain)
        is Map<*, *> -> value.mapValues { plain(it.value) }
        else -> value
    }

    private fun value(json: JsonElement): Any? = when {
        json.isJsonNull -> null
        json.isJsonArray -> json.asJsonArray.map(::value)
        json.isJsonObject -> json.asJsonObject["\$hex"]?.asString?.unhex()
            ?: json.asJsonObject.entrySet().associate { it.key to value(it.value) }
        json.asJsonPrimitive.isBoolean -> json.asBoolean
        json.asJsonPrimitive.isString -> json.asString
        else -> json.asBigInteger.longValueExact()
    }

    @Test
    fun messages() = each("messages") { vector ->
        @Suppress("UNCHECKED_CAST")
        val body = value(vector["body"]) as Map<String, Any?>
        val message = vector.hex("message")
        val cbor = message.copyOfRange(Message.HEADER, message.size)
        assertArrayEquals(cbor, Cbor.encode(body))
        assertEquals(plain(body), plain(Cbor.decode(cbor)))

        val chunks = vector.getAsJsonArray("chunks").map { it.asString.unhex() }
        val written = Message(vector["type"].asInt, vector["id"].asInt, cbor).chunks(Message.chunkSize(vector["mtu"].asInt))
        assertEquals(chunks.map { it.hex() }, written.map { it.hex() })

        val assembler = Assembler(Message.MAX_TO_PHONE) { 0 }
        val read = chunks.mapNotNull(assembler::add).single()
        assertEquals(vector["type"].asInt, read.type)
        assertEquals(vector["id"].asInt, read.id)
        assertArrayEquals(cbor, read.body)
    }

    @Test
    fun goodBodies() = each("bodies_ok") { assertEquals(plain(value(it["body"])), plain(Cbor.decode(it.hex("cbor")))) }

    @Test
    fun badBodies() = each("bodies_bad") { assertThrows(CborException::class.java) { Cbor.decode(it.hex("cbor")) } }

    @Test
    fun streams() = each("streams") { vector ->
        val assembler = Assembler(vector["limit"].asInt) { 0 }
        // The watch drops messages of id 0, and they are events for the phone
        val read = vector.getAsJsonArray("chunks").mapNotNull { assembler.add(it.asString.unhex()) }.filter { it.id != 0 }
        assertEquals(
            vector.getAsJsonArray("messages").map { it.asJsonObject }.map { Triple(it["type"].asInt, it["id"].asInt, it["body"].asString) },
            read.map { Triple(it.type, it.id, it.body.hex()) },
        )
    }

    @Test
    fun packets() = each("packets") { vector ->
        val bytes = vector.hex("bytes")
        val wanted = vector.getAsJsonArray("packets").map { it.asJsonObject }
            .map { Triple(it["service"].asInt, it["channel"].asInt, it["value"].asString) }
        // In pieces of every length
        for (piece in 1..maxOf(1, bytes.size)) {
            val reader = PacketReader()
            val read = mutableListOf<Packet>()
            var refused = false
            try {
                for (at in bytes.indices step piece) {
                    val part = bytes.copyOfRange(at, minOf(at + piece, bytes.size))
                    reader.add(part) { read += it }
                }
            } catch (_: PacketException) {
                refused = true
                assertThrows(PacketException::class.java) { reader.add(byteArrayOf(1, 1, 1, 0, 97)) {} }
            }
            assertEquals(vector["refused"].asBoolean, refused)
            assertEquals(wanted, read.map { Triple(it.service, it.channel, it.value.hex()) })
        }
        wanted.forEach { (service, channel, value) ->
            val written = Packet(service, channel, value.unhex()).bytes()
            PacketReader().add(written) { assertArrayEquals(written, it.bytes()) }
        }
    }

    @Test
    fun anythingElseIsRefusedWithoutMore() {
        val random = Random(1)
        val bodies = vectors.getAsJsonArray("messages").map { it.asJsonObject.hex("message") }.map { it.copyOfRange(Message.HEADER, it.size) }
        repeat(20_000) {
            val body = bodies.random(random).copyOf()
            if (body.isNotEmpty()) repeat(random.nextInt(1, 4)) { body[random.nextInt(body.size)] = random.nextInt().toByte() }
            try {
                val decoded = Cbor.decode(body)
                assertEquals(plain(decoded), plain(Cbor.decode(Cbor.encode(decoded))))
                runCatching { Schema.of(decoded) }.exceptionOrNull()?.let { assertTrue(it.toString(), it is BadReplyException) }
            } catch (_: CborException) {
            }
            val assembler = Assembler(Message.MAX_TO_PHONE) { 0 }
            repeat(5) { assembler.add(random.nextBytes(random.nextInt(0, 20))) }
        }
    }

    @Test
    fun anUnfinishedMessageIsForgotten() {
        var now = 0L
        val assembler = Assembler(Message.MAX_TO_PHONE) { now }
        val chunks = Message(Type.CHANGED, 0, ByteArray(30)).chunks(20)
        assertEquals(null, assembler.add(chunks[0]))
        now = Assembler.UNFINISHED_MS
        assertEquals(null, assembler.add(chunks[1]))
        assertEquals(30, chunks.mapNotNull(assembler::add).single().body.size)
    }
}

fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

fun String.unhex() = chunked(2).map { it.toInt(16).toByte() }.toByteArray()
