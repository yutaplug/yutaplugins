package com.github.yutaplug.fixes.tallchatbox

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.MotionEvent
import android.view.View
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.modernlayout.ModernColors

/**
 * A small button in the chat box's row. Not an ImageView, which Modern chat box takes for a plugin's button and moves.
 *
 * It's shown and hidden with [shown] instead of its visibility: the row animates everything in it when that changes.
 */
@SuppressLint("ViewConstructor")
internal class BoxButton(context: Context, private val tapped: () -> Unit) : View(context) {
    private var icon: Drawable? = null
    private var iconIsFor: Boolean? = null

    var shown = false
        set(value) {
            if (field == value) return
            field = value
            importantForAccessibility = if (value) IMPORTANT_FOR_ACCESSIBILITY_YES else IMPORTANT_FOR_ACCESSIBILITY_NO
            isClickable = value
            isFocusable = value
            invalidate()
        }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        val shape = GradientDrawable().apply {
            setColor(Color.BLACK)
            cornerRadius = ThemeUi.dp(context, 8).toFloat()
        }
        background = RippleDrawable(ColorStateList.valueOf(ModernColors.pressed(context)), null, shape)
        setOnClickListener { if (shown) tapped() }
        // Setting a listener makes it clickable.
        isClickable = false
        isFocusable = false
    }

    /** [other] tells its two icons apart, so the one it has isn't made again. */
    fun show(make: () -> Drawable?, other: Boolean, opacity: Int, description: String) {
        if (iconIsFor != other) {
            iconIsFor = other
            contentDescription = description
            icon = make()?.mutate()?.apply { setTint(ThemeUi.color(context, "colorInteractiveNormal", Color.GRAY)) }
            invalidate()
        }
        val now = icon ?: return
        if (now.alpha != opacity) {
            now.alpha = opacity
            invalidate()
        }
    }

    /** Hidden, it leaves the touch to what's under it. */
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean = shown && super.onTouchEvent(event)

    override fun onDraw(canvas: Canvas) {
        if (!shown) return
        val drawable = icon ?: return
        val size = ThemeUi.dp(context, ICON)
        val x = (width - size) / 2
        val y = (height - size) / 2
        drawable.setBounds(x, y, x + size, y + size)
        drawable.draw(canvas)
    }

    private companion object {
        /** In dp. */
        const val ICON = 20
    }
}
