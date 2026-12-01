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
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.TimeUnit

/** Keeps private keys; the public one is asked for when it is needed */
interface SecretStore {
    /** Null when there is none. @throws IOException when it cannot be asked */
    fun load(id: String): ByteArray?
    fun save(id: String, secret: ByteArray)
    fun remove(id: String)
}

/** The keyring of the desktop */
class Keyring(private val programs: Programs) : SecretStore {
    private fun attributes(id: String) = arrayOf("application", APPLICATION, "watch", id)

    override fun load(id: String): ByteArray? {
        val found = programs.run("secret-tool", "lookup", *attributes(id))
        if (found.status == 0) return found.output.takeIf { it.isNotEmpty() }
        // Nothing found says nothing
        if (found.errors.isEmpty()) return null
        throw IOException(found.errors)
    }

    override fun save(id: String, secret: ByteArray) {
        val saved = programs.run("secret-tool", "store", "--label=Asteroid Desk", *attributes(id), input = secret)
        if (saved.status != 0) throw IOException(saved.errors)
        if (!load(id).contentEquals(secret)) throw IOException("not kept")
    }

    override fun remove(id: String) {
        programs.run("secret-tool", "clear", *attributes(id))
    }

    private companion object {
        const val APPLICATION = "org.asteroidos.desk"
    }
}

/** Makes directories that only the user can look into, in memory where there is a place for that */
fun privateDirectory(prefix: String): Path {
    val runtime = System.getenv("XDG_RUNTIME_DIR")?.let { Path.of(it) }?.takeIf { Files.isWritable(it) }
    val mode = PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------"))
    return if (runtime != null) Files.createTempDirectory(runtime, prefix, mode) else Files.createTempDirectory(prefix, mode)
}

/** The key of this computer for one watch: made here, kept in [secrets], used by an agent of our own */
class Keys(private val programs: Programs, private val secrets: SecretStore) {
    class NoKeyException : IOException()

    /** The public key. Only with [make] the pair is made when there is none: a keyring that is locked says the same. */
    @Throws(IOException::class)
    fun public(id: String, comment: String, make: Boolean): String {
        val private = secrets.load(id) ?: if (make) make(comment).also { secrets.save(id, it) } else throw NoKeyException()
        // Not from the file it was made in: what is kept has to be the one that is used
        return inDirectory { directory ->
            val file = directory.resolve("key")
            writePrivate(file, private)
            val made = programs.run("ssh-keygen", "-y", "-f", file.toString())
            if (made.status != 0) throw IOException(made.errors)
            val line = made.text.trim()
            if (line.lines().size != 1 || HostKey.of(line) == null) throw IOException("no key")
            line.split(' ').take(2).joinToString(" ") + " " + comment
        }
    }

    private fun make(comment: String): ByteArray = inDirectory { directory ->
        val file = directory.resolve("key")
        val made = programs.run("ssh-keygen", "-q", "-t", "ed25519", "-N", "", "-C", comment, "-f", file.toString())
        if (made.status != 0) throw IOException(made.errors)
        Files.readAllBytes(file)
    }

    private fun <T> inDirectory(block: (Path) -> T): T {
        val directory = privateDirectory("asteroid-desk-key")
        try {
            return block(directory)
        } finally {
            Files.list(directory).use { all -> all.forEach(Files::delete) }
            Files.delete(directory)
        }
    }

    fun forget(id: String) = secrets.remove(id)

    /** An agent that has nothing but this key, until it is closed */
    @Throws(IOException::class)
    fun agent(id: String): Agent {
        val private = secrets.load(id) ?: throw IOException("no key")
        val agent = Agent(privateDirectory("asteroid-desk"))
        try {
            agent.start()
            val added = programs.run("ssh-add", "-q", "-t", SECONDS, "-", input = private, environment = mapOf("SSH_AUTH_SOCK" to agent.socket.toString()))
            if (added.status != 0) throw IOException(added.errors)
            return agent
        } catch (e: IOException) {
            agent.close()
            throw e
        }
    }

    private companion object {
        // Longer than it can take to get in; then it is empty even when nobody is left to end it
        const val SECONDS = "150"
    }
}

/** In a [directory] of its own, where there may be more and which goes with it */
class Agent(val directory: Path) : AutoCloseable {
    val socket: Path = directory.resolve("agent")
    private var process: Process? = null
    private val last = Thread(::end)

    internal fun start() {
        Runtime.getRuntime().addShutdownHook(last)
        val started = builder(listOf("ssh-agent", "-D", "-a", socket.toString()))
            .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        process = started
        started.outputStream.close()
        repeat(100) {
            if (Files.exists(socket)) return
            if (started.waitFor(50, TimeUnit.MILLISECONDS)) throw IOException("ssh-agent ended")
        }
        throw IOException("ssh-agent does not listen")
    }

    override fun close() {
        end()
        try {
            Runtime.getRuntime().removeShutdownHook(last)
        } catch (_: IllegalStateException) {
            // It is what runs now
        }
    }

    private fun end() {
        process?.destroy()
        process?.waitFor(2, TimeUnit.SECONDS)
        if (Files.isDirectory(directory)) Files.list(directory).use { all -> all.forEach(Files::deleteIfExists) }
        Files.deleteIfExists(directory)
    }
}
