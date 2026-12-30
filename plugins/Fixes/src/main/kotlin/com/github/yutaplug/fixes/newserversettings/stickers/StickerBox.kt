package com.github.yutaplug.fixes.newserversettings.stickers

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import com.aliucord.utils.GsonUtils
import com.aliucord.utils.GsonUtils.fromJson
import com.discord.api.sticker.Sticker
import com.discord.utilities.images.MGImages
import com.discord.views.sticker.StickerView
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.fakenitro.MediaLinks
import org.json.JSONObject
import b.f.g.e.v as FitCenter

/** A sticker's picture in a rounded box. */
internal class StickerBox(context: Context) : FrameLayout(context) {
    init {
        val space = ThemeUi.dp(context, 4)
        setPadding(space, space, space, space)
        background = GradientDrawable().apply {
            cornerRadius = ThemeUi.dp(context, 8).toFloat()
            setColor(ThemeUi.color(context, "colorBackgroundTertiary", Color.BLACK))
        }
        clipToOutline = true
    }

    /** Not moving, as a page can have 60 of them. */
    fun show(sticker: ServerSticker) {
        if (sticker.format == ServerSticker.LOTTIE) {
            // Discord has no pictures of these, only the drawing itself.
            val json = JSONObject().put("id", sticker.id.toString()).put("type", SERVERS_OWN).put("format_type", sticker.format)
                .put("name", sticker.name).put("description", sticker.description).put("tags", sticker.tags)
            val view = StickerView(context, null)
            put(view)
            view.d(GsonUtils.gsonRestApi.fromJson(json.toString(), Sticker::class.java), NEVER_MOVES)
            return
        }
        val image = SimpleDraweeView(context)
        put(image)
        val kind = if (sticker.format == ServerSticker.GIF) MediaLinks.Kind.GIF else MediaLinks.Kind.STILL
        MGImages.setImage(image, MediaLinks.stickerLink(sticker.id, kind, sticker.name))
        MGImages.setScaleType(image, FitCenter.l)
    }

    fun show(picture: Bitmap) {
        val image = ImageView(context)
        image.scaleType = ImageView.ScaleType.FIT_CENTER
        image.setImageBitmap(picture)
        put(image)
    }

    private fun put(view: View) {
        removeAllViews()
        addView(view, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private companion object {
        /** A server's sticker, not one of Discord's. */
        const val SERVERS_OWN = 2

        /** Discord's own value for stickers that never animate. */
        const val NEVER_MOVES = 2
    }
}
