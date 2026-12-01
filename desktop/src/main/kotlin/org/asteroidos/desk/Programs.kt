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
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** What a program said and how it ended */
class Outcome(val status: Int, val output: ByteArray, val errors: String) {
    val text get() = output.decodeToString()
}

/** Other programs, for a moment. A seam for the tests. */
fun interface Programs {
    /** @throws IOException when it cannot be started, or does not end */
    fun run(command: List<String>, input: ByteArray, environment: Map<String, String>): Outcome

    fun run(vararg command: String, input: ByteArray = ByteArray(0), environment: Map<String, String> = emptyMap()) =
        run(command.toList(), input, environment)
}

/** Their messages are in English, so that they can be told apart */
fun builder(command: List<String>, environment: Map<String, String> = emptyMap()) = ProcessBuilder(command).apply {
    environment().putAll(environment)
    environment()["LC_ALL"] = "C"
    // ssh asks in no other way than by what it is told here
    environment().remove("SSH_ASKPASS")
    environment().remove("SSH_ASKPASS_REQUIRE")
    environment().remove("DISPLAY")
    environment().remove("WAYLAND_DISPLAY")
}

class SystemPrograms(private val timeoutSeconds: Long = 60) : Programs {
    override fun run(command: List<String>, input: ByteArray, environment: Map<String, String>): Outcome {
        val process = builder(command, environment).start()
        try {
            var errors = ""
            var output = ByteArray(0)
            val readers = listOf(
                thread(isDaemon = true) { errors = process.errorStream.readAllBytes().decodeToString() },
                thread(isDaemon = true) { output = process.inputStream.readAllBytes() },
            )
            try {
                process.outputStream.use { it.write(input) }
            } catch (_: IOException) {
                // It did not want it
            }
            if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) throw IOException("${command.first()} does not end")
            readers.forEach { it.join(TimeUnit.SECONDS.toMillis(5)) }
            return Outcome(process.exitValue(), output, errors.trim())
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IOException(e)
        } finally {
            process.destroyForcibly()
        }
    }
}
