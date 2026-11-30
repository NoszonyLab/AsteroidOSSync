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
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.asteroidos.sync.watchmanager.model.Crop
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.math.roundToInt

object Pictures {
    /** What a wallpaper is cut from at most, per side */
    private const val MAX_SIDE = 2048
    private const val MAX_PREVIEW_SIDE = 1024
    private const val BEST_QUALITY = 92
    private const val WORST_QUALITY = 40

    /** The right way up, and not larger than it has to be */
    suspend fun load(context: Context, uri: Uri): Bitmap = withContext(Dispatchers.IO) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) decode(context, uri) else decodeOld(context, uri)
        } catch (e: RuntimeException) {
            throw IOException(e)
        } catch (e: OutOfMemoryError) {
            throw IOException(e)
        }
    }

    private fun decode(context: Context, uri: Uri): Bitmap =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.setTargetSampleSize(sample(info.size.width, info.size.height, MAX_SIDE))
            }
        else throw IllegalStateException()

    private fun decodeOld(context: Context, uri: Uri): Bitmap {
        fun open() = context.contentResolver.openInputStream(uri) ?: throw IOException("no picture")
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open().use { BitmapFactory.decodeStream(it, null, bounds) }
        val options = BitmapFactory.Options().apply { inSampleSize = sample(bounds.outWidth, bounds.outHeight, MAX_SIDE) }
        val bitmap = open().use { BitmapFactory.decodeStream(it, null, options) } ?: throw IOException("no picture")
        val orientation = open().use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> matrix.apply { setRotate(90f) }.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> matrix.apply { setRotate(-90f) }.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)
            else -> return bitmap
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    /** A power of two, so that the smaller side stays large enough */
    private fun sample(width: Int, height: Int, side: Int): Int {
        var sample = 1
        while (maxOf(width, height) / sample > side) sample *= 2
        return sample
    }

    /** A JPEG of the size of the screen, at most [limit] bytes */
    suspend fun wallpaper(picture: Bitmap, crop: Crop, width: Int, height: Int, limit: Long): ByteArray = withContext(Dispatchers.Default) {
        val screen = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val rect = crop.rect(picture.width, picture.height, width.toFloat() / height)
        Canvas(screen).apply {
            drawColor(Color.BLACK)
            val from = Rect(rect[0].roundToInt(), rect[1].roundToInt(), rect[2].roundToInt(), rect[3].roundToInt())
            drawBitmap(picture, from, RectF(0f, 0f, width.toFloat(), height.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
        }
        (BEST_QUALITY downTo WORST_QUALITY step 10).firstNotNullOfOrNull { quality ->
            val out = ByteArrayOutputStream()
            screen.compress(Bitmap.CompressFormat.JPEG, quality, out)
            out.toByteArray().takeIf { it.size <= limit }
        } ?: throw PickedFiles.TooLargeException()
    }

    /** Pictures of the watch are small; others are not decoded in full */
    fun preview(data: ByteArray): Bitmap? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
        val options = BitmapFactory.Options().apply { inSampleSize = sample(bounds.outWidth, bounds.outHeight, MAX_PREVIEW_SIDE) }
        BitmapFactory.decodeByteArray(data, 0, data.size, options)
    } catch (_: OutOfMemoryError) {
        null
    }
}
