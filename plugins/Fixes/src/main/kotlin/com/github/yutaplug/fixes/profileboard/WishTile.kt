package com.github.yutaplug.fixes.profileboard

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Resources
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.core.content.res.ResourcesCompat
import com.aliucord.Utils
import com.discord.stores.StoreStream
import com.facebook.drawee.generic.GenericDraweeHierarchy
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.ThemeUi

/**
 * One wish list item, drawn like newer Discord's Shop card for it: a rounded square with only the item's picture (its
 * name is the tile's description, and a tap shows it). Sizes follow the web app's card, which is 133 px square:
 * - a decoration goes around a placeholder avatar,
 * - a profile effect's thumbnail (which has a faint profile drawn in) fills the tile's width from its top,
 * - a nameplate is the middle row of five placeholder members, the list faded toward its ends,
 * - a bundle's front picture fills the tile,
 * - Nitro is the Shop's Nitro Wumpus over the NITRO logo (stills of its animation, shipped with Fixes).
 * Items the person already owns are drawn at half opacity with a check over them.
 */
@SuppressLint("ViewConstructor")
internal class WishTile(context: Context, item: WishItem, own: Resources?) : ViewGroup(context) {
    /** Where a layer goes, as parts of the tile's side. */
    private class Place(val left: Float, val top: Float, val wide: Float, val tall: Float)

    private val places = HashMap<View, Place>()

    /** Placeholder shapes in web px (the card is [WEB_SIDE] wide) and their opacity, drawn over the pictures. */
    private class Shape(val bounds: RectF, val round: Boolean, val alpha: Float)

    private val shapes = ArrayList<Shape>()
    private val placeholder = Paint(Paint.ANTI_ALIAS_FLAG)
    private val placeholderAlpha: Int
    private val check: Drawable?
    private val owned = item.owned
    private val scratch = RectF()

    init {
        contentDescription = item.name
        val base = ThemeUi.color(context, "colorInteractiveNormal", Color.LTGRAY)
        background = GradientDrawable().apply {
            cornerRadius = ThemeUi.dp(context, 12).toFloat()
            // A little lighter (or darker, in the light theme) than the card under it, with a faint edge.
            setColor(Color.argb(28, Color.red(base), Color.green(base), Color.blue(base)))
            setStroke(Math.max(1, ThemeUi.dp(context, 1) / 2), Color.argb(24, Color.red(base), Color.green(base), Color.blue(base)))
        }
        clipToOutline = true
        setWillNotDraw(false)
        placeholderAlpha = 40
        placeholder.color = Color.rgb(Color.red(base), Color.green(base), Color.blue(base))
        check = if (owned) {
            Utils.getResId("ic_check_white_24dp", "drawable").takeIf { it != 0 }?.let { context.getDrawable(it)?.mutate() }
        } else {
            null
        }
        setOnClickListener {
            Utils.showToast(listOfNotNull(item.name, item.kind, if (owned) "Owned" else null).joinToString(" · "))
        }

        when (item.look) {
            WishItem.LOOK_NITRO -> nitro(own)
            WishItem.LOOK_DECORATION -> {
                // The Shop's avatar is 80 of the card's 133 px; decorations are drawn 1.2 times an avatar's size.
                placeholderAvatar()?.let { add(it, centered(80f / WEB_SIDE, 0.5f)) }
                add(picture(item.image, FIT_CENTER), centered(96f / WEB_SIDE, 0.5f))
            }
            // As wide as the tile and from its top (object-fit: cover, top); taller than the tile so a tall
            // thumbnail isn't shrunk to fit, the rest cut off at the tile's edge.
            WishItem.LOOK_EFFECT -> add(picture(item.image, FIT_START), Place(0f, 0f, 1f, 3f))
            WishItem.LOOK_NAMEPLATE -> nameplateList(item.image)
            WishItem.LOOK_FILL -> add(picture(item.image, null), Place(0f, 0f, 1f, 1f))
            else -> add(picture(item.image, FIT_CENTER), Place(0.08f, 0.08f, 0.84f, 0.84f))
        }
        if (owned) {
            var i = 0
            while (i < childCount) getChildAt(i++).let { it.alpha *= OWNED_ALPHA }
        }
    }

