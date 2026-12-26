package com.github.yutaplug.fixes.christmas

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import com.github.yutaplug.fixes.ThemeUi
import java.lang.ref.WeakReference

/** What an [Effect] is drawn on: a whole window. All sizes are in dp, and so is the canvas. */
internal class Stage(val light: Boolean, val endless: Boolean) {
    var width = 0f
    var height = 0f

    /** The bottom of the bar at the top of the screen. */
    var top = 0f

    /** What snow lies on: the top of the chat box or the tabs, or the bottom of the screen. */
    var ground = 0f

    /** Since the effects began. A double: after hours, a float is too coarse and things would jerk. */
    var seconds = 0.0

    /** From 1 to 0 as the effects end. */
    var fade = 1f

    /** From 0 to 1 in the first second, for what doesn't come in from outside the screen. */
    val appear: Float get() = if (seconds < 1) seconds.toFloat() else 1f
}

/**
 * One Christmas effect. Where everything is comes from the [Stage]'s time alone, so it doesn't depend on Android's
 * animation settings, and the same effect goes on in the next screen's view. It never holds a view.
 */
internal abstract class Effect {
    /** Whether it's drawn at [Stage.ground], and has to follow it. */
    open val onGround: Boolean get() = false

    abstract fun draw(canvas: Canvas, stage: Stage)

    /** How many milliseconds from now the picture stays the same. */
    open fun rest(stage: Stage): Long = 0L

    /** Sets this to [color] with an opacity from 0 to 1, on top of the color's own. */
    protected fun Paint.tint(color: Int, opacity: Float): Paint {
        this.color = color
        alpha = (Color.alpha(color) * opacity).toInt()
        return this
    }

    protected fun sin(value: Double): Float = Math.sin(value).toFloat()

    companion object {
        /** Something small drawn once: [width] by [height] dp, with the origin at [x], [y] in it. */
        fun sprite(density: Float, width: Float, height: Float, x: Float, y: Float, draw: (Canvas) -> Unit): Sprite {
            val w = Math.ceil((width * density).toDouble()).toInt()
            val h = Math.ceil((height * density).toDouble()).toInt()
            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            canvas.scale(density, density)
            canvas.translate(x, y)
            draw(canvas)
            return Sprite(bitmap, RectF(-x, -y, width - x, height - y))
        }
    }
}

internal class Sprite(private val bitmap: Bitmap, private val bounds: RectF) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    fun draw(canvas: Canvas, x: Float, y: Float, opacity: Float, scale: Float = 1f, degrees: Float = 0f) {
        paint.alpha = (255 * opacity).toInt()
        canvas.save()
        canvas.translate(x, y)
        if (degrees != 0f) canvas.rotate(degrees)
        if (scale != 1f) canvas.scale(scale, scale)
        canvas.drawBitmap(bitmap, null, bounds, paint)
        canvas.restore()
    }
}

/**
 * Draws [effects] over a screen, which can be used as usual meanwhile: it takes no touches, and removes itself when
 * they're over, unless they're [endless].
 */
