package com.github.yutaplug.fixes.profilestyles

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.View
import com.aliucord.Logger
import org.json.JSONObject
import java.util.Random

/**
 * A profile effect drawn over a profile: its layers (`effects` of the effect's collectible item, docs.discord.food
 * Profile Effect Animation) are APNGs placed in px on a 450 px wide profile, each shown from `start` for `duration`
 * ms, and again every `duration + loopDelay` ms when it loops; like Discord's client, it starts half a second after
 * the profile opens.
 *
 * Frames are decoded on one background thread per profile, only while the view is on screen. The view takes no
 * touches, so the profile under it works as before.
 */
internal class EffectView(context: Context) : View(context) {
    private class Layer(
        val src: String,
        val start: Long,
        val duration: Long,
        val loop: Boolean,
        val loopDelay: Long,
        val x: Float,
        val y: Float,
        val width: Float,
        val height: Float,
    ) {
        /** Read once and shared by the copies; never changed after. */
        @Volatile var clip: ApngClip? = null
        var playback: ApngPlayback? = null

        /** The same layer without playback state, for a new worker (the old one frees its own copies). */
        fun fresh() = Layer(src, start, duration, loop, loopDelay, x, y, width, height).also { it.clip = clip }
        var cycle = -1L
        var nextFrameAt = 0L
        var holding = false

        @Volatile var showing = false
    }

    private val logger = Logger("Fixes/ProfileEffect")
    private var layers: List<Layer> = emptyList()
    private var thread: HandlerThread? = null
    @Volatile private var worker: Handler? = null
    private var startedAt = 0L
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val area = RectF()

    /** Set from the main thread when a new effect is shown, so an older one's late downloads are dropped. */
    @Volatile private var generation = 0

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** Shows the effect described by [item], or nothing for null. */
    fun show(item: JSONObject?) {
        stopWorker()
        layers = if (item == null) emptyList() else parse(item)
        contentDescription = item?.optString("accessibilityLabel")?.takeIf { it.isNotEmpty() }
        generation++
        invalidate()
        if (layers.isNotEmpty() && isAttachedToWindow) startWorker()
    }

