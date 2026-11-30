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
package org.asteroidos.sync.watchmanager.android

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.asteroidos.sync.watchmanager.model.PickedFile
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.security.DigestInputStream
import java.security.MessageDigest

/** Copies of what is sent, so that it stays the same however long that takes */
class PickedFiles(private val context: Context) {
    private val directory = File(context.cacheDir, "watchmanager")

    class TooLargeException : IOException()

    class NoPackageException : IOException()

    /** What a transfer of an earlier process has left */
    fun clean(before: Long) {
        directory.listFiles()?.forEach { if (it.lastModified() < before) it.delete() }
    }

    suspend fun name(uri: Uri): String = withContext(Dispatchers.IO) {
        try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
        } catch (_: RuntimeException) {
            null
        } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "file"
    }

    /** @throws IOException also when the app that has the file refuses it */
    suspend fun copyPackage(uri: Uri, limit: Long): PickedFile {
        val name = name(uri)
        return withContext(Dispatchers.IO) {
            val input = try {
                context.contentResolver.openInputStream(uri)
            } catch (e: RuntimeException) {
                throw IOException(e)
            } ?: throw IOException("no file")
            input.use { copy(name, it, limit) }.also {
                if (it.hasPackageMagic()) return@also
                it.delete()
                throw NoPackageException()
            }
        }
    }

    suspend fun keep(name: String, data: ByteArray): PickedFile =
        withContext(Dispatchers.IO) { copy(name, data.inputStream(), data.size.toLong()) }

    private fun copy(name: String, input: InputStream, limit: Long): Copy {
        directory.mkdirs()
        val file = File.createTempFile("send", null, directory)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            var size = 0L
            DigestInputStream(input, digest).use { from ->
                file.outputStream().use { to ->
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
            file.delete()
            throw if (e is RuntimeException) IOException(e) else e
        }
    }

    private class Copy(private val file: File, override val name: String, override val size: Long, override val sha256: ByteArray) : PickedFile {
        override suspend fun read(offset: Long, length: Int) = withContext(Dispatchers.IO) {
            RandomAccessFile(file, "r").use {
                it.seek(offset)
                ByteArray(length).also(it::readFully)
            }
        }

        override fun delete() {
            file.delete()
        }

        /** An ar archive; older ones are a tar.gz */
        fun hasPackageMagic(): Boolean {
            val start = file.inputStream().use { input -> ByteArray(8).let { it.copyOf(maxOf(0, input.read(it))) } }
            return start.contentEquals("!<arch>\n".toByteArray()) ||
                start.size > 1 && start[0] == 0x1F.toByte() && start[1] == 0x8B.toByte()
        }
    }

    private companion object {
        const val BUFFER = 64 * 1024
    }
}
