package com.github.yutaplug.fixes.christmas

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import java.util.Random

/** A string of lights that hangs from the bar at the top. They blink in steps, so nothing is drawn in between. */
internal class FairyLights : Effect() {
    private val wire = Path()
    private var wireWidth = 0f
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f
    }
    private val bulb = Paint(Paint.ANTI_ALIAS_FLAG)

    private fun hang(x: Float, width: Float): Float {
        val arcs = Math.max(1, Math.round(width / 120f))
        return 2f + Math.abs(sin(x / width * Math.PI * arcs)) * 16f
    }

    override fun draw(canvas: Canvas, stage: Stage) {
        val width = stage.width
        if (width <= 0f) return
        if (wireWidth != width) {
            wireWidth = width
            wire.rewind()
            wire.moveTo(0f, hang(0f, width))
            var x = 4f
            while (x < width + 4f) {
                wire.lineTo(x, hang(x, width))
                x += 4f
            }
        }
        val shown = stage.fade * stage.appear
        canvas.save()
        canvas.translate(0f, stage.top)
        canvas.drawPath(wire, line.tint(WIRE, shown))
        val step = (stage.seconds / STEP).toLong()
        var n = 0
        var x = GAP / 2
        while (x < width) {
            val y = hang(x, width) + 6f
            val color = COLORS[n % COLORS.size]
            if ((n + step) % 3 != 0L) {
                canvas.drawCircle(x, y, 11f, bulb.tint(color, 0.25f * shown))
                bulb.tint(color, shown)
            } else {
                bulb.tint(color, 0.4f * shown)
            }
            canvas.drawOval(x - 3.5f, y - 5.5f, x + 3.5f, y + 5.5f, bulb)
            n++
            x += GAP
        }
        canvas.restore()
    }

    override fun rest(stage: Stage): Long =
        if (stage.seconds < 1) 0L else ((STEP - stage.seconds % STEP) * 1000).toLong() + 1

    private companion object {
        const val GAP = 26f
        const val STEP = 0.7
        const val WIRE = 0xFF2F6B43.toInt()
        val COLORS = intArrayOf(0xFFFF5A5F.toInt(), 0xFFFFD34D.toInt(), 0xFF4ADE80.toInt(), 0xFF5BB8FF.toInt())
    }
}

/** Ice that grows in from the four corners, and glints. */
internal class Frost : Effect() {
    private class Glint(random: Random) {
        val x = random.nextFloat()
        val y = random.nextFloat()
        val phase = random.nextFloat() * 6.28f
    }

    /** One fern of ice of length 1, pointing up. */
    private val fern = FloatArray(4 + 6 * 8).also { lines ->
        lines[3] = -1f
        var n = 0
        while (n < 6) {
            val at = 0.18f + n * 0.13f
            val branch = 0.34f * (1.05f - at)
            var side = 0
            while (side < 2) {
                val i = 4 + n * 8 + side * 4
                lines[i + 1] = -at
                lines[i + 2] = if (side == 0) -branch else branch
                lines[i + 3] = -at - branch * 0.7f
                side++
            }
            n++
        }
    }
    private val lengths = Random().let { random -> FloatArray(4 * FERNS) { 85f + random.nextFloat() * 50f } }
    private val glints = Random().let { random -> Array(14) { Glint(random) } }
    private val ice = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    override fun draw(canvas: Canvas, stage: Stage) {
        val growth = Math.min(1f, (stage.seconds / 3).toFloat())
        if (growth <= 0.03f) return
        val color = if (stage.light) Snow.ICE else 0xFFD9EFFF.toInt()
        // Fainter when it stays over the buttons in the corners.
        ice.tint(color, (if (stage.endless) 0.4f else 0.65f) * stage.fade)
        var corner = 0
        while (corner < 4) {
            val right = corner % 2 == 1
            val bottom = corner >= 2
            var n = 0
            while (n < FERNS) {
                val length = lengths[corner * FERNS + n] * growth
                canvas.save()
                canvas.translate(if (right) stage.width else 0f, if (bottom) stage.height else 0f)
                canvas.scale(if (right) -length else length, if (bottom) length else -length)
                // From along the side to along the top or bottom.
                canvas.rotate(90f * n / (FERNS - 1))
                ice.strokeWidth = 1.1f / length
                canvas.drawLines(fern, ice)
                canvas.restore()
                n++
            }
            corner++
        }
        ice.strokeWidth = 1.2f
        for ((n, glint) in glints.withIndex()) {
            val shine = sin(stage.seconds * 1.6 + glint.phase)
            if (shine <= 0f) continue
            val x = if (n % 2 == 0) glint.x * 40f else stage.width - glint.x * 40f
            // Only at the corners, where the ice is.
            val y = if (n % 4 < 2) glint.y * 110f else stage.height - glint.y * 110f
            val size = 5f * shine
            ice.tint(if (stage.light) Snow.ICE else -1, shine * growth * stage.fade)
            canvas.drawLine(x - size, y, x + size, y, ice)
            canvas.drawLine(x, y - size, x, y + size, ice)
        }
    }

