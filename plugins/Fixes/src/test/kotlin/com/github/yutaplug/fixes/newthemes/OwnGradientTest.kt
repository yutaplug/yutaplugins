package com.github.yutaplug.fixes.newthemes

import com.github.yutaplug.fixes.ProtoMessage
import com.github.yutaplug.fixes.readablenames.NameContrast
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OwnGradientTest {
    private val sample = OwnGradient(listOf(0x5865F2, 0x000001, 0xEB459E), 135, 74, true)

    @Test
    fun savedAndReadBack() {
        val read = OwnGradient.parse(sample.value)!!
        assertEquals("dark;135;74;5865F2,000001,EB459E", sample.value)
        assertEquals(sample.value, read.value)
        assertEquals(sample.colors, read.colors)
        for (broken in listOf("", "dark", "dark;1;2;", "dark;x;2;FFFFFF", "dark;1;2;GGGGGG")) assertNull(broken, OwnGradient.parse(broken))
    }

    @Test
    fun limits() {
        val gradient = OwnGradient(listOf(1, 2, 3, 4, 5, 6), -90, 140, false)
        assertEquals(5, gradient.colors.size)
        assertEquals(270, gradient.angle)
        assertEquals(100, gradient.intensity)
        assertEquals(0, OwnGradient(listOf(1), 360, 0, false).angle)
    }

    @Test
    fun accountFormat() {
        for (gradient in listOf(sample, OwnGradient(listOf(0xFFFFFF), 0, 0, false))) {
            val read = OwnGradient.fromProto(ProtoMessage.read(gradient.toProto()), gradient.dark)!!
            assertEquals(gradient.value, read.value)
        }
        // Field 1 is text with its #, 3 the angle, 4 the intensity.
        val message = ProtoMessage.read(sample.toProto())
        assertEquals(listOf("#5865F2", "#000001", "#EB459E"), message.texts(1))
        assertEquals(135L, message.number(3))
        assertEquals(74L, message.number(4))
        assertNull(OwnGradient.fromProto(ProtoMessage.EMPTY, true))
    }

    @Test
    fun oneColorFillsIt() {
        val theme = OwnGradient(listOf(0x203040), 0, 50, true).theme
        assertEquals(2, theme.colors.size)
        assertEquals(theme.colors[0], theme.colors[1])
    }

    @Test
    fun readableColorsStay() {
        val theme = OwnGradient(listOf(0x48288C, 0x5865F2), 0, 100, true).theme
        assertEquals(OPAQUE or 0x48288C, theme.colors[0])
        assertEquals(OPAQUE or 0x5865F2, theme.colors[1])
    }

    /** At full intensity Discord's presets and an own gradient have the same layers; below it, stronger ones. */
    @Test
    fun intensity() {
        for (dark in listOf(true, false)) {
            for (surface in listOf(Surface.CHAT, Surface.SIDE, Surface.TABS, Surface.DEEP, Surface.FLOAT, Surface.NESTED, Surface.BAR)) {
                assertEquals(if (dark) surface.darkLayer else surface.lightLayer, surface.layer(dark, 0f), 0.0001f)
                assertTrue(surface.layer(dark, 1f) > surface.layer(dark, 0.5f))
                assertTrue(surface.layer(dark, 1f) <= 1f)
            }
        }
        // The web client's light `low` at base_mix 0, and its dark one with a fifth less let through.
        assertEquals(0.75f, Surface.CHAT.layer(false, 1f), 0.001f)
        assertEquals(1f - 0.8f * 0.2f, Surface.CHAT.layer(true, 1f), 0.001f)
    }

    @Test
    fun textIsReadableOnAnyColors() {
        val extremes = listOf(0x000000, 0xFFFFFF, 0xFF0000, 0x00FF00, 0x0000FF, 0xFFFF00, 0x00FFFF, 0xFF00FF, 0x808080)
        for (dark in listOf(true, false)) {
            val body = NameContrast.brightness(OPAQUE or if (dark) 0xDCDDDE else 0x2E3338)
            for (intensity in listOf(0, 74, 100)) {
                for (first in extremes) for (second in extremes) {
                    val theme = OwnGradient(listOf(first, second), 0, intensity, dark).theme
                    val look = Look(if (dark) BaseTheme.ASH else BaseTheme.LIGHT, theme)
                    val layer = look.backdropLayer()
                    var at = 0f
                    while (at <= 1f) {
                        val chat = mix(theme.colorAt(at), layer, (layer ushr 24) / 255f)
                        val ratio = NameContrast.ratio(body, NameContrast.brightness(chat))
                        assertTrue("${Integer.toHexString(first)} to ${Integer.toHexString(second)} at $at: $ratio", ratio >= 6.0)
                        at += 0.1f
                    }
                    val popup = NameContrast.brightness(look.color(Surface.FLOAT))
                    assertTrue(NameContrast.ratio(body, popup) >= 4.5)
                }
            }
        }
    }

    @Test
    fun everyChangeIsAnotherLook() {
        fun key(gradient: OwnGradient) = Look(BaseTheme.ASH, gradient.theme).key
        assertEquals(key(sample), key(OwnGradient.parse(sample.value)!!))
        assertNotEquals(key(sample), key(sample.with(intensity = 75)))
        assertNotEquals(key(sample), key(sample.with(angle = 90)))
        assertNotEquals(key(sample), key(sample.with(colors = listOf(0x5865F2))))
        assertEquals("ASH/22", Look(BaseTheme.ASH, NitroTheme.byId(22)).key)
        assertEquals("ASH/-1", Look(BaseTheme.ASH, null).key)
    }
}
