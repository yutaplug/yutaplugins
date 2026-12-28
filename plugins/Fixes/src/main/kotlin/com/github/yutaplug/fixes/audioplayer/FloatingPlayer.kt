package com.github.yutaplug.fixes.audioplayer

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.aliucord.Utils
import com.github.yutaplug.fixes.ThemeUi
import java.lang.ref.WeakReference

/**
 * Newer Discord's floating audio player: a small card over the app while a file plays and its message isn't on screen,
 * with the file's title, where it was sent, and a play/pause button ringed by the progress. Tapping the card goes to
 * the message, it can be dragged around, and its X or dragging it off the side closes it (and pauses).
 *
 * It's made again for each screen it's shown on (so it has that screen's theme) and only held weakly: the screen
 * owns it.
 */
internal class FloatingPlayer(private val actions: Actions) {
    interface Actions {
        fun toggle()

        fun open()

        fun close()
    }

    private var card: WeakReference<Card>? = null

    /** Where it was dragged to, kept for the next screen. */
    private var offsetX = 0f
    private var offsetY = 0f

    /** With [scroll], a title that's too long moves along instead of being cut off. */
    fun show(screen: Activity, title: CharSequence, place: CharSequence, playing: Boolean, fraction: Float, scroll: Boolean) {
        val content = screen.findViewById<ViewGroup>(android.R.id.content) ?: return
        var view = card?.get()
        if (view == null || view.context !== screen || view.parent !== content) {
            (view?.parent as? ViewGroup)?.removeView(view)
            view = Card(screen)
            content.addView(
                view,
                FrameLayout.LayoutParams(ThemeUi.dp(screen, 156), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END).apply {
                    topMargin = ThemeUi.dp(screen, 72)
                    marginEnd = ThemeUi.dp(screen, 12)
                },
            )
            view.translationX = offsetX
            view.translationY = offsetY
            card = WeakReference(view)
        }
        view.visibility = View.VISIBLE
        view.update(title, place, playing, fraction)
        view.scrollTitle(scroll)
    }

    fun hide() {
        val view = card?.get() ?: return
        view.visibility = View.GONE
        // Nothing to move while it's out of sight.
        view.scrollTitle(false)
    }

    /** Takes it off its screen for good. */
    fun remove() {
        val view = card?.get()
        (view?.parent as? ViewGroup)?.removeView(view)
        card = null
    }

    val isShown: Boolean get() = card?.get()?.let { it.visibility == View.VISIBLE && it.isAttachedToWindow } == true

