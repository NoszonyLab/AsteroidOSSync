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
package org.asteroidos.sync.watchmanager.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.asteroidos.sync.watchmanager.protocol.Cbor
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import org.asteroidos.sync.watchmanager.protocol.Item
import org.asteroidos.sync.watchmanager.protocol.Schema
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/** A watch for the screens */
class SampleHost(zones: List<Item> = sampleZones, private val onPick: (Schema.Field) -> Unit = {}) : FieldHost {
    val set = ArrayList<Pair<String, Any>>()
    val acted = ArrayList<Pair<String, Map<String, Any?>>>()
    val picked = ArrayList<String>()
    val lists = mapOf(
        "faces" to listOf(
            "Default Digital", "Analog 70s Classic", "Circle Shades", "Digital Outfit", "Numerals Duo Synth", "Analog Aviator",
            "Bold Hour Bebas", "Analog Nordic", "Digital Rings",
        ).mapIndexed { i, label -> Item("%03d".format(i), label, preview = true) },
        "wallpapers" to List(6) { Item("system/$it", "Flatmesh $it", preview = true) },
        "zones" to zones,
        "networks" to listOf(
            Item("a", "Home", state = "connected", strength = 80, secure = true),
            Item("b", "Cafe", state = "available", strength = 40),
        ),
    )

    override fun set(key: String, value: Any) {
        set += key to value
    }

    override fun act(key: String, arguments: Map<String, Any?>) {
        acted += key to arguments
    }

    override fun items(list: String) = MutableStateFlow(lists[list])
    override fun reload(list: String) = Unit
    override fun pick(field: Schema.Field) {
        picked += field.key
        onPick(field)
    }

    override suspend fun preview(list: String, id: String): ImageBitmap =
        id.filter { it.isDigit() }.toInt().let { if (list == "wallpapers") wallpaper(it) else dial(it) }
}

/** 30 November 2026, 18:46 UTC */
const val SAMPLE_NOW = 1796064360000L

/** Some of every region, as a watch lists them */
val sampleZones = listOf(
    "Africa/Cairo", "Africa/Johannesburg", "Africa/Lagos", "Africa/Nairobi", "America/Argentina/Buenos_Aires", "America/Bogota", "America/Chicago",
    "America/Denver", "America/Halifax", "America/Los_Angeles", "America/Mexico_City", "America/New_York", "America/Sao_Paulo", "America/St_Johns",
    "America/Toronto", "Antarctica/Vostok", "Asia/Dubai", "Asia/Kathmandu", "Asia/Kolkata", "Asia/Shanghai", "Asia/Singapore", "Asia/Tokyo",
    "Atlantic/Azores", "Atlantic/Reykjavik", "Australia/Adelaide", "Australia/Sydney", "Europe/Berlin", "Europe/Kyiv", "Europe/Lisbon",
    "Europe/London", "Europe/Madrid", "Europe/Paris", "Europe/Prague", "Europe/Vilnius", "Europe/Warsaw", "Indian/Maldives", "Pacific/Auckland",
    "Pacific/Honolulu", "Etc/UTC", "Mars/Olympus_Mons",
).map { Item(it, it) }

fun dial(seed: Int): ImageBitmap {
    val bitmap = Bitmap.createBitmap(192, 192, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    canvas.drawColor(Color.HSVToColor(floatArrayOf(seed * 40f, 0.7f, 0.25f)))
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.HSVToColor(floatArrayOf(seed * 40f, 0.4f, 1f))
        strokeWidth = 6f
    }
    repeat(12) {
        val angle = it * Math.PI / 6
        canvas.drawLine(
            (96 + 74 * cos(angle)).toFloat(), (96 + 74 * sin(angle)).toFloat(),
            (96 + 88 * cos(angle)).toFloat(), (96 + 88 * sin(angle)).toFloat(), paint,
        )
    }
    canvas.drawLine(96f, 96f, 96f, 40f, paint)
    canvas.drawLine(96f, 96f, 96f + 36, 96f + 20f * (seed % 3), paint)
    return bitmap.asImageBitmap()
}

/** A mesh of triangles whose colours go from one corner to the other */
fun wallpaper(seed: Int, size: Int = 192): ImageBitmap {
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val paint = Paint()
    val random = Random(seed)
    val count = 7
    val step = size.toFloat() / (count - 1)
    val corner = Array(count + 2) { y ->
        Array(count + 2) { x ->
            PointF((x - 0.5f + random.nextFloat() * 0.7f - 0.35f) * step, (y - 0.5f + random.nextFloat() * 0.7f - 0.35f) * step)
        }
    }
    for (y in 0..count) for (x in 0..count) for (half in 0..1) {
        val ends = listOf(corner[y][x + 1], corner[y + 1][x], if (half == 0) corner[y][x] else corner[y + 1][x + 1])
        val way = ((x + y).toFloat() / (2 * count)).coerceIn(0f, 1f)
        val hue = (seed * 55f + 190 + 70 * way) % 360
        paint.color = Color.HSVToColor(floatArrayOf(hue, 0.75f - 0.2f * way, 0.4f + 0.4f * way + random.nextFloat() * 0.15f))
        canvas.drawPath(Path().apply {
            moveTo(ends[0].x, ends[0].y)
            lineTo(ends[1].x, ends[1].y)
            lineTo(ends[2].x, ends[2].y)
            close()
        }, paint)
    }
    return bitmap.asImageBitmap()
}

private fun bool(key: String, label: String, value: Any?, vararg more: Pair<String, Any?>) =
    mapOf("key" to key, "type" to "bool", "label" to label, "value" to value) + more

