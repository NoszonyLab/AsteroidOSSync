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

import java.security.MessageDigest
import java.util.Base64

/** The public key of a host: its type and the key in base64 */
data class HostKey(val type: String, val key: String) {
    /** As ssh-keygen and the watch show it */
    val fingerprint: String
        get() = PREFIX + Base64.getEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(Base64.getDecoder().decode(key)))

    /** Whether the user has typed this one: the whole of it, or enough of its beginning that nobody can make another one for it */
    fun isTyped(text: String): Boolean {
        val typed = typed(text)
        return typed.length >= ENOUGH && fingerprint.removePrefix(PREFIX).startsWith(typed)
    }

    override fun toString() = "$type $key"

    companion object {
        const val PREFIX = "SHA256:"

        /** 72 bits */
        const val ENOUGH = 12

        fun typed(text: String) = text.filterNot { it.isWhitespace() }.removePrefix(PREFIX).trimEnd('=')

        /** Of one line: type, key and whatever comes after; null when it is none */
        fun of(line: String): HostKey? {
            val parts = line.trim().split(Regex("\\s+"))
            if (parts.size < 2 || !parts[0].matches(Regex("[a-z0-9@.-]{1,64}"))) return null
            val bytes = try {
                Base64.getDecoder().decode(parts[1])
            } catch (_: IllegalArgumentException) {
                return null
            }
            // The type is inside as well
            val length = parts[0].length
            if (bytes.size < 4 + length || bytes[3].toInt() != length || bytes.take(3).any { it.toInt() != 0 }) return null
            return if (String(bytes, 4, length, Charsets.US_ASCII) == parts[0]) HostKey(parts[0], parts[1]) else null
        }
    }
}
