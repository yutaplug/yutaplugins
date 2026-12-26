package com.github.yutaplug.fixes.christmas

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import java.util.Random

/** Santa's sleigh and his reindeer, flying past now and then. */
internal class Sleigh(density: Float) : Effect() {
    // Everything is drawn in units of SCALE dp, from the front of the sleigh.
    private val sleigh = sprite(density, 46f * SCALE, 44f * SCALE, 43f * SCALE, 28f * SCALE) {
        it.scale(SCALE, SCALE)
        drawSleigh(it)
    }
    private val fur = Paint(Paint.ANTI_ALIAS_FLAG)
    private val lines = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    /** When it last set off, in seconds before now. */
    private fun since(stage: Stage): Double =
        if (stage.seconds < FIRST) -1.0 else (stage.seconds - FIRST) % EVERY

    override fun draw(canvas: Canvas, stage: Stage) {
        val since = since(stage)
        if (since < 0 || since > FLIGHT) return
        val way = (since / FLIGHT).toFloat()
        val start = -56f * SCALE
        val x = start + way * (stage.width + 162f * SCALE)
        val y = stage.height * (0.34f - 0.12f * sin(way * Math.PI))
        canvas.save()
        canvas.translate(x, y)
        canvas.save()
        canvas.scale(SCALE, SCALE)
        var n = 0
        while (n < 9) {
            val glow = 2f - n * 0.15f
            fur.tint(GOLD, (0.9f - n * 0.09f) * stage.fade)
            canvas.drawCircle(-47f - n * 7f, 4f + sin(n * 2.0 + stage.seconds * 5) * 6f, glow, fur)
            n++
        }
        lines.strokeWidth = 0.8f
        canvas.drawLine(-10f, 1f, 42f, -4f, lines.tint(REINS, stage.fade))
        drawDeer(canvas, stage, 14f, 0f, 0.0)
        drawDeer(canvas, stage, 36f, -3f, 1.0)
        canvas.drawCircle(47.5f, -8f, 1.6f, fur.tint(NOSE, stage.fade))
        canvas.restore()
        sleigh.draw(canvas, 0f, 0f, stage.fade)
        canvas.restore()
    }

    private fun drawDeer(canvas: Canvas, stage: Stage, x: Float, y: Float, phase: Double) {
        canvas.save()
        canvas.translate(x, y)
        lines.strokeWidth = 1.8f
        lines.tint(FUR, stage.fade)
        val step = sin(stage.seconds * 9 + phase) * 4f
        canvas.drawLine(5f, -1f, 7f, -6f, lines)
        canvas.drawLine(-4f, 2f, -5f - step, 9f, lines)
        canvas.drawLine(-4f, 2f, -4f + step, 9f, lines)
        canvas.drawLine(4f, 2f, 5f + step, 9f, lines)
        canvas.drawLine(4f, 2f, 4f - step, 9f, lines)
        lines.strokeWidth = 1f
        lines.tint(ANTLERS, stage.fade)
        canvas.drawLine(7f, -8f, 5f, -13f, lines)
        canvas.drawLine(6f, -10.5f, 8.5f, -13f, lines)
        canvas.drawLine(5.8f, -11f, 3f, -12f, lines)
        fur.tint(FUR, stage.fade)
        canvas.drawOval(-7f, -3.6f, 7f, 3.6f, fur)
        canvas.rotate(17f, 8f, -6f)
        canvas.drawOval(4.6f, -8.3f, 11.4f, -3.7f, fur)
        canvas.restore()
    }

    override fun rest(stage: Stage): Long {
        val since = since(stage)
        return when {
            since < 0 -> ((FIRST - stage.seconds) * 1000).toLong()
            since > FLIGHT -> ((EVERY - since) * 1000).toLong()
            else -> 0L
        }
    }

    private companion object {
        const val SCALE = 1.7f
        const val FIRST = 1.0
        const val FLIGHT = 8.5
        const val EVERY = 30.0
        const val GOLD = 0xFFF5C84C.toInt()
        const val REINS = 0xFFD9B26A.toInt()
        const val FUR = 0xFFB07A4A.toInt()
        const val ANTLERS = 0xFFCFA878.toInt()
        const val NOSE = 0xFFFF3B3B.toInt()

        fun drawSleigh(canvas: Canvas) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            // The sack, then Santa, behind the sleigh's side.
            paint.color = 0xFF8A5A33.toInt()
            canvas.drawCircle(-29f, -8f, 7f, paint)
            paint.color = 0xFFE0393E.toInt()
            canvas.drawCircle(-17f, -5f, 6.5f, paint)
            paint.color = 0xFFF3C9A5.toInt()
            canvas.drawCircle(-15.5f, -14f, 4.2f, paint)
            paint.color = -1
            canvas.drawCircle(-14.5f, -11f, 3.6f, paint)
            val hat = Path()
            hat.moveTo(-20f, -15.5f)
            hat.lineTo(-11.5f, -17f)
            hat.lineTo(-22f, -23.5f)
            hat.close()
            paint.color = 0xFFE0393E.toInt()
            canvas.drawPath(hat, paint)
            paint.color = -1
            canvas.drawCircle(-22f, -23.5f, 1.8f, paint)
            val side = Path()
            side.moveTo(-39f, -9f)
            side.quadTo(-36f, 7f, -25f, 7f)
            side.lineTo(-12f, 7f)
            side.quadTo(-5f, 5f, -6f, -4f)
            side.quadTo(-12f, -1f, -24f, -2f)
            side.quadTo(-34f, -3f, -39f, -9f)
            side.close()
            paint.color = 0xFFC62F35.toInt()
            canvas.drawPath(side, paint)
            val runner = Path()
            runner.moveTo(-41f, 11.5f)
            runner.lineTo(-7f, 11.5f)
            runner.quadTo(-1f, 11f, -1.5f, 6f)
            paint.color = 0xFFE8C15A.toInt()
            paint.style = Paint.Style.STROKE
            paint.strokeCap = Paint.Cap.ROUND
            paint.strokeWidth = 1.5f
            canvas.drawPath(runner, paint)
            canvas.drawLine(-29f, 7f, -29f, 11.5f, paint)
            canvas.drawLine(-14f, 7f, -14f, 11.5f, paint)
        }
    }
}

