package com.github.yutaplug.fixes.profileboard

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Resources
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.core.content.res.ResourcesCompat
import com.aliucord.Utils
import com.discord.stores.StoreStream
import com.facebook.drawee.generic.GenericDraweeHierarchy
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.modernlayout.BarLooks
import com.github.yutaplug.fixes.modernlayout.ModernColors

/**
 * One wish list item, drawn like newer Discord's card for it: a rounded square with only the item's picture (its name
 * is the tile's description, and a tap shows it). Sizes and colors were measured from the mobile app's cards:
 * - a decoration goes around a placeholder avatar,
 * - a profile effect's thumbnail (which has a faint profile drawn in) fills the tile's width from its top,
 * - a nameplate is the middle row of five placeholder members,
 * - a profile frame goes around a placeholder profile ([WishFrame]),
 * - a bundle's front picture fills the tile,
 * - Nitro is the Shop's Nitro Wumpus over the NITRO logo (stills of its animation, shipped with Fixes).
 * Items the person already owns are drawn at half opacity with a check over them.
 */
@SuppressLint("ViewConstructor")
internal class WishTile(context: Context, item: WishItem, own: Resources?) : ViewGroup(context) {
    /** Where a layer goes, as parts of the tile's side. */
    private class Place(val left: Float, val top: Float, val wide: Float, val tall: Float)

    private val places = HashMap<View, Place>()

    /** Placeholder shapes, round at their ends, as parts of the tile's side, and their opacity. Over the pictures. */
    private class Shape(val bounds: RectF, val alpha: Int)

    private val shapes = ArrayList<Shape>()

    /** The logo on the avatar of who wears the nameplate, empty until it's placed for the tile's size. */
    private var wearerLogo: Path? = null
    private val placeholder = Paint(Paint.ANTI_ALIAS_FLAG)

    /** The theme's text color, which every faint part is made of. */
    private val strong = ModernColors.strong(context) and 0xFFFFFF
    private val isLight = Color.green(strong) < 128
    private val check: Drawable?
    private val owned = item.owned
    private val scratch = RectF()

    init {
        contentDescription = item.name
        background = GradientDrawable().apply {
            cornerRadius = ThemeUi.dp(context, 16).toFloat()
            // A little lighter (or darker, in the light theme) than the profile under it.
            setColor(strong or (0x14 shl 24))
        }
        clipToOutline = true
        setWillNotDraw(false)
        placeholder.color = strong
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
                // Decorations are 1.2 times as big as the avatar.
                placeholderAvatar()
                add(picture(item.image, FIT_CENTER), centered(AVATAR * 1.2f))
            }
            // As wide as the tile and from its top (object-fit: cover, top); taller than the tile so a tall
            // thumbnail isn't shrunk to fit, the rest cut off at the tile's edge.
            WishItem.LOOK_EFFECT -> add(picture(item.image, FIT_START), Place(0f, 0f, 1f, 3f))
            WishItem.LOOK_NAMEPLATE -> nameplateList(item)
            WishItem.LOOK_FRAME -> add(WishFrame(context, item.sku, item.details), Place(0f, 0f, 1f, 1f))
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

    /** Five members in a list as wide as the tile, the middle one wearing the nameplate on its palette's color. */
    private fun nameplateList(item: WishItem) {
        val plate = FrameLayout(context)
        val color = BarLooks.colorOf(item.details?.optString("palette"), isLight) and 0xFFFFFF
        val hasColor = BarLooks.colorOf(item.details?.optString("palette"), isLight) != 0
        plate.background = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            if (hasColor) intArrayOf(color or (0x88 shl 24), color or (0xAA shl 24)) else intArrayOf(0, 0),
        ).apply { cornerRadius = ThemeUi.dp(context, 7).toFloat() }
        plate.clipToOutline = true
        plate.addView(PlateEnd(picture(item.image, null)), FrameLayout.LayoutParams(MATCH, MATCH))
        add(plate, Place(0.045f, 0.397f, 0.91f, PLATE_TALL))
        var i = 0
        while (i < NAME_WIDTHS.size) {
            val center = 0.505f + (i - 2) * 0.213f
            val isWearer = i == 2
            shapes.add(Shape(RectF(0.082f, center - 0.07f, 0.222f, center + 0.07f), if (isWearer) 0x18 else 0x1F))
            val name = RectF(0.258f, center - 0.024f, 0.258f + NAME_WIDTHS[i], center + 0.024f)
            shapes.add(Shape(name, if (isWearer) 0x3C else 0x1F))
            i++
        }
        wearerLogo = Path()
    }

    /** A nameplate's picture, as high as its row, at the row's end: it's 16:3, longer than the row. */
    @SuppressLint("ViewConstructor")
    private class PlateEnd(picture: View) : ViewGroup(picture.context) {
        init {
            addView(picture)
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val tall = MeasureSpec.getSize(heightMeasureSpec)
            getChildAt(0).measure(
                MeasureSpec.makeMeasureSpec(tall * 16 / 3, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(tall, MeasureSpec.EXACTLY),
            )
            setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), tall)
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            val picture = getChildAt(0)
            picture.layout(r - l - picture.measuredWidth, 0, r - l, b - t)
        }
    }

    /** A gray circle with Discord's logo on it. */
    private fun placeholderAvatar() {
        val gray = if (isLight) 0xCCE3E5E8.toInt() else 0xCC323235.toInt()
        val avatar = View(context)
        avatar.background = ClydeShape.Avatar(gray, strong or (0x29 shl 24), 0.6f)
        add(avatar, centered(AVATAR))
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        // Placed again at the next draw.
        wearerLogo?.reset()
    }

    private fun centered(size: Float) = Place((1f - size) / 2f, (1f - size) / 2f, size, size)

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
        for (shape in shapes) {
            val b = shape.bounds
            scratch.set(b.left * width, b.top * width, b.right * width, b.bottom * width)
            placeholder.alpha = (shape.alpha * if (owned) OWNED_ALPHA else 1f).toInt()
            val r = scratch.height() / 2f
            canvas.drawRoundRect(scratch, r, r, placeholder)
        }
        wearerLogo?.let { logo ->
            // In the middle of its avatar, which is the third row's.
            if (logo.isEmpty) ClydeShape.place(logo, 0.152f * width, 0.505f * width, 0.086f * width)
            placeholder.alpha = (0x18 * if (owned) OWNED_ALPHA else 1f).toInt()
            canvas.drawPath(logo, placeholder)
        }
        if (check != null) {
            // 38 of the web app's card's 133 px, white, in the middle.
            val half = (width * 19f / 133f).toInt()
            val cx = width / 2
            val cy = height / 2
            check.setBounds(cx - half, cy - half, cx + half, cy + half)
            check.draw(canvas)
        }
    }

    private companion object {
        const val OWNED_ALPHA = 0.5f
        const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT

        /** The placeholder avatar and the nameplate's row, as parts of the tile's side. */
        const val AVATAR = 0.49f
        const val PLATE_TALL = 0.213f

        /** How long the members' names are, from the top. */
        val NAME_WIDTHS = floatArrayOf(0.199f, 0.26f, 0.318f, 0.26f, 0.199f)

        /** Fresco's fit_center and fit_start (`ScalingUtils$ScaleType.e` and `.d`). */
        val FIT_CENTER: com.facebook.drawee.drawable.`ScalingUtils$ScaleType` = com.facebook.drawee.drawable.`ScalingUtils$ScaleType`.e
        val FIT_START: com.facebook.drawee.drawable.`ScalingUtils$ScaleType` = com.facebook.drawee.drawable.`ScalingUtils$ScaleType`.d
    }
}
