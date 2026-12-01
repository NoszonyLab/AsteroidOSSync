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

import java.io.IOException
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.NoRouteToHostException
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.file.Path

/** Why there is no connection */
enum class Trouble {
    /** The name is not known */
    NO_ADDRESS,

    /** Nobody answers: asleep, without Wi-Fi, away */
    UNREACHABLE,

    /** SSH is off */
    REFUSED,

    /** Another host key than that of the pairing */
    HOST_KEY,

    /** The watch does not know the key of this computer */
    KEY_REFUSED,

    /** There is no key any more, or no keyring */
    NO_KEY,

    /** Something answers that is not the bridge */
    OTHER_SYSTEM,

    /** The bridge has neither service */
    NO_SERVICES,

    /** It broke off, or something else */
    BROKEN,
}

class TroubleException(val trouble: Trouble, message: String? = null) : IOException(message ?: trouble.name)

/** Opens the port and closes it again, because the reasons of ssh are only text */
class Reach(private val timeoutMs: Int = CONNECT_MS) {
    @Throws(TroubleException::class)
    fun check(address: Address) {
        try {
            Socket().use { it.connect(InetSocketAddress(address.host, address.port).also { a -> if (a.isUnresolved) throw UnknownHostException() }, timeoutMs) }
        } catch (_: UnknownHostException) {
            throw TroubleException(Trouble.NO_ADDRESS)
        } catch (_: NoRouteToHostException) {
            throw TroubleException(Trouble.UNREACHABLE)
        } catch (_: SocketTimeoutException) {
            throw TroubleException(Trouble.UNREACHABLE)
        } catch (e: ConnectException) {
            throw TroubleException(if (e.message.orEmpty().contains("refused", true)) Trouble.REFUSED else Trouble.UNREACHABLE)
        } catch (e: IOException) {
            throw TroubleException(Trouble.UNREACHABLE, e.message)
        }
    }

    private companion object {
        // Lost packets are sent again after 1, 3, 7, 15 and 31 s
        const val CONNECT_MS = 40_000
    }
}

object Ssh {
    const val USER = "watchman"

    /** The type that is asked for, so that another one cannot take the place of the known one */
    const val HOST_KEY_TYPE = "ssh-ed25519"

    /** Nothing of the user's own configuration, agent or known hosts; no question, nothing forwarded */
    fun command(pairing: Pairing, knownHosts: Path, agent: Path): List<String> {
        val options = listOf(
            "BatchMode=yes", "PreferredAuthentications=publickey", "IdentityAgent=$agent", "IdentityFile=none",
            "UserKnownHostsFile=$knownHosts", "GlobalKnownHostsFile=/dev/null", "StrictHostKeyChecking=yes", "UpdateHostKeys=no",
            "HostKeyAlias=${pairing.id}", "HostKeyAlgorithms=$HOST_KEY_TYPE", "CheckHostIP=no", "VerifyHostKeyDNS=no",
            "ForwardAgent=no", "ForwardX11=no", "ClearAllForwardings=yes", "PermitLocalCommand=no", "ControlMaster=no", "ControlPath=none",
            "ServerAliveInterval=0", "ConnectTimeout=40", "RequestTTY=no", "EscapeChar=none", "LogLevel=ERROR",
        )
        return listOf("ssh", "-F", "/dev/null", "-p", pairing.address.port.toString()) + options.flatMap { listOf("-o", it) } +
            listOf("-l", USER, "--", pairing.address.host)
    }

    fun knownHosts(pairing: Pairing) = "${pairing.id} ${pairing.hostKey}\n"

    /** What ssh said when it ended without the bridge having said anything */
    fun trouble(errors: String): Trouble = when {
        "REMOTE HOST IDENTIFICATION HAS CHANGED" in errors || "Host key verification failed" in errors || "no matching host key type" in errors -> Trouble.HOST_KEY
        "Permission denied" in errors || "Too many authentication failures" in errors -> Trouble.KEY_REFUSED
        "Connection refused" in errors -> Trouble.REFUSED
        "Could not resolve hostname" in errors -> Trouble.NO_ADDRESS
        "timed out" in errors || "No route to host" in errors || "Network is unreachable" in errors -> Trouble.UNREACHABLE
        else -> Trouble.BROKEN
    }

    /** Whether it broke off before anything was said, also because sshd wants to be left alone for a while; else something else answers there */
    fun brokeOff(errors: String) = BROKE_OFF.containsMatchIn(errors)

    private val BROKE_OFF = Regex("Connection (closed|reset)|connection abort|Broken pipe|Not allowed at this time", RegexOption.IGNORE_CASE)

    /** The host key that answers there now. Nothing says yet that it is that of the watch. */
    @Throws(IOException::class)
    fun scan(programs: Programs, address: Address): HostKey {
        val found = programs.run("ssh-keyscan", "-T", "40", "-t", "ed25519", "-p", address.port.toString(), "--", address.host)
        return found.text.lineSequence().filter { !it.startsWith("#") }.mapNotNull { line -> HostKey.of(line.substringAfter(' ', "")) }
            .firstOrNull { it.type == HOST_KEY_TYPE } ?: throw TroubleException(if (brokeOff(found.errors)) Trouble.BROKEN else Trouble.OTHER_SYSTEM, found.errors)
    }

    fun writeKnownHosts(directory: Path, pairing: Pairing): Path = directory.resolve("known_hosts").also { writePrivate(it, knownHosts(pairing).toByteArray()) }
}
