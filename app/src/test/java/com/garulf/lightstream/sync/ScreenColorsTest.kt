package com.garulf.lightstream.sync

import java.nio.ByteBuffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class ScreenColorsTest {
    private val corners = ScreenColors(listOf(Zone(-1f, 1f), Zone(1f, 1f), Zone(-1f, -1f), Zone(1f, -1f)))

    private fun read(pixel: (Int, Int) -> Int): IntArray {
        val pixels = ByteBuffer.allocate(7 + 20 * 112)
        pixels.position(7)
        for (y in 0..19) for (x in 0..19) {
            val i = 7 + 112 * y + x * 5
            val color = pixel(x, y)
            pixels.putInt(i, (color shl 8) or 0xff)
        }
        return corners.sample(pixels, 20, 20, 112, 5)
    }

    @Test fun mapsPaddedRgbaToTheFourCornersAndIgnoresLetterboxing() {
        val frame = read { x, y ->
            when {
                y !in 3..16 -> 0
                x < 10 && y < 10 -> 0xff0000
                x >= 10 && y < 10 -> 0x00ff00
                x < 10 -> 0x0000ff
                else -> 0xabcdef
            }
        }
        assertArrayEquals(intArrayOf(0xff0000, 0x00ff00, 0x0000ff, 0xabcdef), frame)
    }

    @Test fun cropsPillarboxingButPreservesDarkSideOfPicture() {
        assertArrayEquals(IntArray(4) { 0x454545 }, read { x, _ -> if (x in 3..16) 0x454545 else 0 })
        assertArrayEquals(intArrayOf(0, 255, 0, 255), read { x, _ -> if (x < 10) 0 else 255 })
        assertArrayEquals(IntArray(4), read { _, _ -> 0 })
    }

    @Test fun scalesAndSmoothsColorsWithoutMixingChannels() {
        val fader = ColorFader(2)
        val tuning = Tuning(50, Response.FAST)
        val targets = intArrayOf(0xff0000, 0x00ff00)
        assertArrayEquals(intArrayOf(0x6c0000, 0x006c00), fader.next(targets, tuning))
        repeat(20) { fader.next(targets, tuning) }
        assertArrayEquals(intArrayOf(0x800000, 0x008000), fader.next(targets, tuning))
        repeat(20) { fader.next(targets, Tuning(0)) }
        assertEquals(0, fader.next(targets, Tuning(0)).first())
    }
}
