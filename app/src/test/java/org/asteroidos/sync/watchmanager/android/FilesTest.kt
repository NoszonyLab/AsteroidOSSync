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

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import kotlinx.coroutines.runBlocking
import org.asteroidos.sync.watchmanager.model.Crop
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.security.MessageDigest

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FilesTest {
    private val context = RuntimeEnvironment.getApplication()
    private val files = PickedFiles(context)
    private val uri = Uri.parse("content://somebody/x/ride_1_all.ipk")

    private fun give(data: ByteArray) = shadowOf(context.contentResolver).registerInputStreamSupplier(uri) { data.inputStream() }

    private fun left() = File(context.cacheDir, "watchmanager").listFiles().orEmpty().size

    @Test
    fun aPackageIsCopied() = runBlocking {
        val data = "!<arch>\n".toByteArray() + ByteArray(50_000) { it.toByte() }
        give(data)
        val file = files.copyPackage(uri, 100_000)
        assertEquals("ride_1_all.ipk", file.name)
        assertEquals(data.size.toLong(), file.size)
        assertArrayEquals(MessageDigest.getInstance("SHA-256").digest(data), file.sha256)
        assertArrayEquals(data.copyOfRange(40_000, 40_500), file.read(40_000, 500))
        file.delete()
        assertEquals(0, left())
    }

    private inline fun <reified T : Throwable> refused(data: ByteArray, limit: Long) {
        give(data)
        assertThrows(T::class.java) { runBlocking { files.copyPackage(uri, limit) } }
        assertEquals(0, left())
    }

    @Test
    fun anythingElseIsRefused() {
        refused<PickedFiles.TooLargeException>("!<arch>\n".toByteArray() + ByteArray(100), 50)
        refused<PickedFiles.NoPackageException>(ByteArray(100) { 1 }, 1000)
        refused<PickedFiles.NoPackageException>(ByteArray(1) { 1 }, 1000)
        refused<IOException>(ByteArray(0), 1000)
    }

    @Test
    fun theWallpaperHasTheSizeOfTheScreen() = runBlocking {
        val picture = Bitmap.createBitmap(800, 600, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        val data = Pictures.wallpaper(picture, Crop.middle(800, 600), 450, 450, 1 shl 20)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
        assertEquals(450 to 450, bounds.outWidth to bounds.outHeight)
        assertEquals("image/jpeg", bounds.outMimeType)
        assertTrue(data.size < 1 shl 20)
        assertThrows(PickedFiles.TooLargeException::class.java) {
            runBlocking { Pictures.wallpaper(picture, Crop.middle(800, 600), 450, 450, 10) }
        }
        Unit
    }

    @Test
    fun noPreviewFromNonsense() = assertNull(Pictures.preview(ByteArray(100)))
}
