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
import org.asteroidos.sync.watchmanager.model.Crop
import java.awt.Color
import java.awt.RenderingHints
import java.awt.geom.AffineTransform
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import org.jetbrains.skia.Codec
import org.jetbrains.skia.Data
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam
import kotlin.math.roundToInt

/** Pictures of the user, for wallpapers */
object Pictures {
    /** What a wallpaper is cut from at most, per side */
    private const val MAX_SIDE = 2048
    private const val MAX_FILE = 64L shl 20

    // A small file can be a very large picture
    private const val MAX_PIXELS = 200_000_000L
    private const val MAX_PREVIEW = 1L shl 20
    private val QUALITIES = listOf(0.92f, 0.82f, 0.72f, 0.62f, 0.52f, 0.42f)

    /** The right way up, and not larger than it has to be */
    suspend fun load(path: Path): BufferedImage = withContext(Dispatchers.IO) {
        if (!Files.isRegularFile(path)) throw IOException("no file")
        if (Files.size(path) > MAX_FILE) throw IOException("too large")
        load(Files.readAllBytes(path))
    }

    internal fun load(bytes: ByteArray): BufferedImage = try {
        val image = decode(bytes)
        upright(image, Exif.orientation(bytes))
    } catch (e: RuntimeException) {
        throw IOException(e)
    } catch (e: OutOfMemoryError) {
        throw IOException(e)
    }

    /** What the watch calls a picture: null when it is none, or so large that it would cost much memory */
    fun preview(bytes: ByteArray): ImageBitmap? = try {
        Data.makeFromBytes(bytes).use { data ->
            Codec.makeFromData(data).use { codec ->
                if (codec.width.toLong() * codec.height > MAX_PREVIEW) null else codec.readPixels().asComposeImageBitmap()
            }
        }
    } catch (_: RuntimeException) {
        null
    }

    private fun decode(bytes: ByteArray): BufferedImage = ImageIO.createImageInputStream(bytes.inputStream()).use { stream ->
        val reader = ImageIO.getImageReaders(stream).asSequence().firstOrNull() ?: throw IOException("not a picture")
        try {
            reader.input = stream
            val width = reader.getWidth(0)
            val height = reader.getHeight(0)
            if (width.toLong() * height > MAX_PIXELS) throw IOException("too large")
            var sample = 1
            while (maxOf(width, height) / sample > MAX_SIDE) sample *= 2
            val parameters = reader.defaultReadParam.apply { setSourceSubsampling(sample, sample, 0, 0) }
            val read = reader.read(0, parameters)
            // Without transparency, in one kind
            BufferedImage(read.width, read.height, BufferedImage.TYPE_INT_RGB).also { to ->
                val graphics = to.createGraphics()
                graphics.drawImage(read, 0, 0, Color.BLACK, null)
                graphics.dispose()
            }
        } finally {
            reader.dispose()
        }
    }

    private fun upright(image: BufferedImage, orientation: Int): BufferedImage {
        val w = image.width.toDouble()
        val h = image.height.toDouble()
        val (a, b, c, d, e, f) = when (orientation) {
            2 -> listOf(-1.0, 0.0, 0.0, 1.0, w, 0.0)
            3 -> listOf(-1.0, 0.0, 0.0, -1.0, w, h)
            4 -> listOf(1.0, 0.0, 0.0, -1.0, 0.0, h)
            5 -> listOf(0.0, 1.0, 1.0, 0.0, 0.0, 0.0)
            6 -> listOf(0.0, 1.0, -1.0, 0.0, h, 0.0)
            7 -> listOf(0.0, -1.0, -1.0, 0.0, h, w)
            8 -> listOf(0.0, -1.0, 1.0, 0.0, 0.0, w)
            else -> return image
        }
        val turned = orientation >= 5
        return BufferedImage(if (turned) image.height else image.width, if (turned) image.width else image.height, BufferedImage.TYPE_INT_RGB).also { to ->
            val graphics = to.createGraphics()
            graphics.drawImage(image, AffineTransform(a, b, c, d, e, f), null)
            graphics.dispose()
        }
    }

    private operator fun <T> List<T>.component6(): T = get(5)

    /** A JPEG of the size of the screen, at most [limit] bytes */
    suspend fun wallpaper(picture: BufferedImage, crop: Crop, width: Int, height: Int, limit: Long): ByteArray = withContext(Dispatchers.Default) {
        val rect = crop.rect(picture.width, picture.height, width.toFloat() / height)
        val screen = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        screen.createGraphics().apply {
            setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
            setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
            drawImage(picture, 0, 0, width, height, rect[0].roundToInt(), rect[1].roundToInt(), rect[2].roundToInt(), rect[3].roundToInt(), null)
            dispose()
        }
        QUALITIES.firstNotNullOfOrNull { quality -> jpeg(screen, quality).takeIf { it.size <= limit } } ?: throw PickedFiles.TooLargeException()
    }

    private fun jpeg(image: BufferedImage, quality: Float): ByteArray {
        val writer = ImageIO.getImageWritersByFormatName("jpeg").next()
        val out = ByteArrayOutputStream()
        try {
            ImageIO.createImageOutputStream(out).use { stream ->
                writer.output = stream
                val parameters = writer.defaultWriteParam.apply {
                    compressionMode = ImageWriteParam.MODE_EXPLICIT
                    compressionQuality = quality
                }
                writer.write(null, IIOImage(image, null, null), parameters)
            }
        } finally {
            writer.dispose()
        }
        return out.toByteArray()
    }
}

/** How a JPEG is to be turned */
internal object Exif {
    /** 1 to 8; 1 when nothing says otherwise */
    fun orientation(bytes: ByteArray): Int = try {
        find(bytes) ?: 1
    } catch (_: IndexOutOfBoundsException) {
        1
    }

    private fun find(bytes: ByteArray): Int? {
        fun u8(at: Int) = bytes[at].toInt() and 0xFF
        fun u16(at: Int) = u8(at) shl 8 or u8(at + 1)
        if (bytes.size < 4 || u16(0) != 0xFFD8) return null
        var at = 2
        while (u8(at) == 0xFF) {
            val marker = u8(at + 1)
            // The picture itself
            if (marker == 0xDA || marker == 0xD9) return null
            val length = u16(at + 2)
            if (length < 2) return null
            if (marker == 0xE1 && length > 16 && String(bytes, at + 4, 4, Charsets.ISO_8859_1) == "Exif") return tiff(bytes, at + 10, at + 2 + length)
            at += 2 + length
        }
        return null
    }

    private fun tiff(bytes: ByteArray, start: Int, end: Int): Int? {
        val little = when (String(bytes, start, 2, Charsets.ISO_8859_1)) {
            "II" -> true
            "MM" -> false
            else -> return null
        }
        fun u8(at: Int) = if (at in start until end) bytes[at].toInt() and 0xFF else throw IndexOutOfBoundsException()
        fun u16(at: Int) = if (little) u8(at) or (u8(at + 1) shl 8) else (u8(at) shl 8) or u8(at + 1)
        fun u32(at: Int) = if (little) u16(at).toLong() or (u16(at + 2).toLong() shl 16) else (u16(at).toLong() shl 16) or u16(at + 2).toLong()
        val offset = u32(start + 4)
        if (offset > end - start) return null
        val directory = start + offset.toInt()
        repeat(u16(directory)) { index ->
            val entry = directory + 2 + 12 * index
            if (u16(entry) == 0x0112) return u16(entry + 8).takeIf { it in 1..8 }
        }
        return null
    }
}