@SuppressLint("ViewConstructor")
internal class SceneView(
    context: Context,
    private val effects: List<Effect>,
    private val beganAt: Long,
    light: Boolean,
    private val endless: Boolean,
) : View(context), ViewTreeObserver.OnPreDrawListener {
    private val stage = Stage(light, endless)
    private val density = context.resources.displayMetrics.density
    private val onGround = effects.any { it.onGround }
    private val next = Runnable { invalidate() }

    private var chatBox: WeakReference<View>? = null
    private var tabs: WeakReference<View>? = null
    private var searchedAt = 0L
    private val place = IntArray(2)
    private var topInset = 0
    private var bottomInset = 0

    /** Whether [Stage.ground] is still on its way to where it should be. */
    private var groundMoves = false
    private var placed = false

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        isClickable = false
        isFocusable = false
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (onGround) viewTreeObserver.addOnPreDrawListener(this)
    }

    override fun onDetachedFromWindow() {
        viewTreeObserver.removeOnPreDrawListener(this)
        removeCallbacks(next)
        super.onDetachedFromWindow()
    }

    /** No frames are drawn while the app is in the background: starts them again. */
    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE) invalidate()
    }

    /** The chat box moved, with the keyboard or the side panels: lying snow, otherwise still, has to follow. */
    override fun onPreDraw(): Boolean {
        if (Math.abs(groundNow() - stage.ground) > 0.5f) invalidate()
        return true
    }

    override fun onDraw(canvas: Canvas) {
        val elapsed = SystemClock.uptimeMillis() - beganAt
        if (!endless && elapsed >= LENGTH_MS) {
            // Not while its parent is drawing.
            post { (parent as? ViewGroup)?.removeView(this) }
            return
        }
        stage.width = width / density
        stage.height = height / density
        stage.seconds = elapsed / 1000.0
        stage.fade = if (endless) 1f else Math.min(1f, (LENGTH_MS - elapsed) / FADE_MS)
        settle()
        canvas.save()
        canvas.scale(density, density)
        var rest = Long.MAX_VALUE
        for (effect in effects) {
            effect.draw(canvas, stage)
            rest = Math.min(rest, effect.rest(stage))
        }
        canvas.restore()
        removeCallbacks(next)
        when {
            !endless -> postOnAnimation(next)
            groundMoves -> postDelayed(next, FRAME_MS)
            // Effects that never end get by with about 30 frames a second, and none while nothing moves.
            rest != Long.MAX_VALUE -> postDelayed(next, Math.max(FRAME_MS, rest))
        }
    }

    /** Looks up where the bars are, and moves the ground there. */
    private fun settle() {
        val target = groundNow()
        stage.top = topInset / density + BAR
        val left = target - stage.ground
        groundMoves = onGround && placed && Math.abs(left) > 0.5f
        stage.ground = if (groundMoves) stage.ground + left * 0.35f else target
        placed = true
    }

    private fun groundNow(): Float {
        look()
        var ground = height - bottomInset
        val box = chatBox?.get()
        val bar = tabs?.get()
        if (box != null && box.isShown && box.height > 0 && isAcross(box)) {
            ground = Math.min(ground, place[1])
        } else if (bar != null && bar.isShown && bar.height > 0 && isAcross(bar)) {
            ground = Math.min(ground, place[1])
        }
        return ground / density
    }

    /** Whether [view] is in the middle of the screen, not on a side panel's edge. Its place is in [place] then. */
    private fun isAcross(view: View): Boolean {
        view.getLocationInWindow(place)
        return Math.abs(place[0]) < width / 2
    }

    /** Finds the bars and the system's insets again now and then: screens get theirs late, and most have none. */
    private fun look() {
        val now = SystemClock.uptimeMillis()
        if (searchedAt != 0L && now - searchedAt < LOOK_MS) return
        searchedAt = now
        val insets = if (Build.VERSION.SDK_INT >= 23) rootWindowInsets else null
        if (insets != null) {
            topInset = insets.systemWindowInsetTop
            bottomInset = insets.systemWindowInsetBottom
        } else {
            val id = resources.getIdentifier("status_bar_height", "dimen", "android")
            topInset = if (id == 0) 0 else resources.getDimensionPixelSize(id)
        }
        if (!onGround) return
        if (chatBox?.get()?.isAttachedToWindow != true) chatBox = find("widget_chat_input")
        if (tabs?.get()?.isAttachedToWindow != true) tabs = find("widget_tabs_host_bottom_navigation_view")
    }

    private fun find(name: String): WeakReference<View>? {
        val id = ThemeUi.resourceId(name, "id")
        return if (id == 0) null else rootView.findViewById<View>(id)?.let { WeakReference(it) }
    }

    companion object {
        const val LENGTH_MS = 12_000L
        private const val FADE_MS = 2000f
        private const val FRAME_MS = 33L
        private const val LOOK_MS = 700L

        /** The height of Discord's bar at the top of a screen, in dp. */
        private const val BAR = 56f

        fun isLight(screen: Context): Boolean {
            val background = ThemeUi.color(screen, "colorBackgroundPrimary", Color.BLACK)
            val brightness =
                (Color.red(background) * 299 + Color.green(background) * 587 + Color.blue(background) * 114) / 1000
            return brightness > 160
        }
    }
}