    @SuppressLint("ViewConstructor", "ClickableViewAccessibility")
    private inner class Card(context: Context) : LinearLayout(context) {
        private val title = TextView(context, null, 0, com.lytefast.flexinput.R.i.UiKit_TextView_Subtext).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTextColor(ThemeUi.color(context, "colorHeaderPrimary", Color.WHITE))
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        private val place = TextView(context, null, 0, com.lytefast.flexinput.R.i.UiKit_TextView_Subtext).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(ThemeUi.color(context, "colorHeaderSecondary", Color.LTGRAY))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        private val ring = Ring(context)
        private val icon = ImageView(context).apply { imageTintList = ColorStateList.valueOf(Color.WHITE) }
        private val playIcon = Utils.getResId("exo_icon_play", "drawable")
        private val pauseIcon = Utils.getResId("exo_icon_pause", "drawable")
        private var iconPlaying: Boolean? = null

        init {
            orientation = VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            val pad = ThemeUi.dp(context, 12)
            setPadding(pad, pad, pad, pad)
            background = GradientDrawable().apply {
                cornerRadius = ThemeUi.dp(context, 20).toFloat()
                setColor(ThemeUi.color(context, "colorBackgroundFloating", Color.rgb(24, 25, 28)))
            }
            elevation = ThemeUi.dp(context, 8).toFloat()
            // The title shares its line with a small X that closes the player (and pauses), like dragging it away.
            val header = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            header.addView(title, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val closeSize = ThemeUi.dp(context, 24)
            val close = ImageView(context).apply {
                val closeIcon = Utils.getResId("ic_close_white_24dp", "drawable")
                if (closeIcon != 0) setImageResource(closeIcon)
                imageTintList = ColorStateList.valueOf(ThemeUi.color(context, "colorInteractiveNormal", Color.LTGRAY))
                val inset = ThemeUi.dp(context, 4)
                setPadding(inset, inset, inset, inset)
                contentDescription = "Close"
                val ripple = TypedValue()
                if (context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, ripple, true)) {
                    setBackgroundResource(ripple.resourceId)
                }
                setOnClickListener { actions.close() }
            }
            header.addView(
                close,
                LayoutParams(closeSize, closeSize).apply {
                    marginStart = ThemeUi.dp(context, 4)
                    marginEnd = -ThemeUi.dp(context, 4)
                },
            )
            addView(header, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(place, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

            val ringSize = ThemeUi.dp(context, 64)
            val button = FrameLayout(context).apply {
                contentDescription = "Play"
                setOnClickListener { actions.toggle() }
            }
            button.addView(ring, FrameLayout.LayoutParams(ringSize, ringSize))
            val inner = ThemeUi.dp(context, 44)
            val disc = FrameLayout(context).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(ThemeUi.color(context, "color_brand", Color.rgb(88, 101, 242)))
                }
            }
            val iconSize = ThemeUi.dp(context, 26)
            disc.addView(icon, FrameLayout.LayoutParams(iconSize, iconSize, Gravity.CENTER))
            button.addView(disc, FrameLayout.LayoutParams(inner, inner, Gravity.CENTER))
            addView(button, LayoutParams(ringSize, ringSize).apply { topMargin = ThemeUi.dp(context, 8) })

            setOnTouchListener(Dragging())
        }

        fun update(titleText: CharSequence, placeText: CharSequence, playing: Boolean, fraction: Float) {
            if (title.text?.toString() != titleText.toString()) title.text = titleText
            if (place.text?.toString() != placeText.toString()) place.text = placeText
            place.visibility = if (placeText.isEmpty()) View.GONE else View.VISIBLE
            if (iconPlaying != playing) {
                iconPlaying = playing
                icon.setImageResource(if (playing && pauseIcon != 0) pauseIcon else playIcon)
                (icon.parent?.parent as? View)?.contentDescription = if (playing) "Pause" else "Play"
            }
            ring.fraction = fraction
        }

        /** Android moves the text of a selected view with this ellipsize, over and over, when it doesn't fit. */
        fun scrollTitle(on: Boolean) {
            if (title.isSelected == on) return
            title.isSingleLine = on
            title.maxLines = 1
            title.marqueeRepeatLimit = -1
            title.ellipsize = if (on) TextUtils.TruncateAt.MARQUEE else TextUtils.TruncateAt.END
            title.isSelected = on
        }

        /** Moves the card with the finger; a tap opens the message; let go mostly off the side, it closes. */
        private inner class Dragging : OnTouchListener {
            private var downX = 0f
            private var downY = 0f
            private var startX = 0f
            private var startY = 0f
            private var dragging = false

            override fun onTouch(view: View, event: MotionEvent): Boolean {
                val frame = parent as? View ?: return false
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = event.rawX
                        downY = event.rawY
                        startX = translationX
                        startY = translationY
                        dragging = false
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = event.rawX - downX
                        val dy = event.rawY - downY
                        if (!dragging && Math.hypot(dx.toDouble(), dy.toDouble()) > ThemeUi.dp(context, 8)) dragging = true
                        if (dragging) {
                            // Free sideways, so it can be thrown off; up and down, it stays on the screen.
                            translationX = startX + dx
                            translationY = Math.max(-top.toFloat(), Math.min(frame.height - bottom.toFloat(), startY + dy))
                        }
                    }
                    MotionEvent.ACTION_UP -> {
                        if (!dragging) {
                            actions.open()
                        } else {
                            val shownLeft = Math.max(0f, left + translationX)
                            val shownRight = Math.min(frame.width.toFloat(), right + translationX)
                            if (shownRight - shownLeft < width / 2f) {
                                offsetX = 0f
                                offsetY = translationY
                                // Back in its place while hidden: the same card is shown again on this screen, and it
                                // came back off the side, out of sight, until the app was restarted.
                                translationX = 0f
                                actions.close()
                            } else {
                                translationX = Math.max(-left.toFloat(), Math.min(frame.width - right.toFloat(), translationX))
                                offsetX = translationX
                                offsetY = translationY
                            }
                        }
                    }
                    MotionEvent.ACTION_CANCEL -> if (dragging) {
                        translationX = Math.max(-left.toFloat(), Math.min(frame.width - right.toFloat(), translationX))
                        offsetX = translationX
                        offsetY = translationY
                    }
                }
                return true
            }
        }
    }

    /** The progress ring around the button. */
    private class Ring(context: Context) : View(context) {
        var fraction = 0f
            set(value) {
                if (field != value) {
                    field = value
                    invalidate()
                }
            }

        private val stroke = ThemeUi.dp(context, 3).toFloat()
        private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = stroke
            val base = ThemeUi.color(context, "colorInteractiveNormal", Color.LTGRAY)
            color = Color.argb(50, Color.red(base), Color.green(base), Color.blue(base))
        }
        private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = stroke
            strokeCap = Paint.Cap.ROUND
            color = ThemeUi.color(context, "color_brand", Color.rgb(88, 101, 242))
        }
        private val bounds = RectF()

        override fun onDraw(canvas: Canvas) {
            val half = stroke / 2
            bounds.set(half, half, width - half, height - half)
            canvas.drawOval(bounds, track)
            if (fraction > 0f) canvas.drawArc(bounds, -90f, 360f * fraction, false, arc)
        }
    }
}
