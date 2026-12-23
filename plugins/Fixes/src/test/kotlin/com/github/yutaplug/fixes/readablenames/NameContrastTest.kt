package com.github.yutaplug.fixes.readablenames

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NameContrastTest {
    private fun rgb(value: Int) = value or -0x1000000

    private fun contrast(color: Int, background: Int) =
        NameContrast.ratio(NameContrast.brightness(color), NameContrast.brightness(background))

    @Test
    fun knownRatios() {
        assertEquals(21.0, contrast(rgb(0xFFFFFF), rgb(0x000000)), 0.01)
        assertEquals(1.0, contrast(rgb(0x5865F2), rgb(0x5865F2)), 0.0001)
        assertEquals(4.54, contrast(rgb(0x767676), rgb(0xFFFFFF)), 0.01)
    }

    @Test
    fun readableColorsStay() {
        val dark = NameContrast.brightness(rgb(0x36393F))
        assertEquals(rgb(0xFFFFFF), NameContrast.readable(rgb(0xFFFFFF), dark, 4.5))
        assertEquals(rgb(0xF1C40F), NameContrast.readable(rgb(0xF1C40F), dark, 4.5))
    }

    @Test
    fun everyColorBecomesReadableAndThenStays() {
        val colors = intArrayOf(0x000000, 0x000001, 0x0000FF, 0x200000, 0x36393F, 0x808080, 0x71368A, 0xFF0000, 0xFFFF00, 0xFFFFFF)
        // Discord's dark, black and light themes, and the middle greys and colors a picture can come out as.
        val backgrounds = intArrayOf(0x36393F, 0x000000, 0xFFFFFF, 0x757575, 0x777777, 0xA08060, 0x4080C0)
        for (background in backgrounds) {
            val behind = NameContrast.brightness(rgb(background))
            for (wanted in doubleArrayOf(2.0, 3.0, 4.5)) {
                for (color in colors) {
                    val result = NameContrast.readable(rgb(color), behind, wanted)
                    val name = "${Integer.toHexString(color)} on ${Integer.toHexString(background)} at $wanted"
                    assertTrue(name, contrast(result, rgb(background)) >= wanted)
                    assertEquals(name, result, NameContrast.readable(result, behind, wanted))
                }
            }
        }
    }

    @Test
    fun veryHighGoesAsFarAsItCan() {
        // Discord's dark, black and light themes have room for 7.
        for (background in intArrayOf(0x36393F, 0x000000, 0xFFFFFF)) {
            val behind = NameContrast.brightness(rgb(background))
            for (color in intArrayOf(0x000000, 0x0000FF, 0x71368A, 0x808080, 0xFF0000, 0xFFFF00, 0xFFFFFF)) {
                val result = NameContrast.readable(rgb(color), behind, 7.0)
                val name = "${Integer.toHexString(color)} on ${Integer.toHexString(background)}"
                assertTrue(name, contrast(result, rgb(background)) >= 7.0)
                assertEquals(name, result, NameContrast.readable(result, behind, 7.0))
            }
        }
        // A middle grey has none: white or black, and it stays that.
        val white = NameContrast.readable(rgb(0x71368A), NameContrast.brightness(rgb(0x707070)), 7.0)
        assertEquals(rgb(0xFFFFFF), white)
        assertEquals(white, NameContrast.readable(white, NameContrast.brightness(rgb(0x707070)), 7.0))
        val black = NameContrast.readable(rgb(0x71368A), NameContrast.brightness(rgb(0x808080)), 7.0)
        assertEquals(rgb(0x000000), black)
        assertEquals(black, NameContrast.readable(black, NameContrast.brightness(rgb(0x808080)), 7.0))
    }

    @Test
    fun hueStays() {
        // Dark red on black: a stronger red, not a pale one.
        val red = NameContrast.readable(rgb(0x300000), 0.0, 3.0)
        assertTrue((red shr 16) and 0xFF > 0x80)
        assertEquals(0, red and 0xFFFF)
        // Blue can't be brighter than full blue without getting paler, equally in red and green.
        val blue = NameContrast.readable(rgb(0x0000FF), NameContrast.brightness(rgb(0x36393F)), 3.0)
        assertEquals(0xFF, blue and 0xFF)
        assertEquals((blue shr 16) and 0xFF, (blue shr 8) and 0xFF)
        // Yellow on white gets darker.
        val yellow = NameContrast.readable(rgb(0xFFFF00), 1.0, 3.0)
        assertEquals(0, yellow and 0xFF)
        assertEquals((yellow shr 16) and 0xFF, (yellow shr 8) and 0xFF)
    }

    @Test
    fun alphaStays() {
        assertEquals(0x40, NameContrast.readable(0x40000000, 0.0, 4.5) ushr 24)
    }
}
