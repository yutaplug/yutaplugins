package com.github.yutaplug.fixes.newthemes

import com.github.yutaplug.fixes.ProtoMessage
import com.github.yutaplug.fixes.readablenames.NameContrast
import java.util.Locale

/**
 * A gradient the user made: newer Discord's "Custom Theme" (`client_theme_settings.custom_user_theme_settings` of the
 * settings protobuf, which needs Nitro there). Its rules are the web client's: 1 to 5 [colors] (`0xRRGGBB`) spread
 * evenly, an [angle] in CSS degrees, and an [intensity] (`base_mix`, 0 to 100, 74 at first): the higher, the more of the
 * gradient shows. It's light or [dark] like Discord's own Nitro themes, by the theme saved next to it.
 */
internal class OwnGradient(colors: List<Int>, angle: Int, intensity: Int, val dark: Boolean) {
    val colors: List<Int> = colors.take(MAX_COLORS).map { it and 0xFFFFFF }
    val angle: Int = ((angle % 360) + 360) % 360
    val intensity: Int = Math.max(0, Math.min(100, intensity))

    /** How it's saved on this device; the same for the same gradient. */
    val value: String =
        (if (dark) DARK else LIGHT) + ";" + this.angle + ";" + this.intensity + ";" + this.colors.joinToString(",") { hex(it) }

    /** The gradient as New themes draws it, in colors text can be read on. */
    val theme: NitroTheme by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val fade = 1f - this.intensity / 100f
        val chat = Surface.CHAT.layer(dark, fade)
        // One color fills it all, but a gradient needs two.
        val picked = if (this.colors.size == 1) listOf(this.colors[0], this.colors[0]) else this.colors
        val drawn = IntArray(picked.size)
        val stops = FloatArray(picked.size)
        var i = 0
        while (i < drawn.size) {
            drawn[i] = readable(picked[i], dark, chat)
            stops[i] = i.toFloat() / (drawn.size - 1)
            i++
        }
        NitroTheme(ID, "Custom", dark, this.angle.toFloat(), 0.5f, drawn, stops, fade, value)
    }

    /** As the body of `custom_user_theme_settings`. Zeros are left out and the stops stay empty, as Discord writes it. */
    fun toProto(): ByteArray {
        var out = ByteArray(0)
        for (color in colors) out += ProtoMessage.text(PROTO_COLORS, "#" + hex(color))
        if (angle != 0) out += ProtoMessage.varint(PROTO_ANGLE, angle.toLong())
        if (intensity != 0) out += ProtoMessage.varint(PROTO_MIX, intensity.toLong())
        return out
    }

    fun with(
        colors: List<Int> = this.colors,
        angle: Int = this.angle,
        intensity: Int = this.intensity,
        dark: Boolean = this.dark,
    ) = OwnGradient(colors, angle, intensity, dark)

    companion object {
        /** Where a Nitro theme's id is saved, this stands for the user's own gradient. */
        const val ID = -2

        const val MAX_COLORS = 5

        /** What the editor starts with: Discord's blurple and pink, at newer Discord's first intensity. */
        val FIRST = OwnGradient(listOf(0x5865F2, 0xEB459E), 135, 74, true)

        /** 126.21's muted text in its dark theme (`primary_dark_330`), and the brightest color it can be read on. */
        private const val DARK_MUTED = 0xA3A6AA
        private val BRIGHTEST = (NameContrast.brightness(OPAQUE or DARK_MUTED) + 0.05) / 4.5 - 0.05

        /**
         * The darkest color for the light theme: its text reads at 6.7:1 there, its grey text at 3.9:1 and its muted
         * text at 3:1, which is better than on Discord's own Sunrise.
         */
        private const val DARKEST = 0.5

        private const val DARK = "dark"
        private const val LIGHT = "light"
        private const val PROTO_COLORS = 1
        private const val PROTO_ANGLE = 3
        private const val PROTO_MIX = 4

        fun hex(color: Int): String = String.format(Locale.ROOT, "%06X", color and 0xFFFFFF)

        /** From [value], or null when there's none. */
        fun parse(value: String): OwnGradient? {
            val parts = value.split(';')
            if (parts.size != 4) return null
            val colors = colorsOf(parts[3].split(','))
            val angle = parts[1].toIntOrNull() ?: return null
            val intensity = parts[2].toIntOrNull() ?: return null
            return if (colors.isEmpty()) null else OwnGradient(colors, angle, intensity, parts[0] == DARK)
        }

        /** From the account's `custom_user_theme_settings`, or null without a color in it. */
        fun fromProto(settings: ProtoMessage, dark: Boolean): OwnGradient? {
            val colors = colorsOf(settings.texts(PROTO_COLORS))
            if (colors.isEmpty()) return null
            return OwnGradient(colors, (settings.number(PROTO_ANGLE) ?: 0L).toInt(), (settings.number(PROTO_MIX) ?: 0L).toInt(), dark)
        }

        private fun colorsOf(texts: List<String>): List<Int> {
            val out = ArrayList<Int>()
            for (text in texts) {
                val digits = if (text.startsWith("#")) text.substring(1) else text
                if (digits.length != 6) continue
                out.add(digits.toIntOrNull(16) ?: continue)
            }
            return out
        }

        /**
         * [color] itself when text can be read on it under the chat's layer (black or white, as opaque as [chat]), or
         * as little darker (lighter in the light theme) as that takes: Discord's own Nitro themes are all picked to be
         * readable, but white behind the dark theme's text isn't. Panels have a stronger layer than the chat.
         */
        private fun readable(color: Int, dark: Boolean, chat: Float): Int {
            val layer = if (dark) 0x000000 else 0xFFFFFF
            if (canRead(mix(color, layer, chat), dark)) return OPAQUE or color
            var tooLittle = 0f
            var enough = 1f
            var step = 0
            while (step++ < 10) {
                val middle = (tooLittle + enough) / 2f
                if (canRead(mix(mix(color, layer, middle), layer, chat), dark)) enough = middle else tooLittle = middle
            }
            return mix(color, layer, enough)
        }

        private fun canRead(background: Int, dark: Boolean): Boolean {
            val brightness = NameContrast.brightness(background)
            return if (dark) brightness <= BRIGHTEST else brightness >= DARKEST
        }
    }
}
