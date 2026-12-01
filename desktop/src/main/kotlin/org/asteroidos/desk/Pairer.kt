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

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID

/**
 * The first contact. What answers at the address is not shown to the user: they type what the watch or the
 * phone shows, and only that one is taken.
 */
class Pairer(
    private val programs: Programs,
    private val keys: Keys,
    private val pairings: Pairings,
    private val reach: Reach = Reach(),
    private val comment: String = "${System.getProperty("user.name")}@${hostName() ?: "computer"}",
) {
    private var id: String = UUID.randomUUID().toString()
    private var again = false

    /** The same key for the same watch when it is paired again */
    fun again(pairing: Pairing) {
        id = pairing.id
        again = true
    }

    /** The public key of this computer. That of a pairing is only made anew when the user wants it. @throws Keys.NoKeyException */
    suspend fun key(new: Boolean = false): String {
        val of = id
        val make = new || !again
        return withContext(Dispatchers.IO) { keys.public(of, cleaned(comment), make) }
    }

    /** What answers there. @throws TroubleException when nothing does */
    suspend fun scan(address: Address): HostKey = withContext(Dispatchers.IO) {
        reach.check(address)
        try {
            Ssh.scan(programs, address)
        } catch (e: TroubleException) {
            throw e
        } catch (e: IOException) {
            throw TroubleException(Trouble.BROKEN, e.message)
        }
    }

    /** Null when what was typed is not the key of what answered */
    suspend fun pair(address: Address, answered: HostKey, typed: String): Pairing? {
        if (!answered.isTyped(typed)) return null
        val pairing = Pairing(id, address, answered)
        withContext(Dispatchers.IO) { pairings.save(pairing) }
        return pairing
    }

    suspend fun forget(pairing: Pairing) {
        id = UUID.randomUUID().toString()
        again = false
        withContext(Dispatchers.IO) {
            // The keyring may not be there; the watch forgets the key when the user removes it there
            for (forget in listOf(pairings::forget, { keys.forget(pairing.id) })) try {
                forget()
            } catch (_: IOException) {
            }
        }
    }

    private fun cleaned(text: String) = text.filter { it.isLetterOrDigit() && it.code < 128 || it in "@._-" }.take(64).ifEmpty { "computer" }
}

private fun hostName() = try {
    Files.readString(Path.of("/proc/sys/kernel/hostname")).trim().ifEmpty { null }
} catch (_: IOException) {
    null
}
