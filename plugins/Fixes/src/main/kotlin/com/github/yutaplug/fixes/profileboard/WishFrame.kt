package com.github.yutaplug.fixes.profileboard

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Region
import android.view.View
import com.aliucord.Utils
import com.github.yutaplug.fixes.modernlayout.ModernColors
import com.github.yutaplug.fixes.profilestyles.CollectibleItems
import com.github.yutaplug.fixes.profilestyles.FrameArt
import com.github.yutaplug.fixes.profilestyles.ProfileLooks
import org.json.JSONObject

/**
 * A profile frame around a small empty profile, as in newer Discord's Shop: the whole frame, unlike on a profile,
 * where only its top is drawn ([FrameArt]). A frame is made for a profile `inner_width` wide and reaches past it by its
 * overflows. Its layers are as wide as the frame: staples at its top or bottom, rails along its sides, and borders,
 * which repeat all the way down. Back layers are only seen outside the profile.
 */
@SuppressLint("ViewConstructor")
internal class WishFrame(context: Context, sku: Long, known: JSONObject?) : View(context) {
    private class Piece(val type: String, val anchor: String, val layer: FrameArt.Layer)

    private var innerWidth = 1f
    private var overTop = 0f
    private var overBottom = 0f
    private var overSide = 0f

    /** The back ones first. Set once their pictures are loaded. */
    private var pieces: List<Piece> = emptyList()

    private val shapes = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pictures = Paint(Paint.FILTER_BITMAP_FLAG)
    private val area = RectF()
    private val profile = RectF()
    private val logo = Paint(Paint.ANTI_ALIAS_FLAG)

    /** The thin line around the profile. */
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        val strong = ModernColors.strong(context) and 0xFFFFFF
        shapes.color = strong or (SHAPE_ALPHA shl 24)
        logo.color = strong or (LOGO_ALPHA shl 24)
        edge.color = shapes.color
        edge.style = Paint.Style.STROKE
        edge.strokeWidth = resources.displayMetrics.density
        if (known?.optJSONArray("layers") != null) {
            load(sku, known)
        } else if (sku != 0L) {
            CollectibleItems.get(sku, ProfileLooks.TYPE_FRAME) { item -> if (item != null) load(sku, item) }
        }
    }

    private fun load(sku: Long, item: JSONObject) {
        val list = item.optJSONArray("layers") ?: return
        val inner = item.optDouble("inner_width", 0.0).toFloat()
        if (inner <= 0f) return
        val back = ArrayList<Piece>()
        val front = ArrayList<Piece>()
        val sources = ArrayList<Pair<FrameArt.Layer, String>>()
        var i = 0
        while (i < list.length()) {
            val json = list.optJSONObject(i++) ?: continue
            val id = json.optString("id")
            // Discord leaves the responsive ones, for tall profiles, out of its preview too.
            if (id.isEmpty() || json.optBoolean("responsive")) continue
            val layer = FrameArt.Layer(json.optString("order") != "back")
            (if (layer.front) front else back).add(Piece(json.optString("type"), json.optString("anchor", "top"), layer))
            sources.add(Pair(layer, "https://cdn.discordapp.com/media/v1/collectibles-shop/$sku/$id/static"))
        }
        // A tile is less than half the screen wide.
        val width = resources.displayMetrics.widthPixels / 2
        Utils.threadPool.execute {
            FrameArt.load(sources, width)
            Utils.mainThread.post {
                innerWidth = inner
                overTop = item.optDouble("overflow_top", 0.0).toFloat()
                overBottom = item.optDouble("overflow_bottom", 0.0).toFloat()
                overSide = item.optDouble("overflow_horizontal", 0.0).toFloat()
                pieces = back + front
                invalidate()
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val side = width.toFloat()
        profile.set(side * 0.172f, side * 0.167f, side * 0.83f, side * 0.88f)
        for (piece in pieces) if (!piece.layer.front) drawPiece(canvas, piece)
        drawProfile(canvas, side)
        for (piece in pieces) if (piece.layer.front) drawPiece(canvas, piece)
    }

    /** The empty profile, measured from newer Discord's. */
    private fun drawProfile(canvas: Canvas, side: Float) {
        val x = side * 0.309f
        val y = side * 0.398f
        val gap = side * 0.1f
        // The banner, cut out around the picture.
        canvas.save()
        cutOut.reset()
        cutOut.addCircle(x, y, gap, android.graphics.Path.Direction.CW)
        @Suppress("DEPRECATION")
        canvas.clipPath(cutOut, Region.Op.DIFFERENCE)
        canvas.drawRect(profile.left, profile.top, profile.right, side * 0.396f, shapes)
        canvas.restore()
        // The picture, with a hole for the status.
        canvas.save()
        cutOut.reset()
        cutOut.addCircle(side * 0.367f, side * 0.459f, side * 0.027f, android.graphics.Path.Direction.CW)
        @Suppress("DEPRECATION")
        canvas.clipPath(cutOut, Region.Op.DIFFERENCE)
        canvas.drawCircle(x, y, side * 0.089f, shapes)
        canvas.restore()
        canvas.drawCircle(side * 0.367f, side * 0.459f, side * 0.02f, shapes)
        ClydeShape.place(cutOut, x, y, side * 0.1076f)
        canvas.drawPath(cutOut, logo)
        canvas.drawRect(profile, edge)
        var i = 0
        while (i < LINES.size) {
            val tall = side * LINES[i + 2]
            val middle = side * LINES[i]
            area.set(side * 0.22f, middle - tall / 2, side * (0.22f + LINES[i + 1]), middle + tall / 2)
            canvas.drawRoundRect(area, tall / 2, tall / 2, shapes)
            i += 3
        }
    }

    private val cutOut = android.graphics.Path()

    private fun drawPiece(canvas: Canvas, piece: Piece) {
        val picture: Bitmap = piece.layer.image ?: return
        if (picture.width == 0) return
        val scale = profile.width() / innerWidth
        val left = profile.left - overSide * scale
        val right = profile.right + overSide * scale
        val tall = (right - left) * picture.height / picture.width
        canvas.save()
        if (!piece.layer.front) {
            @Suppress("DEPRECATION")
            canvas.clipRect(profile, Region.Op.DIFFERENCE)
        }
        if (piece.type == "staple") {
            val top = if (piece.anchor == "bottom") profile.bottom + overBottom * scale - tall else profile.top - overTop * scale
            area.set(left, top, right, top + tall)
            canvas.drawBitmap(picture, null, area, pictures)
        } else {
            canvas.clipRect(left, profile.top, right, profile.bottom)
            var top = when {
                piece.type == "border" || piece.anchor == "top" -> profile.top
                piece.anchor == "bottom" -> profile.bottom - tall
                else -> profile.centerY() - tall / 2
            }
            do {
                area.set(left, top, right, top + tall)
                canvas.drawBitmap(picture, null, area, pictures)
                top += tall
            } while (piece.type == "border" && top < profile.bottom && tall >= 1f)
        }
        canvas.restore()
    }

    private companion object {
        const val SHAPE_ALPHA = 0x14
        const val LOGO_ALPHA = 0x40

        /** The lines of text: the middle's height, the width and the thickness, as parts of the tile's side. */
        val LINES = floatArrayOf(
            0.56f, 0.211f, 0.037f,
            0.622f, 0.374f, 0.037f,
            0.722f, 0.131f, 0.027f,
            0.78f, 0.488f, 0.037f,
            0.841f, 0.524f, 0.037f,
        )
    }
}
