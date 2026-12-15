package com.garulf.lightstream.sync

import java.nio.ByteBuffer
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class Zone(val x: Float, val z: Float)

enum class Response(val title: String, val blend: Float) {
    CALM("Calm", .13f), BALANCED("Balanced", .38f), FAST("Fast", .85f)
}

data class Tuning(val brightness: Int = 80, val response: Response = Response.BALANCED)

class ScreenColors(private val zones: List<Zone>) {
    fun sample(pixels: ByteBuffer, width: Int, height: Int, rowStride: Int, pixelStride: Int): IntArray {
        val start = pixels.position()
        fun lit(x: Int, y: Int): Boolean {
            val i = start + y * rowStride + x * pixelStride
            return (0..2).any { (pixels.get(i + it).toInt() and 255) > 12 }
        }

        // Crop only matching dark borders, so a shadow on one side stays on that side.
        var top = 0
        while (top < height / 5 && (0 until width step 3).none {
                lit(it, top) || lit(it, height - 1 - top)
            }) top++
        var left = 0
        while (left < width / 5 && (top until height - top step 3).none {
                lit(left, it) || lit(width - 1 - left, it)
            }) left++

        val w = width - 2 * left
        val h = height - 2 * top
        val dx = (w * .36f).roundToInt().coerceAtLeast(1)
        val dy = (h * .44f).roundToInt().coerceAtLeast(1)
        return IntArray(zones.size) { index ->
            val zone = zones[index]
            val x0 = left + ((zone.x.coerceIn(-1f, 1f) + 1f) * .5f * (w - dx)).roundToInt()
            val y0 = top + ((1f - zone.z.coerceIn(-1f, 1f)) * .5f * (h - dy)).roundToInt()
            var r = 0L
            var g = 0L
            var b = 0L
            for (y in y0 until y0 + dy) {
                var i = start + y * rowStride + x0 * pixelStride
                repeat(dx) {
                    val red = pixels.get(i).toInt() and 255
                    val green = pixels.get(i + 1).toInt() and 255
                    val blue = pixels.get(i + 2).toInt() and 255
                    r += red * red
                    g += green * green
                    b += blue * blue
                    i += pixelStride
                }
            }
            val count = (dx * dy).toDouble()
            fun average(total: Long) = sqrt(total / count).roundToInt()
            (average(r) shl 16) or (average(g) shl 8) or average(b)
        }
    }
}

class ColorFader(size: Int) {
    private val levels = FloatArray(size * 3)

    fun next(colors: IntArray, tuning: Tuning): IntArray {
        val gain = tuning.brightness.coerceIn(0, 100) / 100f
        val blend = tuning.response.blend
        return IntArray(colors.size) { index ->
            var result = 0
            repeat(3) { component ->
                val offset = index * 3 + component
                val shift = component * 8
                val target = ((colors[index] shr shift) and 255) * gain
                levels[offset] += (target - levels[offset]) * blend
                result = result or (levels[offset].roundToInt() shl shift)
            }
            result
        }
    }
}
