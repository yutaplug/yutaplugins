package com.github.yutaplug.fixes.christmas

import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import java.util.Random

internal class Snow(endless: Boolean) : Effect() {
    /** Bigger flakes are nearer: they fall faster and are less see-through. */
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
        val opacity = 0.43f + depth * 0.57f
        val hasArms = depth > 0.45f
    }

    // Fewer when they stay over what you read.
    private val flakes = Random().let { random -> Array(if (endless) 45 else 90) { Flake(random) } }
    private val dots = Paint(Paint.ANTI_ALIAS_FLAG)
    private val lines = Paint(Paint.ANTI_ALIAS_FLAG).apply {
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

    override fun draw(canvas: Canvas, stage: Stage) {
        val color = if (stage.light) ICE else -1
        for (flake in flakes) {
            // Each one starts above the screen, and comes back at the top after leaving it.
            val path = stage.height + 2 * flake.radius
            val fallen = stage.seconds * flake.speed - flake.offset * path
            if (fallen < 0.0) continue
            val y = (fallen % path).toFloat() - flake.radius
            val x = flake.x * stage.width + sin(flake.swayPhase + stage.seconds * flake.swaySpeed) * flake.sway
            val opacity = flake.opacity * stage.fade
            if (!flake.hasArms) {
                canvas.drawCircle(x, y, flake.radius, dots.tint(color, opacity))
                continue
            }
            lines.tint(color, opacity)
            canvas.save()
            canvas.translate(x, y)
            canvas.rotate((stage.seconds * flake.spin % 360.0).toFloat())
            canvas.scale(flake.radius, flake.radius)
            var n = 0
            while (n < 6) {
                canvas.drawLines(arm, lines)
                canvas.rotate(60f)
                n++
            }
            canvas.restore()
        }
    }

    companion object {
        /** A light blue that can be seen on a light theme. */
        const val ICE = 0xFF7FB2E5.toInt()
    }
}

/** Presents, candy canes and baubles, swinging as they fall. */
internal class Treats(density: Float, endless: Boolean) : Effect() {
    private class Treat(random: Random, val kind: Int, val x: Float) {
        val offset = random.nextFloat()
        val depth = random.nextFloat()
        val scale = 0.6f + depth * 0.4f
        val speed = 45f + depth * 55f
        val phase = random.nextFloat() * 6.28f
    }

    private val treats = Random().let { random ->
        val count = if (endless) 8 else 16
        // Spread over the width, so that they rarely cover each other.
        Array(count) { n -> Treat(random, n % 4, ((n * 0.38f + 0.08f) % 1f)) }
    }

    private val sprites = arrayOf(
        treat(density) { gift(it, 0xFFD8383D.toInt()) },
        treat(density) { cane(it) },
        treat(density) { bauble(it) },
        treat(density) { gift(it, 0xFF2F9E5B.toInt()) },
    )

    override fun draw(canvas: Canvas, stage: Stage) {
        for (treat in treats) {
            val path = stage.height + 2 * SIZE * 1.5f
            val fallen = stage.seconds * treat.speed - treat.offset * path
            if (fallen < 0.0) continue
            val y = (fallen % path).toFloat() - SIZE * 1.5f
            val swing = sin(stage.seconds * 1.2 + treat.phase) * 28f
            sprites[treat.kind].draw(canvas, treat.x * stage.width, y, stage.fade, treat.scale, swing)
        }
    }

    companion object {
        /** Half a present's width, in dp. The drawings below are in units of it. */
        private const val SIZE = 16f
        private const val RIBBON = 0xFFFFE08A.toInt()

        private fun treat(density: Float, draw: (Canvas) -> Unit): Sprite =
            sprite(density, SIZE * 3, SIZE * 3, SIZE * 1.5f, SIZE * 1.5f) {
                it.scale(SIZE, SIZE)
                draw(it)
            }

        private fun gift(canvas: Canvas, color: Int) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            paint.color = color
            canvas.drawRect(-1f, -0.7f, 1f, 1f, paint)
            paint.color = RIBBON
            canvas.drawRect(-0.2f, -0.7f, 0.2f, 1f, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 0.2f
            canvas.save()
            canvas.rotate(23f, -0.4f, -0.95f)
            canvas.drawOval(RectF(-0.8f, -1.2f, 0f, -0.7f), paint)
            canvas.restore()
            canvas.save()
            canvas.rotate(-23f, 0.4f, -0.95f)
            canvas.drawOval(RectF(0f, -1.2f, 0.8f, -0.7f), paint)
            canvas.restore()
        }

        private fun cane(canvas: Canvas) {
            val path = Path()
            path.moveTo(0.4f, 1.15f)
            path.lineTo(0.4f, -0.5f)
            path.arcTo(RectF(-0.7f, -1.05f, 0.4f, 0.05f), 0f, -180f)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            paint.style = Paint.Style.STROKE
            paint.strokeCap = Paint.Cap.ROUND
            // An outline, for its white parts on a light theme.
            paint.strokeWidth = 0.57f
            paint.color = 0x40000000
            canvas.drawPath(path, paint)
            paint.strokeWidth = 0.45f
            paint.color = -1
            canvas.drawPath(path, paint)
            paint.strokeCap = Paint.Cap.BUTT
            paint.pathEffect = DashPathEffect(floatArrayOf(0.32f, 0.32f), 0f)
            paint.color = 0xFFE0393E.toInt()
            canvas.drawPath(path, paint)
        }

        private fun bauble(canvas: Canvas) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            paint.color = 0xFFE8C15A.toInt()
            canvas.drawRect(-0.25f, -1.25f, 0.25f, -0.85f, paint)
            paint.color = 0xFF3F8FE0.toInt()
            canvas.drawCircle(0f, 0f, 1f, paint)
            paint.color = 0xAAFFFFFF.toInt()
            canvas.drawCircle(-0.35f, -0.35f, 0.22f, paint)
        }
    }
}