    private fun parse(item: JSONObject): List<Layer> {
        val list = item.optJSONArray("effects") ?: return emptyList()
        val entries = ArrayList<Pair<Int, JSONObject>>()
        var index = 0
        while (index < list.length()) {
            val effect = list.optJSONObject(index++) ?: continue
            entries.add(Pair(effect.optInt("zIndex"), effect))
        }
        entries.sortBy { it.first }
        // One random pick for every layer that has alternatives, like Discord's client.
        val pick = Random().nextInt(1000)
        return entries.mapNotNull { (_, effect) ->
            val sources = effect.optJSONArray("randomizedSources")
            val src = if (sources != null && sources.length() > 0) {
                sources.optJSONObject(pick % sources.length())?.optString("src")
            } else {
                effect.optString("src")
            }
            if (src.isNullOrEmpty()) return@mapNotNull null
            val position = effect.optJSONObject("position")
            Layer(
                src,
                effect.optLong("start"),
                Math.max(1L, effect.optLong("duration")),
                effect.optBoolean("loop"),
                Math.max(0L, effect.optLong("loopDelay")),
                position?.optDouble("x", 0.0)?.toFloat() ?: 0f,
                position?.optDouble("y", 0.0)?.toFloat() ?: 0f,
                effect.optDouble("width", 0.0).toFloat(),
                effect.optDouble("height", 0.0).toFloat(),
            )
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (layers.isNotEmpty()) startWorker()
    }

    override fun onDetachedFromWindow() {
        stopWorker()
        super.onDetachedFromWindow()
    }

    private fun startWorker() {
        if (thread != null) return
        layers = layers.map { it.fresh() }
        val started = HandlerThread("Fixes profile effect").apply { start() }
        thread = started
        val handler = Handler(started.looper)
        worker = handler
        startedAt = SystemClock.uptimeMillis() + INTRO_DELAY_MS
        val own = layers
        val gen = generation
        handler.post { load(own, gen, handler) }
    }

    private fun stopWorker() {
        val handler = worker ?: return
        val own = layers
        worker = null
        thread = null
        handler.removeCallbacksAndMessages(null)
        // Freed on the worker, which may still be drawing a frame into them.
        handler.post {
            for (layer in own) {
                layer.showing = false
                layer.playback?.release()
                layer.playback = null
                layer.cycle = -1
            }
            handler.looper.quit()
        }
    }

    /** On the worker: downloads and reads each layer, then starts playing. */
    private fun load(own: List<Layer>, gen: Int, handler: Handler) {
        val scale = resources.displayMetrics.widthPixels / BASE_WIDTH
        for (layer in own) {
            if (gen != generation) return
            if (layer.clip != null) continue
            val file = AssetFiles.get(layer.src) ?: continue
            if (file.length() > MAX_FILE_BYTES) continue
            layer.clip = try {
                ApngClip.read(file.readBytes())
            } catch (e: Throwable) {
                logger.warn("Couldn't read an effect layer: ${e.message}")
                null
            }
        }
        if (gen != generation) return
        for (layer in own) {
            val clip = layer.clip ?: continue
            if (layer.playback != null) continue
            // At the size it's shown, but never more than about half a megapixel.
            val shownWidth = (if (layer.width > 0) layer.width else clip.width.toFloat()) * scale
            var playScale = shownWidth / clip.width
            val pixels = clip.width * clip.height * playScale * playScale
            if (pixels > MAX_PIXELS) playScale *= Math.sqrt((MAX_PIXELS / pixels).toDouble()).toFloat()
            layer.playback = try {
                ApngPlayback(clip, Math.min(1f, playScale))
            } catch (_: Throwable) {
                null
            }
        }
        tick(own, gen, handler)
    }

    /** On the worker: shows, hides and advances each layer for the time now, then waits for the next change. */
    private fun tick(own: List<Layer>, gen: Int, handler: Handler) {
        if (gen != generation || worker !== handler) return
        val now = SystemClock.uptimeMillis()
        val time = now - startedAt
        var wake = now + IDLE_WAKE_MS
        var changed = false
        for (layer in own) {
            val playback = layer.playback ?: continue
            val cycleLength = layer.duration + layer.loopDelay
            val cycle: Long
            val visible: Boolean
            val endsAt: Long
            if (time < layer.start) {
                cycle = -1
                visible = false
                endsAt = startedAt + layer.start
            } else if (layer.loop) {
                cycle = (time - layer.start) / cycleLength
                val into = (time - layer.start) % cycleLength
                visible = into < layer.duration
                endsAt = now + (if (visible) layer.duration - into else cycleLength - into)
            } else {
                cycle = 0
                visible = time < layer.start + layer.duration
                endsAt = if (visible) startedAt + layer.start + layer.duration else Long.MAX_VALUE
            }
            if (visible && cycle != layer.cycle) {
                layer.cycle = cycle
                playback.reset()
                layer.holding = false
                layer.nextFrameAt = now
            }
            if (visible && !layer.holding && now >= layer.nextFrameAt) {
                val delay = playback.advance()
                if (delay < 0) {
                    layer.holding = true
                } else {
                    // Behind by a lot (a slow phone): skip ahead instead of rushing frames.
                    layer.nextFrameAt = if (now - layer.nextFrameAt > 250) now + delay else layer.nextFrameAt + delay
                }
                changed = true
            }
            if (layer.showing != visible) {
                layer.showing = visible
                changed = true
            }
            if (visible && !layer.holding) wake = Math.min(wake, layer.nextFrameAt)
            wake = Math.min(wake, endsAt)
        }
        if (changed) postInvalidateOnAnimation()
        handler.postAtTime({ tick(own, gen, handler) }, Math.max(now + 8, wake))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (layers.isEmpty() || width == 0) return
        val scale = width / BASE_WIDTH
        for (layer in layers) {
            if (!layer.showing) continue
            val playback = layer.playback ?: continue
            val frame = playback.frame ?: continue
            if (frame.isRecycled) continue
            val clip = layer.clip ?: continue
            val w = if (layer.width > 0) layer.width else clip.width.toFloat()
            val h = if (layer.height > 0) layer.height else clip.height.toFloat()
            area.set(layer.x * scale, layer.y * scale, (layer.x + w) * scale, (layer.y + h) * scale)
            canvas.drawBitmap(frame, null, area, paint)
        }
    }

    private companion object {
        const val BASE_WIDTH = 450f
        const val INTRO_DELAY_MS = 500L
        const val IDLE_WAKE_MS = 1000L
        const val MAX_PIXELS = 500_000f
        const val MAX_FILE_BYTES = 12L * 1024 * 1024
    }
}

/** Shows the effect with that SKU (main thread), fetching its item when it isn't [known]. */
internal fun EffectView.showSku(sku: Long, known: JSONObject? = null) {
    if (sku == 0L) {
        setTag(EFFECT_SKU_TAG, null)
        show(null)
        return
    }
    if (getTag(EFFECT_SKU_TAG) == sku) return
    setTag(EFFECT_SKU_TAG, sku)
    if (known != null) return show(known)
    CollectibleItems.get(sku, ProfileLooks.TYPE_EFFECT) { item ->
        if (getTag(EFFECT_SKU_TAG) == sku) show(item)
    }
}

private val EFFECT_SKU_TAG get() = TagKeys.effectSku

