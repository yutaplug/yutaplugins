package com.github.yutaplug.fixes.profilestyles

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import com.aliucord.Utils
import org.json.JSONObject

/**
 * The top of a profile frame (a collectible item of type 3): its staples anchored to the top, the part that sits on
 * the profile's top edge and reaches [overflowTop] above it (in the frame's own px, for a profile [innerWidth] wide,
 * [overflowHorizontal] more on each side). The frame's other parts (rails and borders down the sides, the bottom
 * staple) aren't kept: on a sheet as tall as a phone's profile they'd only be in the way.
 * Front layers are drawn over the profile, back layers behind it. [layers] has the back ones first, in the order
 * they're drawn: Discord's list can have a front layer before a back one.
 */
internal class FrameArt(
    val innerWidth: Float,
    val overflowTop: Float,
    val overflowHorizontal: Float,
    val layers: List<Layer>,
) {
    class Layer(val front: Boolean) {
        @Volatile var image: Bitmap? = null
    }

    companion object {
        /** From the item; images are loaded after, on a background thread ([load]). */
        fun of(sku: Long, item: JSONObject): Pair<FrameArt, List<Pair<Layer, String>>>? {
            val list = item.optJSONArray("layers") ?: return null
            val inner = item.optDouble("inner_width", 0.0).toFloat()
            if (inner <= 0f) return null
            val back = ArrayList<Layer>()
            val front = ArrayList<Layer>()
            val sources = ArrayList<Pair<Layer, String>>()
            var index = 0
            while (index < list.length()) {
                val json = list.optJSONObject(index++) ?: continue
                val id = json.optString("id")
                if (id.isEmpty() || json.optString("type") != "staple" || json.optString("anchor", "top") != "top") continue
                val layer = Layer(json.optString("order") != "back")
                (if (layer.front) front else back).add(layer)
                sources.add(Pair(layer, "https://cdn.discordapp.com/media/v1/collectibles-shop/$sku/$id/static"))
            }
            if (sources.isEmpty()) return null
            val art = FrameArt(
                inner,
                item.optDouble("overflow_top", 0.0).toFloat(),
                item.optDouble("overflow_horizontal", 0.0).toFloat(),
                back + front,
            )
            return Pair(art, sources)
        }

        private const val MAX_PIXELS = 1_200_000L

        /** Downloads and decodes the layers' images, about [width] px wide (background thread). */
        fun load(sources: List<Pair<Layer, String>>, width: Int) {
            for ((layer, url) in sources) {
                val file = AssetFiles.get(url) ?: continue
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.path, bounds)
                if (bounds.outWidth <= 0) continue
                var sample = 1
                while (bounds.outWidth / (sample * 2) >= width) sample *= 2
                while ((bounds.outWidth / sample).toLong() * (bounds.outHeight / sample) > MAX_PIXELS) sample *= 2
                layer.image = try {
                    BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
                } catch (_: Throwable) {
                    null
                }
            }
        }
    }
}

/**
 * The top of a profile frame, on the bottom sheet itself (not its scrolling content), so it stays at the sheet's top
 * edge and reaches above it like desktop's frame reaches above the profile card. The view is moved up by the
 * frame's top overflow; the sheet and its parent let it draw outside them ([SheetLooks]). Back layers are only seen
 * where they stick out above the sheet, since the profile covers them everywhere else. Takes no touches.
 */
internal class FrameView(context: Context) : View(context) {
    private var art: FrameArt? = null
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val area = RectF()

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun show(art: FrameArt?) {
        this.art = art
        requestLayout()
        invalidate()
    }

    /** Like desktop: the profile (the sheet's width) is the frame's inner width; its side overflow goes past the screen. */
    private fun scale(frame: FrameArt, width: Int) = width / frame.innerWidth

    /** How wide the whole frame is drawn: the profile and the side overflow on each side. */
    private fun frameWidth(frame: FrameArt, width: Int) = width + 2 * frame.overflowHorizontal * scale(frame, width)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val frame = art
        if (frame == null || width <= 0) {
            setMeasuredDimension(width, 0)
            translationY = 0f
            return
        }
        var height = 0f
        for (layer in frame.layers) {
            val image = layer.image ?: continue
            if (image.width > 0) height = Math.max(height, frameWidth(frame, width) * image.height / image.width)
        }
        setMeasuredDimension(width, Math.ceil(height.toDouble()).toInt())
        translationY = -frame.overflowTop * scale(frame, width)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val frame = art ?: return
        val w = width.toFloat()
        if (w <= 0f) return
        val above = frame.overflowTop * scale(frame, width)
        val full = frameWidth(frame, width)
        val left = (w - full) / 2
        for (layer in frame.layers) {
            val image = layer.image ?: continue
            if (image.isRecycled || image.width == 0) continue
            area.set(left, 0f, left + full, full * image.height / image.width)
            if (layer.front) {
                canvas.drawBitmap(image, null, area, paint)
            } else {
                canvas.save()
                canvas.clipRect(0f, 0f, w, above)
                canvas.drawBitmap(image, null, area, paint)
                canvas.restore()
            }
        }
    }
}

/**
 * Fetches a frame SKU's images (and its item, when it isn't [known]), then shows it (main thread). [profileWidth] is
 * how wide the profile it's on is, in px.
 */
internal fun showFrameSku(
    sku: Long,
    view: FrameView,
    known: JSONObject? = null,
    profileWidth: Int = view.resources.displayMetrics.widthPixels,
) {
    if (sku == 0L) {
        view.setTag(FRAME_SKU_TAG, null)
        view.show(null)
        return
    }
    if (view.getTag(FRAME_SKU_TAG) == sku) return
    view.setTag(FRAME_SKU_TAG, sku)
    if (known != null) return loadFrame(sku, known, view, profileWidth)
    CollectibleItems.get(sku, ProfileLooks.TYPE_FRAME) { item ->
        if (item != null && view.getTag(FRAME_SKU_TAG) == sku) loadFrame(sku, item, view, profileWidth)
    }
}

private fun loadFrame(sku: Long, item: JSONObject, view: FrameView, profileWidth: Int) {
    val (art, sources) = FrameArt.of(sku, item) ?: return
    Utils.threadPool.execute {
        FrameArt.load(sources, (profileWidth * 1.3f).toInt())
        Utils.mainThread.post {
            if (view.getTag(FRAME_SKU_TAG) == sku) view.show(art)
        }
    }
}

private val FRAME_SKU_TAG get() = TagKeys.frameSku
