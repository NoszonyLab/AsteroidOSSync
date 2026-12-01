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

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.nio.file.Files

class MemorySecrets : SecretStore {
    val all = HashMap<String, ByteArray>()
    var locked = false
    private fun check() {
        if (locked) throw IOException("locked")
    }

    override fun load(id: String): ByteArray? {
        check()
        return all[id]
    }

    override fun save(id: String, secret: ByteArray) {
        check()
        all[id] = secret
    }

    override fun remove(id: String) {
        check()
        all.remove(id)
    }
}

class KeysTest {
    private val secrets = MemorySecrets()
    private val programs = SystemPrograms()
    private val keys = Keys(programs, secrets)

    @Test
    fun aKeyIsMadeOnceAndIsTheOneOfTheAgent() {
        val public = keys.public("a", "me@here", true)
        assertTrue(public, Regex("ssh-ed25519 [A-Za-z0-9+/=]+ me@here").matches(public))
        assertEquals(public, keys.public("a", "me@here", true))
        assertNotEquals(public.split(' ')[1], keys.public("b", "me@here", true).split(' ')[1])
        val socket = keys.agent("a").use { agent ->
            val listed = programs.run("ssh-add", "-L", environment = mapOf("SSH_AUTH_SOCK" to agent.socket.toString()))
            assertEquals(listOf(public.split(' ')[1]), listed.text.trim().lines().map { it.split(' ')[1] })
            assertEquals("rwx------", java.nio.file.attribute.PosixFilePermissions.toString(Files.getPosixFilePermissions(agent.socket.parent)))
            agent.socket
        }
        assertFalse(Files.exists(socket.parent))
        assertEquals(public, keys.public("a", "me@here", false))
        keys.forget("a")
        // A locked keyring can look like this; nothing takes the place of the key by itself
        assertThrows(Keys.NoKeyException::class.java) { keys.public("a", "x", false) }
        assertTrue("a" !in secrets.all)
        assertThrows(IOException::class.java) { keys.agent("a") }
    }

    @Test
    fun withoutAKeyringThereIsNoKey() {
        secrets.locked = true
        assertThrows(IOException::class.java) { keys.public("a", "x", true) }
        assertThrows(IOException::class.java) { keys.agent("a") }
    }

    @Test
    fun theKeyringGetsTheSecretOnItsInput() {
        val kept = HashMap<List<String>, ByteArray>()
        val asked = mutableListOf<List<String>>()
        val keyring = Keyring { command, input, _ ->
            asked += command
            val attributes = command.dropWhile { it != "application" }
            when (command[1]) {
                "store" -> Outcome(0, ByteArray(0), "").also { kept[attributes] = input }
                "lookup" -> kept[attributes]?.let { Outcome(0, it, "") } ?: Outcome(1, ByteArray(0), "")
                else -> Outcome(0, ByteArray(0), "").also { kept.remove(attributes) }
            }
        }
        val secret = "-----BEGIN\nsecret\n".toByteArray()
        assertNull(keyring.load("a"))
        keyring.save("a", secret)
        assertArrayEquals(secret, keyring.load("a"))
        assertNull(keyring.load("b"))
        keyring.remove("a")
        assertNull(keyring.load("a"))
        assertTrue(asked.flatten().none { "secret" in it && it != "secret-tool" })
        assertThrows(IOException::class.java) { Keyring { _, _, _ -> Outcome(1, ByteArray(0), "Cannot autolaunch D-Bus") }.load("a") }
        assertThrows(IOException::class.java) { Keyring { command, _, _ -> Outcome(if (command[1] == "store") 0 else 1, ByteArray(0), "") }.save("a", secret) }
    }
}
