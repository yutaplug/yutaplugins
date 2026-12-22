package com.github.yutaplug.fixes.christmas

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import com.github.yutaplug.fixes.ThemeUi
import java.util.Random

/**
 * Snow falling over a screen, which can be used as usual meanwhile: it takes no touches, and removes itself when it's
 * over. Every flake's place comes from the time since [beganAt] alone, so it doesn't depend on Android's animation
 * settings, and goes on where it was on another screen.
 */
@SuppressLint("ViewConstructor")
internal class SnowView(context: Context, private val beganAt: Long, color: Int) : View(context) {
    /** Sizes and speeds are in dp. Bigger flakes are nearer: they fall faster and are less see-through. */
    private class Flake(random: Random) {
        val depth = random.nextFloat()
        val x = random.nextFloat()
        val offset = random.nextFloat()
        val radius = 1.5f + depth * 6.5f
        val speed = 70f + depth * 130f
        val sway = 6f + random.nextFloat() * 16f
        val swayPhase = random.nextFloat() * 6.28f
        val swaySpeed = 0.6f + random.nextFloat()
        val spin = -50f + random.nextFloat() * 100f
        val alpha = 110 + (depth * 145).toInt()
        val hasArms = depth > 0.45f
    }

    private val flakes = Random().let { random -> Array(FLAKES) { Flake(random) } }
    private val density = context.resources.displayMetrics.density
    private val dots = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
    private val lines = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 0.17f
    }

    /** One arm of a flake with a radius of 1, pointing up, with its two branches. */
    private val arm = floatArrayOf(
        0f, 0f, 0f, -1f,
        0f, -0.6f, -0.28f, -0.88f,
        0f, -0.6f, 0.28f, -0.88f,
    )

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        isClickable = false
        isFocusable = false
    }

    override fun onDraw(canvas: Canvas) {
        val elapsed = SystemClock.uptimeMillis() - beganAt
        if (elapsed >= LENGTH_MS) {
            // Not while its parent is drawing.
            post { (parent as? ViewGroup)?.removeView(this) }
            return
        }
        val seconds = elapsed / 1000f
        val left = (LENGTH_MS - elapsed) / FADE_MS
        val fade = if (left < 1f) left else 1f
        val screen = height / density
        for (flake in flakes) {
            // Each one starts above the screen, and comes back at the top after leaving it.
            val path = screen + 2 * flake.radius
            val fallen = seconds * flake.speed - flake.offset * path
            if (fallen < 0f) continue
            val y = (fallen % path - flake.radius) * density
            val sway = Math.sin((flake.swayPhase + seconds * flake.swaySpeed).toDouble()).toFloat() * flake.sway
            val x = flake.x * width + sway * density
            val radius = flake.radius * density
            val alpha = (flake.alpha * fade).toInt()
            if (!flake.hasArms) {
                dots.alpha = alpha
                canvas.drawCircle(x, y, radius, dots)
                continue
            }
            lines.alpha = alpha
            canvas.save()
            canvas.translate(x, y)
            canvas.rotate(seconds * flake.spin)
            canvas.scale(radius, radius)
            var n = 0
            while (n < 6) {
                canvas.drawLines(arm, lines)
                canvas.rotate(60f)
                n++
            }
            canvas.restore()
        }
        postInvalidateOnAnimation()
    }

    companion object {
        const val LENGTH_MS = 12_000L
        private const val FADE_MS = 2000f
        private const val FLAKES = 90

        /** White, or a light blue that can be seen on a light theme. */
        fun colorFor(screen: Context): Int {
            val background = ThemeUi.color(screen, "colorBackgroundPrimary", Color.BLACK)
            val brightness =
                (Color.red(background) * 299 + Color.green(background) * 587 + Color.blue(background) * 114) / 1000
            return if (brightness > 160) 0xFF7FB2E5.toInt() else Color.WHITE
        }
    }
}