    /** The Nitro still for the theme, or 126.21's own Nitro art if Fixes' copy can't be loaded. */
    private fun nitro(own: Resources?) {
        val light = try {
            StoreStream.getUserSettingsSystem().theme == "light"
        } catch (_: Throwable) {
            false
        }
        val id = own?.getIdentifier(if (light) "wishlist_nitro_light" else "wishlist_nitro", "drawable", "com.github.yutaplug.fixes") ?: 0
        val still = if (id != 0) {
            try {
                ResourcesCompat.getDrawable(own!!, id, null)
            } catch (_: Throwable) {
                null
            }
        } else {
            null
        }
        if (still != null) {
            add(ImageView(context).apply {
                setImageDrawable(still)
                scaleType = ImageView.ScaleType.FIT_CENTER
            }, Place(0f, 0f, 1f, 1f))
            return
        }
        discordImage("img_premium_subscription_header")?.let { add(it, Place(0.19f, 0.15f, 0.62f, 0.5f)) }
        discordImage("img_logo_nitro")?.let { logo ->
            logo.imageTintList = android.content.res.ColorStateList.valueOf(ThemeUi.color(context, "colorHeaderPrimary", Color.WHITE))
            add(logo, Place(0.2f, 0.7f, 0.6f, 0.15f))
        }
    }

    /**
     * The Shop's nameplate preview: five members (rows 28 px tall, 4 apart, the middle one 42 px and wearing the
     * nameplate), laid out 1.25 times the card's size and scaled down by 0.8, the list faded to 20% at its ends.
     */
    private fun nameplateList(url: String?) {
        val rows = floatArrayOf(28f, 28f, 42f, 28f, 28f)
        val bars = floatArrayOf(62f, 72f, 72f, 72f, 62f)
        val rowAlpha = floatArrayOf(0.7f, 0.85f, 1f, 0.85f, 0.7f)
        val box = WEB_SIDE * 1.25f
        var total = 0f
        for (h in rows) total += h
        total += 4f * (rows.size - 1)
        var top = (box - total) / 2f
        var i = 0
        while (i < rows.size) {
            val h = rows[i]
            val center = top + h / 2f
            val alpha = rowAlpha[i] * listFade((center) / box)
            if (i == 2) {
                // The nameplate is the whole row's background.
                val plate = picture(url, null)
                plate.background = GradientDrawable().apply { cornerRadius = ThemeUi.dp(context, 4).toFloat() }
                plate.clipToOutline = true
                plate.alpha = alpha
                add(plate, Place(inTile(0f), inTile(top), box * 0.8f / WEB_SIDE, h * 0.8f / WEB_SIDE))
            }
            shapes.add(Shape(RectF(8f, center - 12f, 32f, center + 12f).toTile(), true, alpha))
            shapes.add(Shape(RectF(44f, center - 5f, 44f + bars[i], center + 5f).toTile(), false, alpha))
            top += h + 4f
            i++
        }
    }

    /** The list's fade: 20% at its ends, whole from 30% to 70% of the way down. */
    private fun listFade(at: Float): Float = when {
        at < 0.3f -> 0.2f + 0.8f * Math.max(0f, at) / 0.3f
        at > 0.7f -> 0.2f + 0.8f * Math.max(0f, 1f - at) / 0.3f
        else -> 1f
    }

    /** From the nameplate list's px (1.25 times the card, centered) to the card's web px. */
    private fun inTile(listPx: Float): Float = (listPx * 0.8f) / WEB_SIDE

    private fun RectF.toTile(): RectF = RectF(left * 0.8f, top * 0.8f, right * 0.8f, bottom * 0.8f)

