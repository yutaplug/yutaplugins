package com.github.yutaplug.fixes.modernlist

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.LinearLayout
import android.widget.TextView
import com.github.yutaplug.fixes.ThemeUi
import com.lytefast.flexinput.R

/** The round bar with a server's boosts, filled up to how close it is to its goal: empty without boosts, full at it. */
internal class BoostBar(context: Context) : LinearLayout(context) {
    private val title = TextView(context, null, 0, R.i.UiKit_TextView_Semibold)
    private val count = TextView(context, null, 0, R.i.UiKit_TextView_Semibold)
    private val textColor = ThemeUi.color(context, "colorInteractiveActive", WHITE)
    private val track = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shape = RectF()

    /** How much of the bar is filled, from 0 to 1. */
    private var part = 0f

    init {
        setWillNotDraw(false)
        gravity = Gravity.CENTER_VERTICAL
        setPaddingRelative(ThemeUi.dp(context, 14), 0, ThemeUi.dp(context, 8), 0)
        for (text in arrayOf(title, count)) {
            text.textSize = 14f
            text.includeFontPadding = false
            text.maxLines = 1
            text.setTextColor(textColor)
        }
        count.gravity = Gravity.END or Gravity.CENTER_VERTICAL
        val arrow = ModernListFix.matchingIcon(context, "ic_small_chevron_right", "ic_arrow_right_24dp", textColor)
        val size = ThemeUi.dp(context, 18)
        arrow?.setBounds(0, 0, size, size)
        count.setCompoundDrawablesRelative(null, null, arrow, null)
        addView(title, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        addView(count, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        track.color = ThemeUi.faint(context)
        // Keeps a short fill inside the bar's round end.
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) =
                outline.setRoundRect(0, 0, view.width, view.height, view.height / 2f)
        }
        clipToOutline = true
    }

    fun show(boosts: Int, goal: Int) {
        val isFull = boosts >= goal
        part = if (isFull) 1f else boosts.toFloat() / goal
        title.text = if (isFull) "Boost Goal $PARTY" else "Boost Goal"
        count.text = if (isFull) "$boosts Boosts" else "$boosts/$goal Boosts"
        colorTitle()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        fill.shader = LinearGradient(0f, 0f, w.toFloat(), 0f, FILL_START, FILL_END, Shader.TileMode.CLAMP)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        colorTitle()
    }

    /** The title is white on the fill, and has the theme's color where the fill doesn't reach. */
    private fun colorTitle() {
        if (textColor == WHITE || width == 0) return
        val edge = fillEdge() - title.left
        val before = if (isRtl()) textColor else WHITE
        val after = if (isRtl()) WHITE else textColor
        title.paint.shader = LinearGradient(edge, 0f, edge + 1f, 0f, before, after, Shader.TileMode.CLAMP)
        title.invalidate()
    }

    /** Where the fill ends, from the bar's left. */
    private fun fillEdge() = if (isRtl()) width * (1f - part) else width * part

    private fun isRtl() = layoutDirection == View.LAYOUT_DIRECTION_RTL

    override fun onDraw(canvas: Canvas) {
        val barWidth = width.toFloat()
        val barHeight = height.toFloat()
        val radius = barHeight / 2f
        shape.set(0f, 0f, barWidth, barHeight)
        canvas.drawRoundRect(shape, radius, radius, track)
        if (part <= 0f) return
        // At least as long as it's high, so its end stays round. What's too much is outside the bar.
        val edge = fillEdge()
        if (isRtl()) {
            shape.set(edge, 0f, Math.max(barWidth, edge + barHeight), barHeight)
        } else {
            shape.set(Math.min(0f, edge - barHeight), 0f, edge, barHeight)
        }
        canvas.drawRoundRect(shape, radius, radius, fill)
    }

    private companion object {
        const val WHITE = -1

        /** The party popper emoji, which newer Discord has there too. */
        const val PARTY = "\uD83C\uDF89"

        /** Boost purple to pink, dark enough for the white title in every theme. */
        const val FILL_START = 0xFF5A3566.toInt()
        const val FILL_END = 0xFFB04FB0.toInt()
    }
}
