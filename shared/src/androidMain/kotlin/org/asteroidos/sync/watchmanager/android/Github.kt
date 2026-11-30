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

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.asteroidos.sync.watchmanager.model.PublicKey
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** The public keys of an account on GitHub */
object Github {
    private const val TIMEOUT_MS = 15000
    private const val MAX = 65536

    /** @return none when there is no such account; @throws IOException also when the answer is another one */
    suspend fun keys(name: String, open: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection }): List<String> {
        require(PublicKey.isGithubName(name))
        return withContext(Dispatchers.IO) {
            val connection = open(URL("https://github.com/$name.keys"))
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = TIMEOUT_MS
                connection.readTimeout = TIMEOUT_MS
                when (connection.responseCode) {
                    HttpURLConnection.HTTP_OK -> PublicKey.all(String(read(connection.inputStream, MAX)))
                    HttpURLConnection.HTTP_NOT_FOUND -> emptyList()
                    else -> throw IOException("answer ${connection.responseCode}")
                }
            } finally {
                connection.disconnect()
            }
        }
    }

    /** @throws IOException when there is more */
    fun read(input: InputStream, max: Int): ByteArray = input.use {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        while (true) {
            val count = it.read(buffer)
            if (count < 0) break
            out.write(buffer, 0, count)
            if (out.size() > max) throw IOException("too long")
        }
        out.toByteArray()
    }

    /** As ssh-keygen -l prints it; null when it is no base64 */
    fun fingerprint(line: String): String? = try {
        val hash = MessageDigest.getInstance("SHA-256").digest(Base64.decode(PublicKey.blob(line), Base64.DEFAULT))
        "SHA256:" + Base64.encodeToString(hash, Base64.NO_PADDING or Base64.NO_WRAP)
    } catch (_: IllegalArgumentException) {
        null
    }
}
