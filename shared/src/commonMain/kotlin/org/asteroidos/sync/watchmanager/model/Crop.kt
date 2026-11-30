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
package org.asteroidos.sync.watchmanager.model

/**
 * The part of a picture that becomes the wallpaper. [zoom] 1 is the largest part of the shape of the
 * screen; [centerX] and [centerY] are pixels of the picture.
 */
data class Crop(val centerX: Float, val centerY: Float, val zoom: Float) {
    /** Within the picture */
    fun within(width: Int, height: Int, aspect: Float): Crop {
        val zoom = zoom.coerceIn(1f, MAX_ZOOM)
        val (w, h) = size(width, height, aspect, zoom)
        return Crop(centerX.coerceIn(w / 2, maxOf(w / 2, width - w / 2)), centerY.coerceIn(h / 2, maxOf(h / 2, height - h / 2)), zoom)
    }

    /** Left, top, right, bottom */
    fun rect(width: Int, height: Int, aspect: Float): FloatArray {
        val crop = within(width, height, aspect)
        val (w, h) = size(width, height, aspect, crop.zoom)
        return floatArrayOf(crop.centerX - w / 2, crop.centerY - h / 2, crop.centerX + w / 2, crop.centerY + h / 2)
    }

    companion object {
        const val MAX_ZOOM = 8f

        fun middle(width: Int, height: Int) = Crop(width / 2f, height / 2f, 1f)

        private fun size(width: Int, height: Int, aspect: Float, zoom: Float): Pair<Float, Float> {
            val w = minOf(width.toFloat(), height * aspect)
            return w / zoom to w / aspect / zoom
        }
    }
}
