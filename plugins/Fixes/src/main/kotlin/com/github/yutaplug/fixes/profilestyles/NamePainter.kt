package com.github.yutaplug.fixes.profilestyles

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.view.View
import android.widget.TextView

/**
 * How a name is drawn: a display name style (font and effect) or a role's gradient. Colors are opaque ARGB.
 * Built once per style object and shared by every row that shows it, so it holds no views.
 */
internal class NameLook(val fontId: Int, val effect: Int, val colors: IntArray) {
    val main get() = colors[0]

    /** Only the font, in the view's own color. */
    fun fontOnly() = if (fontId == 0) null else if (colors.isEmpty()) this else NameLook(fontId, 0, IntArray(0))

    companion object {
        // Display Name Effect ids (docs.discord.food).
        const val SOLID = 1
        const val GRADIENT = 2
        const val NEON = 3
        const val TOON = 4
        const val POP = 5
        const val GLOW = 6
        const val PRISM = 7
        const val GUMMY = 8

        /** Not a Discord id: a role's colors, left to right. */
        const val ROLE = -1
    }
}

/**
 * Draws [NameLook]s on Discord's own name views, so they keep their size, ellipsis and click handling: the font is
 * the view's typeface, colors are a shader or the text color, and glows and drop shadows are its shadow layer. The
 * desktop app's strokes and animations aren't drawn: names are redrawn on every chat row, so they stay cheap.
 *
 * Rows are reused, so painting with no look undoes everything a previous row's look changed.
 */
internal object NamePainter {
    /** What a view had before it was painted, and its current look; kept in the view's own tag. */
    private class Painted(val typeface: Typeface?, val letterSpacing: Float) {
        var look: NameLook? = null
        var discordColors: ColorStateList? = null
        var ownColor = 0
    }

    private val tagKey get() = TagKeys.painted

    fun paint(view: TextView, look: NameLook?) {
        val painted = view.getTag(tagKey) as? Painted
        if (look == null) {
            if (painted != null) restore(view, painted)
            return
        }
        val state = painted ?: Painted(view.typeface, view.letterSpacing).also { view.setTag(tagKey, it) }
        // A color that isn't the one this painted last is Discord's, set for this row: it's what to go back to.
        if (state.discordColors == null || view.currentTextColor != state.ownColor) state.discordColors = view.textColors
        state.look = look
        draw(view, state, look)
    }

    /** Draws a view again with its look, e.g. once its font has downloaded. */
    fun repaint(view: TextView) {
        val state = view.getTag(tagKey) as? Painted ?: return
        draw(view, state, state.look ?: return)
    }

    private fun restore(view: TextView, state: Painted) {
        view.setTag(tagKey, null)
        if (view.typeface !== state.typeface) view.typeface = state.typeface
        if (view.letterSpacing != state.letterSpacing) view.letterSpacing = state.letterSpacing
        view.paint.shader = null
        view.setShadowLayer(0f, 0f, 0f, 0)
        val colors = state.discordColors
        if (colors != null && view.currentTextColor == state.ownColor) view.setTextColor(colors)
        view.invalidate()
    }

    private fun draw(view: TextView, state: Painted, look: NameLook) {
        val face = if (look.fontId != 0 && StyleFonts.has(look.fontId)) StyleFonts.get(look.fontId, view) else null
        val wantedFace = face ?: state.typeface
        if (view.typeface !== wantedFace) view.typeface = wantedFace
        val spacing = state.letterSpacing + if (face != null) StyleFonts.letterSpacing(look.fontId) else 0f
        if (view.letterSpacing != spacing) view.letterSpacing = spacing

        val colors = look.colors
        if (colors.isEmpty()) {
            // Only a font: Discord's color stays.
            view.paint.shader = null
            view.setShadowLayer(0f, 0f, 0f, 0)
            state.ownColor = view.currentTextColor
            view.invalidate()
            return
        }
        val size = view.textSize
        val width = Math.max(1f, view.paint.measureText(view.text, 0, view.text.length))
        val height = Math.max(1f, view.lineHeight.toFloat())
        var color = Color.WHITE
        var shader: Shader? = null
        var shadowRadius = 0f
        var shadowY = 0f
        var shadowColor = 0
        when (look.effect) {
            NameLook.ROLE -> if (colors.size > 1) shader = horizontal(width, colors) else color = look.main
            NameLook.GRADIENT, NameLook.GLOW ->
                if (colors.size > 1) {
                    shader = LinearGradient(0f, 0f, width, height, colors, null, Shader.TileMode.CLAMP)
                } else {
                    color = look.main
                }
            NameLook.PRISM, NameLook.GUMMY ->
                if (colors.size > 1) shader = horizontal(width, colors) else color = look.main
            NameLook.NEON -> {
                // White letters glowing in the color.
                shadowRadius = 4f * density(view) + 0.12f * size
                shadowColor = look.main
            }
            NameLook.TOON -> {
                // A light top fading into the color, with a dark edge underneath.
                shader = LinearGradient(
                    0f, 0f, 0f, height,
                    intArrayOf(mix(look.main, Color.WHITE, 0.55f), look.main, look.main),
                    floatArrayOf(0f, 0.45f, 1f),
                    Shader.TileMode.CLAMP,
                )
                shadowRadius = 1f
                shadowY = Math.max(1f, 0.04f * size)
                shadowColor = mix(look.main, Color.BLACK, 0.6f)
            }
            NameLook.POP -> {
                // White letters on a drop shadow in the color.
                shadowRadius = 1f
                shadowY = 0.08f * size + density(view)
                shadowColor = look.main
            }
            else -> color = look.main
        }
        view.paint.shader = shader
        state.ownColor = color
        if (view.currentTextColor != color) view.setTextColor(color)
        view.setShadowLayer(shadowRadius, 0f, shadowY, shadowColor)
        view.invalidate()
    }

    private fun horizontal(width: Float, colors: IntArray) =
        LinearGradient(0f, 0f, width, 0f, colors, null, Shader.TileMode.CLAMP)

    private fun density(view: View) = view.resources.displayMetrics.density

    /** [from] moved [amount] (0 to 1) of the way to [to]. */
    fun mix(from: Int, to: Int, amount: Float): Int {
        val keep = 1f - amount
        return Color.rgb(
            (Color.red(from) * keep + Color.red(to) * amount).toInt(),
            (Color.green(from) * keep + Color.green(to) * amount).toInt(),
            (Color.blue(from) * keep + Color.blue(to) * amount).toInt(),
        )
    }
}
