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
package org.asteroidos.sync.watchmanager.model

/** What somebody pastes or picks as a key for SSH. The watch looks itself; this is to say it at once, and to not send a private one. */
object PublicKey {
    enum class Problem { EMPTY, PRIVATE, BAD }

    const val MAX = 1024

    private val types = setOf("ssh-ed25519", "ssh-rsa", "ecdsa-sha2-nistp256", "ecdsa-sha2-nistp384", "ecdsa-sha2-nistp521")
    private val base64 = Regex("[A-Za-z0-9+/]+={0,2}")
    private val github = Regex("[A-Za-z0-9](?:[A-Za-z0-9]|-(?=[A-Za-z0-9])){0,38}")

    private fun lines(text: String) = text.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }

    private fun isKey(line: String): Boolean {
        val words = line.split(' ', '\t').filter { it.isNotEmpty() }
        return words.size >= 2 && words[0] in types && base64.matches(words[1]) && line.encodeToByteArray().size <= MAX && '\u0000' !in line
    }

    fun problem(text: String): Problem? {
        val lines = lines(text)
        return when {
            lines.isEmpty() -> Problem.EMPTY
            lines.size == 1 && isKey(lines[0]) -> null
            "PRIVATE KEY" in text -> Problem.PRIVATE
            else -> Problem.BAD
        }
    }

    /** The one line of the key, as it is sent */
    fun line(text: String): String? = if (problem(text) == null) lines(text).single() else null

    /** Those of a list that can be added */
    fun all(text: String): List<String> = lines(text).filter(::isKey)

    /** The base64 of a line */
    fun blob(line: String): String = line.split(' ', '\t').filter { it.isNotEmpty() }[1]

    fun isGithubName(name: String) = github.matches(name)
}
