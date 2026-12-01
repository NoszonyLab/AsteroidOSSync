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
import org.asteroidos.sync.watchmanager.model.PickedFile
import org.asteroidos.sync.watchmanager.model.ResultStore
import org.asteroidos.sync.watchmanager.protocol.Cbor
import org.asteroidos.sync.watchmanager.protocol.CborException
import org.asteroidos.sync.watchmanager.protocol.JobResult
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.Path
import java.security.DigestInputStream
import java.security.MessageDigest

/** Copies of what the user chose, which do not change while they are sent */
class PickedFiles(private val directory: Path) {
    class TooLargeException : IOException()
    class NoPackageException : IOException()

    /** What an earlier run has left */
    fun clean() {
        if (Files.isDirectory(directory)) Files.list(directory).use { all -> all.filter { it.fileName.toString().startsWith(PREFIX) }.forEach(Files::deleteIfExists) }
    }

    suspend fun copyPackage(path: Path, limit: Long): PickedFile = withContext(Dispatchers.IO) {
        if (!Files.isRegularFile(path)) throw IOException("no file")
        val copy = Files.newInputStream(path).use { copy(path.fileName.toString(), it, limit) }
        if (!copy.hasPackageMagic()) {
            copy.delete()
            throw NoPackageException()
        }
        copy
    }

    suspend fun keep(name: String, data: ByteArray): PickedFile = withContext(Dispatchers.IO) { copy(name, data.inputStream(), data.size.toLong()) }

    private fun copy(name: String, input: InputStream, limit: Long): Copy {
        Files.createDirectories(directory)
        val file = Files.createTempFile(directory, PREFIX, null)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            var size = 0L
            DigestInputStream(input, digest).use { from ->
                Files.newOutputStream(file).use { to ->
                    val buffer = ByteArray(BUFFER)
                    while (true) {
                        val count = from.read(buffer)
                        if (count < 0) break
                        size += count
                        if (size > limit) throw TooLargeException()
                        to.write(buffer, 0, count)
                    }
                }
            }
            if (size == 0L) throw IOException("empty")
            return Copy(file, name, size, digest.digest())
        } catch (e: Exception) {
            Files.deleteIfExists(file)
            throw if (e is RuntimeException) IOException(e) else e
        }
    }

    private class Copy(private val file: Path, override val name: String, override val size: Long, override val sha256: ByteArray) : PickedFile {
        override suspend fun read(offset: Long, length: Int) = withContext(Dispatchers.IO) {
            RandomAccessFile(file.toFile(), "r").use {
                it.seek(offset)
                ByteArray(length).also(it::readFully)
            }
        }

        override fun delete() {
            Files.deleteIfExists(file)
        }

        /** An ar archive; older ones are a tar.gz */
        fun hasPackageMagic(): Boolean {
            val start = Files.newInputStream(file).use { it.readNBytes(8) }
            return start.contentEquals("!<arch>\n".toByteArray()) || start.size > 1 && start[0] == 0x1F.toByte() && start[1] == 0x8B.toByte()
        }
    }

    private companion object {
        const val PREFIX = "send"
        const val BUFFER = 64 * 1024
    }
}

/** Results of jobs that the user has not seen yet */
class FileResults(private val file: Path) : ResultStore {
    override fun load(): List<JobResult> = try {
        (Cbor.decode(Files.readAllBytes(file))["results"] as? List<*>).orEmpty().mapNotNull { entry ->
            val map = entry as? Map<*, *> ?: return@mapNotNull null
            JobResult(
                map["id"] as? Long ?: return@mapNotNull null, map["operation"] as? String ?: return@mapNotNull null,
                map["name"] as? String ?: return@mapNotNull null, map["version"] as? String, map["ok"] as? Boolean ?: return@mapNotNull null,
                map["error"] as? String, map["detail"] as? String,
            )
        }
    } catch (_: IOException) {
        emptyList()
    } catch (_: CborException) {
        emptyList()
    }

    override suspend fun save(results: List<JobResult>) = withContext(Dispatchers.IO) {
        val all = results.map {
            mapOf(
                "id" to it.id, "operation" to it.operation, "name" to it.name, "version" to it.version, "ok" to it.ok, "error" to it.error,
                "detail" to it.detail,
            )
        }
        try {
            writePrivate(file, Cbor.encode(mapOf("results" to all)))
        } catch (_: IOException) {
            // They are still there until the app ends
        }
    }
}