    private companion object {
        const val FERNS = 7
    }
}

/** Snow that piles up on the chat box, or at the bottom of a screen without one, until a snowman stands in it. */
internal class SnowPile(private val density: Float) : Effect() {
    override val onGround: Boolean get() = true

    private val heap = Path()
    private var heapWidth = 0f
    private val snow = Paint(Paint.ANTI_ALIAS_FLAG)
    private var snowman: Sprite? = null
    private var snowmanLight = false

    override fun draw(canvas: Canvas, stage: Stage) {
        val width = stage.width
        if (width <= 0f) return
        if (heapWidth != width) {
            heapWidth = width
            heap.rewind()
            heap.moveTo(0f, 0f)
            var x = 0f
            while (x < width + 6f) {
                heap.lineTo(x, -14f - sin(x / 43.0) * 5f - sin(x / 20.0 + 1) * 2f)
                x += 6f
            }
            heap.lineTo(x, 0f)
            heap.close()
        }
        val growth = growth(stage)
        val color = if (stage.light) SHADED else WHITE
        canvas.save()
        canvas.clipRect(0f, 0f, width, stage.ground)
        canvas.translate(0f, stage.ground)
        val size = Math.min(1f, (growth - 0.6f) / 0.3f)
        if (size > 0f) {
            var sprite = snowman
            if (sprite == null || snowmanLight != stage.light) {
                sprite = sprite(density, 40f, 76f, 20f, 72f) { drawSnowman(it, color) }
                snowman = sprite
                snowmanLight = stage.light
            }
            sprite.draw(canvas, width - 62f, -8f, stage.fade, size)
        }
        canvas.translate(0f, (1f - growth) * HEIGHT)
        canvas.drawPath(heap, snow.tint(color, stage.fade))
        canvas.restore()
    }

    private fun growth(stage: Stage): Float =
        Math.min(1.0, stage.seconds / if (stage.endless) 40.0 else 6.0).toFloat()

    override fun rest(stage: Stage): Long = if (growth(stage) < 1f) 0L else Long.MAX_VALUE

    private companion object {
        const val HEIGHT = 22f
        const val WHITE = 0xFFF4F9FF.toInt()
        const val SHADED = 0xFFC4DCF3.toInt()

        fun drawSnowman(canvas: Canvas, color: Int) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            canvas.scale(1.45f, 1.45f)
            paint.color = color
            canvas.drawCircle(0f, -9f, 12f, paint)
            canvas.drawCircle(0f, -27f, 8.5f, paint)
            paint.color = 0xFFD8383D.toInt()
            canvas.drawRect(-7.5f, -21.5f, 7.5f, -18f, paint)
            canvas.drawRect(3f, -19f, 6.5f, -9f, paint)
            paint.color = 0xFF2A2D33.toInt()
            canvas.drawCircle(-3f, -29f, 1.2f, paint)
            canvas.drawCircle(3f, -29f, 1.2f, paint)
            canvas.drawCircle(-1f, -13f, 1.1f, paint)
            canvas.drawCircle(-1f, -8f, 1.1f, paint)
            canvas.drawRect(-8.5f, -36f, 8.5f, -33.5f, paint)
            canvas.drawRect(-5.5f, -46f, 5.5f, -36f, paint)
            paint.color = 0xFFFF8A2A.toInt()
            val nose = Path()
            nose.moveTo(0f, -28f)
            nose.lineTo(-8f, -25.8f)
            nose.lineTo(0f, -25f)
            nose.close()
            canvas.drawPath(nose, paint)
        }
    }
}
