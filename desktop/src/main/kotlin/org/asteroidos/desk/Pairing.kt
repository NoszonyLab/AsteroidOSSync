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
package org.asteroidos.desk

import org.asteroidos.sync.watchmanager.protocol.Cbor
import org.asteroidos.sync.watchmanager.protocol.CborException
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.attribute.PosixFilePermissions

/** Where the watch is */
data class Address(val host: String, val port: Int = SSH_PORT) {
    override fun toString() = when {
        port == SSH_PORT -> host
        ':' in host -> "[$host]:$port"
        else -> "$host:$port"
    }

    companion object {
        const val SSH_PORT = 22

        // Goes to ssh as an argument
        private val HOST = Regex("[A-Za-z0-9]([A-Za-z0-9._-]{0,251}[A-Za-z0-9])?")
        private val IPV6 = Regex("[0-9A-Fa-f:.]{2,45}(%[A-Za-z0-9._-]{1,15})?")

        /** Null when it cannot be one */
        fun of(text: String): Address? {
            val typed = text.trim()
            val bracketed = Regex("\\[(.+)](?::(\\d{1,5}))?").matchEntire(typed)
            val (host, port) = when {
                bracketed != null -> bracketed.groupValues[1] to bracketed.groupValues[2]
                typed.count { it == ':' } == 1 -> typed.substringBefore(':') to typed.substringAfter(':').ifEmpty { return null }
                else -> typed to ""
            }
            val number = if (port.isEmpty()) SSH_PORT else port.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
            val valid = if (':' in host) IPV6.matches(host) && host.first() != '.' else bracketed == null && HOST.matches(host)
            return if (valid) Address(host, number) else null
        }
    }
}

/** A watch this computer may talk to. [id] is the name of its key and of its host key. */
data class Pairing(val id: String, val address: Address, val hostKey: HostKey)

/** What is known of the watch, in a directory of the app */
class Pairings(private val directory: Path) {
    private val file = directory.resolve("watch")

    fun load(): Pairing? = try {
        val all = Cbor.decode(Files.readAllBytes(file))
        val id = all["id"] as? String
        val host = all["host"] as? String
        val port = all["port"] as? Long
        val key = (all["key"] as? String)?.let { HostKey.of(it) }
        val address = if (host == null || port == null) null else Address.of(Address(host, port.toInt()).toString())
        if (id == null || !ID.matches(id) || address == null || key == null) null else Pairing(id, address, key)
    } catch (_: IOException) {
        null
    } catch (_: CborException) {
        null
    }

    @Throws(IOException::class)
    fun save(pairing: Pairing) {
        val body = Cbor.encode(mapOf("id" to pairing.id, "host" to pairing.address.host, "port" to pairing.address.port, "key" to pairing.hostKey.toString()))
        writePrivate(file, body)
    }

    @Throws(IOException::class)
    fun forget() {
        Files.deleteIfExists(file)
    }

    private companion object {
        val ID = Regex("[0-9a-f-]{36}")
    }
}

private val OWNER_ONLY = PosixFilePermissions.fromString("rw-------")

/** In one step, and readable for the user only */
@Throws(IOException::class)
fun writePrivate(file: Path, content: ByteArray) {
    Files.createDirectories(file.parent)
    val part = Files.createTempFile(file.parent, ".", ".part", PosixFilePermissions.asFileAttribute(OWNER_ONLY))
    try {
        Files.write(part, content)
        Files.move(part, file, ATOMIC_MOVE, REPLACE_EXISTING)
    } finally {
        Files.deleteIfExists(part)
    }
}
