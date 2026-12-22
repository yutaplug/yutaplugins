package com.github.yutaplug.fixes.newthemes

/**
 * Newer Discord's four base themes. [setting] is their name in the account's legacy settings (`theme`), [proto] their
 * value in `PreloadedUserSettings.appearance.theme`. The colors are the web client's tokens for each theme:
 * `background-base-low` (the chat), `-lower` (the channel list), `-lowest` (the server list) and
 * `background-surface-high`, `-higher` and `-highest` (popups and cards). [field] is the chat box. Its own token,
 * `chat-background-default`, is made for a chat in `-lower`: on the chat's color here it was 2 or 3 steps away and
 * hardly showed. Ash and Dark take the surface that's as far from their chat as newer Discord's box is from its own
 * (8 or 9 steps), and Light a box darker than the chat, like 126.21's.
 */
internal enum class BaseTheme(
    val label: String,
    val setting: String,
    val proto: Int,
    val dark: Boolean,
    val low: Int,
    val lower: Int,
    val lowest: Int,
    val field: Int,
    val high: Int,
    val higher: Int,
    val highest: Int,
) {
    LIGHT("Light", "light", 2, false, 0xfbfbfb, 0xfbfbfb, 0xf3f3f4, 0xf3f3f4, 0xffffff, 0xffffff, 0xffffff),
    ASH("Ash", "dark", 1, true, 0x36373e, 0x323339, 0x2c2d32, 0x3f4048, 0x393a41, 0x3d3d45, 0x3f4048),
    DARK("Dark", "darker", 3, true, 0x202024, 0x1a1a1e, 0x121214, 0x28282d, 0x242429, 0x28282d, 0x2c2d32),
    ONYX("Onyx", "midnight", 4, true, 0x000000, 0x000000, 0x000000, 0x101013, 0x0a0a0c, 0x121214, 0x17181b),
    ;

    /**
     * The theme Discord 126.21 itself is given. It only knows light, dark and its own black one, `pureEvil`, which
     * Onyx gets: where the colors can't be changed, that keeps Onyx black.
     */
    val legacy: String
        get() = when (this) {
            LIGHT -> "light"
            ONYX -> "pureEvil"
            else -> "dark"
        }

    companion object {
        /** From a legacy settings name; 126.21's own black theme counts as Onyx, anything unknown as Ash. */
        fun fromSetting(name: String?): BaseTheme = when (name) {
            "light" -> LIGHT
            "darker" -> DARK
            "midnight", "pureEvil" -> ONYX
            else -> ASH
        }

        /** From the settings protobuf (0, unset, is Discord's default: Ash). */
        fun fromProto(value: Long): BaseTheme {
            for (theme in values()) if (theme.proto.toLong() == value) return theme
            return ASH
        }
    }
}

/**
 * A Nitro theme (`background_gradient_preset_id`): a gradient drawn behind the app, light or dark, as newer Discord
 * defines it. [stops] are fractions along the gradient line, [angle] is in CSS degrees (0 up, turning clockwise), and
 * [midpoint] is where along the line its middle color is taken, for surfaces that can't show the gradient. [fade] is how
 * much of it is hidden (0 for all of these; an [OwnGradient] can have more), and [key] tells two themes apart.
 */