    /** Discord's default avatar, recolored like the Shop's placeholder: a light circle with a darker logo. */
    private fun placeholderAvatar(): ImageView? = discordImage("asset_default_avatar_80dp")?.apply {
        // The avatar's blurple goes light and its white logo dark (by brightness), see-through over the tile.
        val k = 1.13f
        val c = 1.29f * 255f
        colorFilter = ColorMatrixColorFilter(
            ColorMatrix(
                floatArrayOf(
                    -k * 0.299f, -k * 0.587f, -k * 0.114f, 0f, c,
                    -k * 0.299f, -k * 0.587f, -k * 0.114f, 0f, c,
                    -k * 0.299f, -k * 0.587f, -k * 0.114f, 0f, c,
                    0f, 0f, 0f, 0.3f, 0f,
                ),
            ),
        )
    }

    private fun centered(size: Float, centerY: Float) = Place((1f - size) / 2f, centerY - size / 2f, size, size)

    private fun add(view: View, place: Place) {
        places[view] = place
        addView(view)
    }

    private fun discordImage(name: String): ImageView? {
        val id = Utils.getResId(name, "drawable").takeIf { it != 0 } ?: return null
        return ImageView(context).apply {
            setImageResource(id)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
    }

    /** A Fresco picture with no placeholder, so what's under it shows while it loads; centerCrop unless [scale]. */
    private fun picture(url: String?, scale: com.facebook.drawee.drawable.`ScalingUtils$ScaleType`?) = SimpleDraweeView(context).apply {
        if (scale != null) (hierarchy as? GenericDraweeHierarchy)?.n(scale)
        setImageURI(url)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val side = MeasureSpec.getSize(widthMeasureSpec)
        var i = 0
        while (i < childCount) {
            val child = getChildAt(i++)
            val place = places[child] ?: continue
            child.measure(
                MeasureSpec.makeMeasureSpec((side * place.wide).toInt(), MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec((side * place.tall).toInt(), MeasureSpec.EXACTLY),
            )
        }
        setMeasuredDimension(side, side)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val side = r - l
        var i = 0
        while (i < childCount) {
            val child = getChildAt(i++)
            val place = places[child] ?: continue
            val left = (side * place.left).toInt()
            val top = (side * place.top).toInt()
            child.layout(left, top, left + child.measuredWidth, top + child.measuredHeight)
        }
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        val scale = width / WEB_SIDE
        for (shape in shapes) {
            val b = shape.bounds
            scratch.set(b.left * scale, b.top * scale, b.right * scale, b.bottom * scale)
            placeholder.alpha = (placeholderAlpha * shape.alpha * if (owned) OWNED_ALPHA else 1f).toInt()
            if (shape.round) {
                canvas.drawOval(scratch, placeholder)
            } else {
                val r = scratch.height() / 2f
                canvas.drawRoundRect(scratch, r, r, placeholder)
            }
        }
        if (check != null) {
            // 38 of the card's 133 px, white, in the middle.
            val half = (width * 19f / WEB_SIDE).toInt()
            val cx = width / 2
            val cy = height / 2
            check.setBounds(cx - half, cy - half, cx + half, cy + half)
            check.draw(canvas)
        }
    }

    private companion object {
        /** The web app's wish list card is 133 px square; its sizes are kept as parts of that. */
        const val WEB_SIDE = 133f
        const val OWNED_ALPHA = 0.5f

        /** Fresco's fit_center and fit_start (`ScalingUtils$ScaleType.e` and `.d`). */
        val FIT_CENTER: com.facebook.drawee.drawable.`ScalingUtils$ScaleType` = com.facebook.drawee.drawable.`ScalingUtils$ScaleType`.e
        val FIT_START: com.facebook.drawee.drawable.`ScalingUtils$ScaleType` = com.facebook.drawee.drawable.`ScalingUtils$ScaleType`.d
    }
}
