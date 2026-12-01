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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

const val KEY = "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIOMqqnkVzrm0SdG6UOoqKLsabgH5C9okWi0dh2l9GKJl"
const val FINGERPRINT = "SHA256:+DiY3wvvV6TuJJhbpZisF/zLDA0zPMSvHdkr4UvCOqU"

class HostKeyTest {
    private val key = HostKey.of("$KEY someone@github.com")!!

    @Test
    fun theFingerprintIsThatOfSshKeygen() = assertEquals(FINGERPRINT, key.fingerprint)

    @Test
    fun enoughOfItHasToBeTyped() {
        val bare = FINGERPRINT.removePrefix("SHA256:")
        for (typed in listOf(FINGERPRINT, bare, bare.take(12), " SHA256:${bare.take(20)} ", bare.chunked(4).joinToString(" "), "$bare="))
            assertTrue(typed, key.isTyped(typed))
        for (typed in listOf("", "SHA256:", bare.take(11), "SHA256:" + bare.take(11), bare.take(11) + "!", bare.drop(1), bare + "x", bare.lowercase(), bare.take(12).reversed()))
            assertFalse(typed, key.isTyped(typed))
    }

    @Test
    fun onlyKeysAreTaken() {
        assertEquals(KEY, key.toString())
        for (line in listOf("", "ssh-ed25519", "ssh-rsa " + KEY.substringAfter(' '), "ssh-ed25519 AAAA", "ssh-ed25519 !!!!", "-oProxyCommand=x AAAA", "ssh-ed25519\u0000 AAAA", "# " + KEY))
            assertNull(line, HostKey.of(line))
    }
}