internal class NitroTheme(
    val id: Int,
    val name: String,
    val dark: Boolean,
    val angle: Float,
    val midpoint: Float,
    val colors: IntArray,
    val stops: FloatArray,
    val fade: Float = 0f,
    val key: String = id.toString(),
) {
    /** The gradient's color at [fraction] along its line, opaque. */
    fun colorAt(fraction: Float): Int {
        if (fraction <= stops[0]) return colors[0] or OPAQUE
        var i = 1
        while (i < stops.size) {
            if (fraction <= stops[i]) {
                val span = stops[i] - stops[i - 1]
                val t = if (span <= 0f) 1f else (fraction - stops[i - 1]) / span
                return mix(colors[i - 1], colors[i], t)
            }
            i++
        }
        return colors[colors.size - 1] or OPAQUE
    }

    companion object {
        /** In the order newer Discord lists them: Blurple Twilight, the dark ones, then the light ones. */
        val ALL: List<NitroTheme> = listOf(
            nitro(22, "Blurple Twilight", true, 47.61f, 50, 0x2c3fe7, 11.18f, 0x261d83, 64.54f),
            nitro(8, "Sunset", true, 141.68f, 35, 0x48288c, 27.57f, 0xdb7f4b, 71.25f),
            nitro(
                9, "Chroma Glow", true, 128.92f, 15,
                0x0eb5bf, 3.94f, 0x4c0ce0, 26.1f, 0xa308a7, 39.82f, 0x9a53ff, 56.89f, 0x218be0, 76.45f,
            ),
            nitro(
                10, "Forest", true, 162.27f, 50,
                0x142215, 11.2f, 0x2d4d39, 29.93f, 0x454c32, 48.64f, 0x5a7c58, 67.85f, 0xa98e4b, 83.54f,
            ),
            nitro(11, "Crimson Moon", true, 64.92f, 30, 0x950909, 16.17f, 0x000000, 72f),
            nitro(12, "Midnight Blurple", true, 48.17f, 24, 0x5348ca, 11.21f, 0x140730, 61.92f),
            nitro(13, "Mars", true, 170.82f, 50, 0x895240, 14.61f, 0x8f4343, 74.62f),
            nitro(14, "Dusk", true, 180f, 50, 0x665069, 12.84f, 0x91a3d1, 85.99f),
            nitro(15, "Under the Sea", true, 179.14f, 50, 0x647962, 1.91f, 0x588575, 48.99f, 0x6a8482, 96.35f),
            nitro(
                17, "Retro Storm", true, 148.71f, 61,
                0x3a7ca1, 5.64f, 0x58579a, 26.38f, 0x58579a, 49.92f, 0x3a7ca1, 73.12f,
            ),
            nitro(18, "Neon Nights", true, 180f, 50, 0x01a89e, 0f, 0x7d60ba, 50f, 0xb43898, 100f),
            nitro(20, "Strawberry Lemonade", true, 161.03f, 32, 0xaf1a6c, 18.79f, 0xc26b20, 49.76f, 0xe7a525, 80.72f),
            nitro(
                21, "Aurora", true, 239.16f, 34,
                0x062053, 10.39f, 0x191fbb, 26.87f, 0x13929a, 48.31f, 0x218573, 64.98f, 0x051a81, 92.5f,
            ),
            nitro(19, "Sepia", true, 69.98f, 50, 0x857664, 14.14f, 0x5b4421, 60.35f),
            nitro(0, "Mint Apple", false, 180f, 27, 0x56b69f, 6.15f, 0x63bc61, 48.7f, 0x9eca67, 93.07f),
            nitro(1, "Citrus Sherbert", false, 180f, 27, 0xf3b336, 31.1f, 0xee8558, 67.09f),
            nitro(
                2, "Retro Raincloud", false, 148.71f, 50,
                0x3a7ca1, 5.64f, 0x7f7eb9, 26.38f, 0x7f7eb9, 49.92f, 0x3a7ca1, 73.12f,
            ),
            nitro(3, "Hanami", false, 38.08f, 50, 0xefaab3, 3.56f, 0xefd696, 35.49f, 0xa6daa2, 68.78f),
            nitro(4, "Sunrise", false, 154.19f, 50, 0x9f4175, 8.62f, 0xc49064, 48.07f, 0xa6953d, 76.04f),
            nitro(5, "Cotton Candy", false, 180.14f, 50, 0xf4abb8, 8.5f, 0xb1c2fc, 94.28f),
            nitro(
                6, "LoFi Vibes", false, 179.52f, 27,
                0xa4c0f7, 7.08f, 0xa9e4e8, 34.94f, 0xb0e2b8, 65.12f, 0xcfdfa2, 96.23f,
            ),
            nitro(7, "Desert Khaki", false, 38.99f, 50, 0xe7dbd0, 12.92f, 0xdfd0b2, 32.92f, 0xe0d6a3, 52.11f),
        )

        fun byId(id: Int): NitroTheme? {
            for (theme in ALL) if (theme.id == id) return theme
            return null
        }

        /** [colorsAndStops]: each color (`0xRRGGBB`) followed by its stop in percent. */
        private fun nitro(id: Int, name: String, dark: Boolean, angle: Float, midpoint: Int, vararg colorsAndStops: Number): NitroTheme {
            val count = colorsAndStops.size / 2
            val colors = IntArray(count)
            val stops = FloatArray(count)
            var i = 0
            while (i < count) {
                colors[i] = colorsAndStops[i * 2].toInt() or OPAQUE
                stops[i] = colorsAndStops[i * 2 + 1].toFloat() / 100f
                i++
            }
            return NitroTheme(id, name, dark, angle, midpoint / 100f, colors, stops)
        }
    }
}

internal const val OPAQUE = -0x1000000

/** [from] blended toward [to] by [t] (0 to 1), opaque. */
internal fun mix(from: Int, to: Int, t: Float): Int {
    val r = channel(from shr 16, to shr 16, t)
    val g = channel(from shr 8, to shr 8, t)
    val b = channel(from, to, t)
    return OPAQUE or (r shl 16) or (g shl 8) or b
}

private fun channel(from: Int, to: Int, t: Float): Int {
    val a = from and 0xFF
    val b = to and 0xFF
    return Math.round(a + (b - a) * t)
}
