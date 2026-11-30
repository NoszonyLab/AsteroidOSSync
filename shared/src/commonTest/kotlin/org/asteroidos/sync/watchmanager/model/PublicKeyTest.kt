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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PublicKeyTest {
    private val key = "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIIm2 me@here"
    private val secret = "-----BEGIN OPENSSH PRIVATE KEY-----\nb3BlbnNzaA==\n-----END OPENSSH PRIVATE KEY-----\n"

    @Test
    fun oneKey() {
        for (text in listOf(key, "  $key \r\n", "# mine\n\n$key\n", "ssh-ed25519\tAAAA==", "ssh-rsa AAAA PRIVATE KEY")) assertNull(text, PublicKey.problem(text))
        assertEquals(key, PublicKey.line("# mine\r\n $key \n"))
        assertEquals("AAAA==", PublicKey.blob("ssh-ed25519\t AAAA== x"))
    }

    @Test
    fun notAKey() {
        for (text in listOf("", " \n", "# only this")) assertEquals(PublicKey.Problem.EMPTY, PublicKey.problem(text))
        for (text in listOf(
            "hello", "ssh-ed25519", "ssh-dss AAAA", "sk-ssh-ed25519@openssh.com AAAA", "command=\"x\" $key", "$key\n$key", "ssh-rsa A*A",
            key + "x".repeat(1024), "ssh-rsa AA\u0000AA", "ssh-rsa AAAA \u0000",
        )) {
            assertEquals(text, PublicKey.Problem.BAD, PublicKey.problem(text))
            assertNull(PublicKey.line(text))
        }
    }

    @Test
    fun privateKey() {
        for (text in listOf(secret, "$key\n$secret", "PuTTY\nPRIVATE KEY", "x $secret")) {
            assertEquals(PublicKey.Problem.PRIVATE, PublicKey.problem(text))
            assertNull(PublicKey.line(text))
        }
    }

    @Test
    fun list() {
        assertEquals(listOf(key, "ssh-rsa BBBB"), PublicKey.all("$key\nssh-dss CCCC\n\nssh-rsa BBBB\n<html>\n"))
    }

    @Test
    fun names() {
        for (name in listOf("a", "octo-cat", "x1", "a".repeat(39))) assertTrue(name, PublicKey.isGithubName(name))
        for (name in listOf("", "-a", "a-", "a--b", "a/b", "..", "a.b", "a?b", "a b", "a%2fb", "ż", "a\nb", "a".repeat(40)))
            assertFalse(name, PublicKey.isGithubName(name))
    }
}