private fun options(vararg ids: String) = ids.map { mapOf("id" to it, "label" to it.replaceFirstChar(Char::uppercase)) }

private val network = mapOf("key" to "id", "type" to "item", "label" to "Network", "list" to "networks")
private val password = mapOf("key" to "pass", "type" to "secret", "label" to "Password", "min" to 5, "max" to 64, "opt" to true)

val sampleSchema: Schema by lazy { Schema.of(Cbor.decode(Cbor.encode(sampleBody))) }

val sampleBody: Map<String, Any?> =
            mapOf(
                "pages" to listOf(
                    mapOf("id" to "display", "label" to "Display", "fields" to listOf(
                        mapOf("key" to "display.brightness", "type" to "int", "label" to "Brightness", "value" to 60, "min" to 10, "max" to 100, "step" to 10, "unit" to "%"),
                        bool("display.auto_brightness", "Automatic brightness", true),
                        bool("display.aod", "Always on Display", true),
                        mapOf("key" to "display.burn_in", "type" to "enum", "label" to "Burn-in", "value" to "medium", "options" to options("off", "low", "medium", "high")),
                        bool("display.tilt_to_wake", "Tilt to wake", true),
                        bool("display.tap_to_wake", "Tap to wake", null, "avail" to false),
                        mapOf("key" to "display.future", "type" to "hologram", "label" to "Hologram", "value" to 1))),
                    mapOf("id" to "nightstand", "label" to "Nightstand", "fields" to listOf(
                        bool("nightstand.enabled", "Enabled", false),
                        bool("nightstand.aod", "AOD", true, "if" to "nightstand.enabled"),
                        mapOf("key" to "nightstand.face", "type" to "item", "list" to "faces", "label" to "Face", "value" to "002"))),
                    mapOf("id" to "quickpanel", "label" to "Quick panel", "fields" to listOf(
                        mapOf("key" to "quickpanel.fixed", "type" to "order", "label" to "Fixed row", "value" to listOf("lockButton", "settingsButton"),
                            "min" to 2, "max" to 2, "options" to options("lockButton", "settingsButton", "musicButton", "flashlightButton")),
                        mapOf("key" to "quickpanel.slider", "type" to "order", "label" to "Sliding row", "value" to listOf("musicButton", "flashlightButton"),
                            "min" to 0, "max" to 4, "options" to options("lockButton", "settingsButton", "musicButton", "flashlightButton")),
                        bool("quickpanel.on.lockButton", "Lock", true),
                        bool("quickpanel.battery_bottom", "Battery", true))),
                    mapOf("id" to "wallpaper", "label" to "Wallpaper", "fields" to listOf(
                        mapOf("key" to "wallpaper.current", "type" to "item", "list" to "wallpapers", "label" to "Wallpaper", "value" to "system/2"))),
                    mapOf("id" to "face", "label" to "Face", "fields" to listOf(
                        mapOf("key" to "face.current", "type" to "item", "list" to "faces", "label" to "Face", "value" to "008"))),
                    mapOf("id" to "time", "label" to "Time", "fields" to listOf(
                        mapOf("key" to "time.now", "type" to "text", "label" to "Time", "value" to "12:34", "ro" to true),
                        mapOf("key" to "time.set", "type" to "action", "label" to "Set", "value" to null, "args" to listOf(
                            mapOf("key" to "hour", "type" to "int", "label" to "Hour", "min" to 0, "max" to 23, "step" to 1),
                            mapOf("key" to "minute", "type" to "int", "label" to "Minute", "min" to 0, "max" to 59, "step" to 1))))),
                    mapOf("id" to "timezone", "label" to "Time zone", "fields" to listOf(
                        mapOf("key" to "timezone.name", "type" to "item", "list" to "zones", "label" to "Zone", "value" to "Europe/Warsaw"))),
                    mapOf("id" to "wifi", "label" to "Wi-Fi", "fields" to listOf(
                        bool("wifi.powered", "Wi-Fi", true),
                        mapOf("key" to "wifi.network", "type" to "text", "label" to "Network", "value" to "Home", "ro" to true),
                        mapOf("key" to "wifi.connect", "type" to "action", "label" to "Connect", "value" to null, "args" to listOf(network, password)),
                        mapOf("key" to "wifi.disconnect", "type" to "action", "label" to "Disconnect", "value" to null),
                        mapOf("key" to "wifi.forget", "type" to "action", "label" to "Forget", "value" to null, "confirm" to true, "args" to listOf(network)))),
                    mapOf("id" to "power", "label" to "Power", "fields" to listOf(
                        mapOf("key" to "power.reboot", "type" to "action", "label" to "Reboot", "value" to null, "confirm" to true),
                        mapOf("key" to "power.off", "type" to "action", "label" to "Power off", "value" to null, "confirm" to true))),
                    mapOf("id" to "about", "label" to "About", "fields" to listOf(
                        mapOf("key" to "about.codename", "type" to "text", "label" to "Codename", "value" to "fresh", "ro" to true),
                        mapOf("key" to "about.serial", "type" to "text", "label" to "Serial", "value" to null, "ro" to true, "avail" to false))),
                    mapOf("id" to "gestures", "label" to "Gestures", "fields" to listOf(bool("gestures.new", "Something new", false))),
                    mapOf("id" to "empty", "label" to "Nothing that is known", "fields" to listOf(mapOf("key" to "x", "type" to "hologram", "label" to "x"))),
                ),
            )

fun string(id: StringResource, vararg arguments: Any): String = runBlocking { getString(id, *arguments) }
