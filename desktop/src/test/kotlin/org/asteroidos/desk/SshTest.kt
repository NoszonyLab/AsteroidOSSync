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
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Path

class SshTest {
    private val pairing = Pairing("00000000-0000-0000-0000-00000000000a", Address("watch.lan", 2222), HostKey.of(KEY)!!)
    private val command = Ssh.command(pairing, Path.of("/run/known_hosts"), Path.of("/run/agent"))

    /** What ssh itself makes of it */
    @Test
    fun nothingOfTheUserIsUsed() {
        val asked = SystemPrograms().run(listOf(command.first(), "-G") + command.drop(1), ByteArray(0), mapOf("SSH_AUTH_SOCK" to "/of/the/user"))
        assertEquals(asked.errors, 0, asked.status)
        val all = asked.text.lines().filter { ' ' in it }.groupBy({ it.substringBefore(' ') }, { it.substringAfter(' ') })
        for ((key, value) in mapOf(
            "hostname" to "watch.lan", "port" to "2222", "user" to "watchman", "batchmode" to "yes", "stricthostkeychecking" to "true", "userknownhostsfile" to "/run/known_hosts",
            "globalknownhostsfile" to "/dev/null", "hostkeyalias" to pairing.id, "hostkeyalgorithms" to "ssh-ed25519", "identityagent" to "/run/agent",
            "preferredauthentications" to "publickey", "forwardagent" to "no", "forwardx11" to "no", "updatehostkeys" to "false", "serveraliveinterval" to "0",
            "requesttty" to "false", "clearallforwardings" to "yes", "permitlocalcommand" to "no", "controlmaster" to "false", "verifyhostkeydns" to "false",
        )) assertEquals(key, listOf(value), all[key])
        assertTrue("proxycommand" !in all && "localforward" !in all && "remoteforward" !in all && "localcommand" !in all)
    }

    @Test
    fun theAddressIsNoOption() {
        assertEquals(listOf("--", "watch.lan"), command.takeLast(2))
        assertEquals("${pairing.id} $KEY\n", Ssh.knownHosts(pairing))
    }

    @Test
    fun whatSshSays() {
        for ((text, trouble) in listOf(
            "@ WARNING: REMOTE HOST IDENTIFICATION HAS CHANGED! @\nHost key verification failed." to Trouble.HOST_KEY,
            "No ED25519 host key is known for 00000000 and you have requested strict checking.\nHost key verification failed." to Trouble.HOST_KEY,
            "Unable to negotiate with 192.0.2.1 port 22: no matching host key type found. Their offer: ssh-rsa" to Trouble.HOST_KEY,
            "watchman@watch.lan: Permission denied (publickey)." to Trouble.KEY_REFUSED,
            "Received disconnect from 192.0.2.1 port 22:2: Too many authentication failures" to Trouble.KEY_REFUSED,
            "ssh: connect to host watch.lan port 22: Connection refused" to Trouble.REFUSED,
            "ssh: connect to host watch.lan port 22: Connection timed out" to Trouble.UNREACHABLE,
            "ssh: connect to host watch.lan port 22: No route to host" to Trouble.UNREACHABLE,
            "ssh: Could not resolve hostname watch.lan: Name or service not known" to Trouble.NO_ADDRESS,
            "" to Trouble.BROKEN, "watch-bridge: a service ended" to Trouble.BROKEN,
        )) assertEquals(text, trouble, Ssh.trouble(text))
    }

    @Test
    fun brokenOff() {
        for (text in listOf(
            "kex_exchange_identification: read: Connection reset by peer", "Connection closed by 192.0.2.1 port 22", "127.0.0.1: Connection closed by remote host",
            "client_loop: send disconnect: Broken pipe", "kex_exchange_identification: banner line 0: Not allowed at this time",
        )) assertTrue(text, Ssh.brokeOff(text))
        for (text in listOf("", "sh: watch-bridge: not found", "This account is currently not available.")) assertTrue(text, !Ssh.brokeOff(text))
    }

    @Test
    fun scanning() {
        fun scan(output: String) = Ssh.scan({ command, _, _ ->
            assertEquals(listOf("--", "watch.lan"), command.takeLast(2))
            Outcome(0, output.toByteArray(), "")
        }, pairing.address)
        assertEquals(KEY, scan("# watch.lan:22 SSH-2.0-OpenSSH_10.3\nwatch.lan $KEY\n").toString())
        for (output in listOf("", "# watch.lan:22 SSH-2.0\n", "watch.lan ssh-rsa AAAA\n"))
            assertEquals(Trouble.OTHER_SYSTEM, runCatching { scan(output) }.exceptionOrNull().let { it as TroubleException }.trouble)
    }

    @Test
    fun reaching() {
        fun trouble(address: Address) = try {
            Reach(500).check(address)
            null
        } catch (e: TroubleException) {
            e.trouble
        }
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { assertEquals(null, trouble(Address("127.0.0.1", it.localPort))) }
        val closed = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { it.localPort }
        assertEquals(Trouble.REFUSED, trouble(Address("127.0.0.1", closed)))
        assertEquals(Trouble.NO_ADDRESS, trouble(Address("name.invalid")))
    }
}