/** Stars that come and go, and a shooting star every few seconds. */
internal class Stars(density: Float) : Effect() {
    private class Star(random: Random) {
        val x = random.nextFloat()
        val y = random.nextFloat()
        val scale = 0.4f + random.nextFloat() * 0.6f
        val speed = 0.8f + random.nextFloat()
        val phase = random.nextFloat() * 6.28f
    }

    private val stars = Random().let { random -> Array(26) { Star(random) } }
    private val trail = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 2f
    }

    // For dark themes, then for light ones, where white and pale yellow can't be seen.
    private val sprites = arrayOf(
        star(density, 0xFFFFE9A8.toInt()),
        star(density, -1),
        star(density, 0xFFE6A700.toInt()),
        star(density, Snow.ICE),
    )

    override fun draw(canvas: Canvas, stage: Stage) {
        val first = if (stage.light) 2 else 0
        for ((n, star) in stars.withIndex()) {
            val shine = sin(stage.seconds * star.speed + star.phase)
            if (shine <= 0f) continue
            val sprite = sprites[first + if (n % 3 == 0) 1 else 0]
            sprite.draw(canvas, star.x * stage.width, star.y * stage.height, shine * stage.fade * stage.appear, star.scale)
        }
        val way = ((stage.seconds + 3) % 5 / 0.9).toFloat()
        if (way >= 1f) return
        val x = way * stage.width * 1.2f - 20f
        val y = stage.height * (0.12f + 0.28f * way)
        trail.tint(if (stage.light) 0xFFE6A700.toInt() else -1, (1f - way * 0.6f) * stage.fade)
        canvas.drawLine(x - 55f, y - 27f, x, y, trail)
    }

    private companion object {
        const val RADIUS = 9f

        fun star(density: Float, color: Int): Sprite =
            sprite(density, RADIUS * 2, RADIUS * 2, RADIUS, RADIUS) { canvas ->
                val path = Path()
                var n = 0
                while (n < 8) {
                    val reach = if (n % 2 == 0) RADIUS else RADIUS * 0.26f
                    val angle = n * Math.PI / 4
                    val x = Math.sin(angle).toFloat() * reach
                    val y = -Math.cos(angle).toFloat() * reach
                    if (n == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    n++
                }
                path.close()
                canvas.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color })
            }
    }
}

/** Three slow curtains of light at the top. Each is one small picture of a gradient, stretched over a waving grid. */
internal class NorthernLights : Effect() {
    private val curtains = arrayOf(
        curtain(0x3DF5A5),
        curtain(0x4BB8FF),
        curtain(0xA77BFF),
    )

    /** x and y of the grid's points: the upper row, then the lower one. */
    private val points = FloatArray((COLUMNS + 1) * 4)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)

    override fun draw(canvas: Canvas, stage: Stage) {
        val strength = if (stage.light) 0.65f else 0.5f
        paint.alpha = (255 * strength * stage.fade * stage.appear).toInt()
        val row = (COLUMNS + 1) * 2
        var n = 0
        while (n < curtains.size) {
            val phase = n * 2.0
            var column = 0
            while (column <= COLUMNS) {
                val x = stage.width * column / COLUMNS
                val top = stage.top - 24f + n * 28f + sin(x / 62.0 + stage.seconds * 0.7 + phase) * 20f
                val length = 125f + sin(x / 34.0 + stage.seconds + phase) * 36f
                val i = column * 2
                points[i] = x
                points[i + 1] = top
                points[row + i] = x
                points[row + i + 1] = top + length
                column++
            }
            canvas.drawBitmapMesh(curtains[n], COLUMNS, 1, points, 0, null, 0, paint)
            n++
        }
    }

    /** It moves slowly enough for half the frames. */
    override fun rest(stage: Stage): Long = if (stage.seconds < 1) 0L else 60L

    private companion object {
        const val COLUMNS = 28
        const val ROWS = 64

        /** [color] from nothing at the top, quickly to full, and slowly to nothing at the bottom. */
        fun curtain(color: Int): Bitmap {
            val pixels = IntArray(2 * ROWS)
            var y = 0
            while (y < ROWS) {
                val at = y / (ROWS - 1f)
                val opacity = if (at < 0.25f) at / 0.25f else (1f - at) / 0.75f
                val pixel = ((200 * opacity).toInt() shl 24) or color
                pixels[2 * y] = pixel
                pixels[2 * y + 1] = pixel
                y++
            }
            return Bitmap.createBitmap(pixels, 2, ROWS, Bitmap.Config.ARGB_8888)
        }
    }
}
