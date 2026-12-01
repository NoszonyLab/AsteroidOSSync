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

import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions

class PairingTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun addresses() {
        for ((typed, host, port) in listOf(
            Triple("watch", "watch", 22), Triple(" watch.lan ", "watch.lan", 22), Triple("192.0.2.1:2222", "192.0.2.1", 2222), Triple("2001:db8::1", "2001:db8::1", 22),
            Triple("[2001:db8::1]:2222", "2001:db8::1", 2222), Triple("[fe80::1%wlan0]", "fe80::1%wlan0", 22),
        )) {
            assertEquals(typed, Address(host, port), Address.of(typed))
            assertEquals(Address(host, port), Address.of(Address(host, port).toString()))
        }
        for (typed in listOf(
            "", " ", "-oProxyCommand=id", "a b", "a;b", "watch:", "watch:0", "watch:65536", "watch:x", "[watch]", "[::1", "a/b", "user@watch", "\$(id)", "a\nb", ".watch", "watch-", "::1%a b",
        )) assertNull(typed, Address.of(typed))
    }

    @Test
    fun itIsKept() {
        val directory = folder.root.toPath().resolve("new")
        val pairings = Pairings(directory)
        assertNull(pairings.load())
        val pairing = Pairing("00000000-0000-0000-0000-00000000000a", Address("watch.lan", 2222), HostKey.of(KEY)!!)
        pairings.save(pairing)
        assertEquals(pairing, pairings.load())
        val file = directory.resolve("watch")
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file)))
        assertEquals(1, Files.list(directory).use { it.count() })
        val whole = Files.readAllBytes(file)
        for (cut in 0 until whole.size) {
            Files.write(file, whole.copyOf(cut))
            assertNull(pairings.load())
        }
        Files.write(file, String(whole, Charsets.ISO_8859_1).replace("watch.lan", "-oProxy=x").toByteArray(Charsets.ISO_8859_1))
        assertNull(pairings.load())
        pairings.save(pairing)
        pairings.forget()
        assertNull(pairings.load())
    }

    /** The key that is shown while the old one is being forgotten is the one of the new pairing */
    @Test
    fun forgottenAndPairedAgain() = kotlinx.coroutines.runBlocking {
        val secrets = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()
        val slow = object : SecretStore {
            override fun load(id: String) = secrets[id]
            override fun save(id: String, secret: ByteArray) {
                secrets[id] = secret
            }

            override fun remove(id: String) {
                Thread.sleep(300)
                secrets.remove(id)
            }
        }
        val keys = Keys(SystemPrograms(), slow)
        val pairer = Pairer(SystemPrograms(), keys, Pairings(folder.root.toPath().resolve("again")), comment = "me")
        val old = pairer.key()
        val first = pairer.pair(Address("h"), HostKey.of(KEY)!!, FINGERPRINT)!!
        val forgetting = launch(kotlinx.coroutines.Dispatchers.Default) { pairer.forget(first) }
        kotlinx.coroutines.delay(100)
        val shown = pairer.key()
        forgetting.join()
        val second = pairer.pair(Address("h"), HostKey.of(KEY)!!, FINGERPRINT)!!
        assertTrue(shown != old)
        assertEquals(shown, keys.public(second.id, "me", false))
        assertEquals(setOf(second.id), secrets.keys.toSet())
    }
}
