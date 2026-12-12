package com.github.yutaplug.fixes.rolecolors

import android.graphics.Color
import org.json.JSONObject

/**
 * A role's `colors` object (docs.discord.food, Role Colors): [primary] is the role's own color, a [secondary] makes a
 * two-color gradient, and a [tertiary] a three-color one. Discord takes only one three-color gradient, Holographic
 * ([HOLOGRAPHIC]). Colors are RGB without alpha, as the API has them.
 */
internal class RoleColors(val primary: Int, val secondary: Int?, val tertiary: Int?) {
    val style: Style
        get() = when {
            tertiary != null -> Style.HOLOGRAPHIC
            secondary != null -> Style.GRADIENT
            else -> Style.SOLID
        }

    fun toJson(): JSONObject = JSONObject()
        .put("primary_color", primary)
        .put("secondary_color", secondary ?: JSONObject.NULL)
        .put("tertiary_color", tertiary ?: JSONObject.NULL)

    /** Opaque ARGB colors, left to right, for drawing. */
    fun drawn(): IntArray {
        val opaque = OPAQUE
        return when (style) {
            Style.SOLID -> intArrayOf(primary or opaque)
            Style.GRADIENT -> intArrayOf(primary or opaque, secondary!! or opaque)
            Style.HOLOGRAPHIC -> intArrayOf(primary or opaque, secondary!! or opaque, tertiary!! or opaque)
        }
    }

    enum class Style(val label: String) {
        SOLID("Solid"),
        GRADIENT("Gradient"),
        HOLOGRAPHIC("Holographic"),
    }

    companion object {
        /** The only three-color gradient Discord accepts (docs.discord.food, Role Colors). */
        val HOLOGRAPHIC = RoleColors(11127295, 16759788, 16761760)

        private const val OPAQUE = -0x1000000

        /** A role's `colors` from the API; null when it has none. */
        fun parse(json: JSONObject?): RoleColors? {
            json ?: return null
            if (json.isNull("primary_color")) return null
            return RoleColors(
                json.optInt("primary_color"),
                if (json.isNull("secondary_color")) null else json.optInt("secondary_color"),
                if (json.isNull("tertiary_color")) null else json.optInt("tertiary_color"),
            )
        }

        /**
         * A second color that goes with [color]: lighter for a dark color and darker for a light one, so the
         * gradient shows on any role color.
         */
        fun shadeOf(color: Int): Int {
            val r = Color.red(color)
            val g = Color.green(color)
            val b = Color.blue(color)
            val light = (r * 299 + g * 587 + b * 114) / 1000 > 140
            val to = if (light) 0 else 255
            val amount = 0.45f
            return Color.rgb(
                (r + (to - r) * amount).toInt(),
                (g + (to - g) * amount).toInt(),
                (b + (to - b) * amount).toInt(),
            ) and 0xFFFFFF
        }
    }
}
