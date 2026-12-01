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

import kotlinx.coroutines.runBlocking
import org.asteroidos.sync.watchmanager.model.Crop
import org.asteroidos.sync.watchmanager.protocol.JobResult
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import javax.imageio.ImageIO
import kotlin.random.Random

class FilesTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun aPackageIsCopied() = runBlocking {
        val files = PickedFiles(folder.root.toPath().resolve("cache"))
        val content = "!<arch>\n".toByteArray() + Random(1).nextBytes(100_000)
        val file = folder.newFile("app_1_all.ipk").toPath()
        Files.write(file, content)
        val copy = files.copyPackage(file, 1 shl 20)
        Files.write(file, byteArrayOf(1))
        assertEquals("app_1_all.ipk", copy.name)
        assertEquals(content.size.toLong(), copy.size)
        assertArrayEquals(MessageDigest.getInstance("SHA-256").digest(content), copy.sha256)
        assertArrayEquals(content.copyOfRange(50_000, 50_504), copy.read(50_000, 504))
        copy.delete()
        assertEquals(0, Files.list(folder.root.toPath().resolve("cache")).use { it.count() })
        Files.write(file, content)
        assertThrows(PickedFiles.TooLargeException::class.java) { runBlocking { files.copyPackage(file, 1000) } }
        Files.write(file, "<html>".toByteArray())
        assertThrows(PickedFiles.NoPackageException::class.java) { runBlocking { files.copyPackage(file, 1000) } }
        Files.write(file, ByteArray(0))
        assertThrows(IOException::class.java) { runBlocking { files.copyPackage(file, 1000) } }
        assertEquals(0, Files.list(folder.root.toPath().resolve("cache")).use { it.count() })
        files.keep("x", byteArrayOf(1))
        files.clean()
        assertEquals(0, Files.list(folder.root.toPath().resolve("cache")).use { it.count() })
    }

    @Test
    fun resultsAreKept() = runBlocking {
        val store = FileResults(folder.root.toPath().resolve("data/results"))
        assertTrue(store.load().isEmpty())
        val all = listOf(JobResult(7, "install", "app", "1.0", true, null, null), JobResult(8, "remove", "ż", null, false, "opkg", "no"))
        store.save(all)
        assertEquals(all, store.load())
        Files.write(folder.root.toPath().resolve("data/results"), byteArrayOf(1, 2, 3))
        assertTrue(store.load().isEmpty())
    }

    private fun png(image: BufferedImage) = ByteArrayOutputStream().also { ImageIO.write(image, "png", it) }.toByteArray()

    /** Red at the top left, green at the top right, blue at the bottom left */
    private fun corners() = BufferedImage(60, 40, BufferedImage.TYPE_INT_RGB).apply {
        for (x in 0 until 60) for (y in 0 until 40)
            setRGB(x, y, (if (x < 30 && y < 20) Color.RED else if (y < 20) Color.GREEN else if (x < 30) Color.BLUE else Color.WHITE).rgb)
    }

    private fun jpeg(orientation: Int, little: Boolean): ByteArray {
        val plain = ByteArrayOutputStream().also { ImageIO.write(corners(), "jpeg", it) }.toByteArray()
        fun u16(v: Int) = if (little) byteArrayOf(v.toByte(), (v shr 8).toByte()) else byteArrayOf((v shr 8).toByte(), v.toByte())
        fun u32(v: Int) = if (little) u16(v) + u16(0) else u16(0) + u16(v)
        val tiff = (if (little) "II" else "MM").toByteArray() + u16(42) + u32(8) + u16(2) + u16(0x0100) + u16(3) + u32(1) + u16(9) + u16(0) +
            u16(0x0112) + u16(3) + u32(1) + u16(orientation) + u16(0) + u32(0)
        val segment = "Exif\u0000\u0000".toByteArray() + tiff
        val length = segment.size + 2
        return plain.copyOf(2) + byteArrayOf(0xFF.toByte(), 0xE1.toByte(), (length shr 8).toByte(), length.toByte()) + segment + plain.copyOfRange(2, plain.size)
    }

    private fun near(a: Color, rgb: Int): Boolean = Color(rgb).let { kotlin.math.abs(a.red - it.red) + kotlin.math.abs(a.green - it.green) + kotlin.math.abs(a.blue - it.blue) < 120 }

    @Test
    fun theRightWayUp() {
        // Where red, green and blue are: top left, top right, bottom left, bottom right
        val places = mapOf(
            1 to "RGBW", 2 to "GRWB", 3 to "WBGR", 4 to "BWRG", 5 to "RBGW", 6 to "BRWG", 7 to "WGBR", 8 to "GWRB",
        )
        val colors = mapOf('R' to Color.RED, 'G' to Color.GREEN, 'B' to Color.BLUE, 'W' to Color.WHITE)
        for ((orientation, wanted) in places) for (little in listOf(true, false)) {
            val image = Pictures.load(jpeg(orientation, little))
            assertEquals(if (orientation >= 5) 40 to 60 else 60 to 40, image.width to image.height)
            val w = image.width
            val h = image.height
            listOf(w / 4 to h / 4, 3 * w / 4 to h / 4, w / 4 to 3 * h / 4, 3 * w / 4 to 3 * h / 4).forEachIndexed { i, (x, y) ->
                assertTrue("$orientation $wanted $i", near(colors[wanted[i]]!!, image.getRGB(x, y)))
            }
        }
    }

    @Test
    fun noPicturesAndBrokenOnes() {
        val good = jpeg(6, true)
        for (bytes in listOf(ByteArray(0), "<svg/>".toByteArray(), png(corners()).copyOf(40))) assertThrows(IOException::class.java) { Pictures.load(bytes) }
        // Whatever is in there, it is a picture or an IOException
        val random = Random(1)
        repeat(3000) {
            val broken = good.copyOf()
            repeat(random.nextInt(1, 6)) { broken[random.nextInt(minOf(120, broken.size))] = random.nextInt().toByte() }
            Exif.orientation(broken).let { assertTrue(it in 1..8) }
            try {
                Pictures.load(broken)
            } catch (_: IOException) {
            }
        }
        // 60000 times 60000
        val huge = png(corners()).also { for (i in listOf(16, 20)) byteArrayOf(0, 0, 0xEA.toByte(), 0x60).copyInto(it, i) }
        assertThrows(IOException::class.java) { Pictures.load(huge) }
    }

    @Test
    fun aWallpaperIsCut() = runBlocking {
        val picture = corners()
        val data = Pictures.wallpaper(picture, Crop.middle(60, 40), 450, 450, 8L shl 20)
        val image = ImageIO.read(data.inputStream())
        assertEquals(450 to 450, image.width to image.height)
        assertTrue(near(Color.RED, image.getRGB(100, 100)) && near(Color.WHITE, image.getRGB(350, 350)))
        val noise = BufferedImage(450, 450, BufferedImage.TYPE_INT_RGB).apply { val r = Random(1); for (x in 0 until 450) for (y in 0 until 450) setRGB(x, y, r.nextInt()) }
        val best = Pictures.wallpaper(noise, Crop.middle(450, 450), 450, 450, 8L shl 20).size
        assertTrue(Pictures.wallpaper(noise, Crop.middle(450, 450), 450, 450, best - 1L).size < best)
        assertThrows(PickedFiles.TooLargeException::class.java) { runBlocking { Pictures.wallpaper(noise, Crop.middle(450, 450), 450, 450, 1000) } }
        Unit
    }

    @Test
    fun whatCutsTheConnection() {
        assertTrue(Cuts.byValue("wifi.powered", false) && Cuts.byAction("wifi.disconnect") && Cuts.byAction("wifi.forget"))
        assertFalse(Cuts.byValue("wifi.powered", true) || Cuts.byValue("display.aod", false) || Cuts.byAction("time.set"))
    }

    /** 400 million pixels in a few kilobytes */
    @Test
    fun aPreviewIsNotLargerThanAScreen() {
        fun png(side: Int) = java.io.ByteArrayOutputStream().also { javax.imageio.ImageIO.write(BufferedImage(side, side, BufferedImage.TYPE_BYTE_BINARY), "png", it) }.toByteArray()
        assertEquals(450, Pictures.preview(png(450))?.width)
        val bomb = png(20_000)
        assertTrue("${bomb.size}", bomb.size < 59_000)
        assertNull(Pictures.preview(bomb))
        assertNull(Pictures.preview("no picture".toByteArray()))
        assertNull(Pictures.preview(ByteArray(0)))
        assertNull(Pictures.preview(png(450).copyOf(40)))
    }

    @Test
    fun notWhatIsNoFile() = runBlocking {
        val pipe = folder.root.toPath().resolve("pipe")
        ProcessBuilder("mkfifo", pipe.toString()).start().waitFor()
        for (load in listOf<suspend () -> Any>({ Pictures.load(pipe) }, { PickedFiles(folder.root.toPath()).copyPackage(pipe, 1000) })) {
            try {
                load()
                org.junit.Assert.fail()
            } catch (_: java.io.IOException) {
            }
        }
    }
}
