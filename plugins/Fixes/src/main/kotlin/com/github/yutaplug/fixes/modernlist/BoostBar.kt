package com.github.yutaplug.fixes.modernlist

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.github.yutaplug.fixes.ThemeUi
import com.lytefast.flexinput.R

/** The round bar with a server's boosts, filled up to how close it is to the next level. */
internal class BoostBar(context: Context) : LinearLayout(context) {
    private val title = TextView(context, null, 0, R.i.UiKit_TextView_Semibold)
    private val count = TextView(context, null, 0, R.i.UiKit_TextView_Semibold)
    private val track = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shape = RectF()
    private var percent = 0

    init {
        setWillNotDraw(false)
        gravity = Gravity.CENTER_VERTICAL
        setPaddingRelative(ThemeUi.dp(context, 14), 0, ThemeUi.dp(context, 8), 0)
        for (text in arrayOf(title, count)) {
            text.textSize = 14f
            text.includeFontPadding = false
            text.maxLines = 1
        }
        title.setTextColor(WHITE)
        val color = ThemeUi.color(context, "colorInteractiveActive", WHITE)
        count.setTextColor(color)
        count.gravity = Gravity.END or Gravity.CENTER_VERTICAL
        val arrow = ModernListFix.matchingIcon(context, "ic_small_chevron_right", "ic_arrow_right_24dp", color)
        val size = ThemeUi.dp(context, 18)
        arrow?.setBounds(0, 0, size, size)
        count.setCompoundDrawablesRelative(null, null, arrow, null)
        addView(title, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        addView(count, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        track.color = ThemeUi.faint(context)
    }

    /** [goal] is 0 when there's no next level, or it isn't known. */
    fun show(boosts: Int, goal: Int, percent: Int) {
        this.percent = percent
        title.text = if (goal > 0) "Boost Goal" else "Server Boosts"
        count.text = when {
            goal > 0 -> "$boosts/$goal Boosts"
            boosts == 1 -> "1 Boost"
            else -> "$boosts Boosts"
        }
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        fill.shader = LinearGradient(0f, 0f, w.toFloat(), 0f, FILL_START, FILL_END, Shader.TileMode.CLAMP)
    }

    override fun onDraw(canvas: Canvas) {
        val radius = height / 2f
        shape.set(0f, 0f, width.toFloat(), height.toFloat())
        canvas.drawRoundRect(shape, radius, radius, track)
        // At least around the title, which is white on it.
        val filled = Math.max(width * percent / 100, title.width + paddingStart * 2).toFloat()
        if (layoutDirection == View.LAYOUT_DIRECTION_RTL) {
            shape.left = width - filled
        } else {
            shape.right = filled
        }
        canvas.drawRoundRect(shape, radius, radius, fill)
    }

    private companion object {
        const val WHITE = -1

        /** Boost purple to pink, dark enough for the white title in every theme. */
        const val FILL_START = 0xFF5A3566.toInt()
        const val FILL_END = 0xFFB04FB0.toInt()
    }
}
