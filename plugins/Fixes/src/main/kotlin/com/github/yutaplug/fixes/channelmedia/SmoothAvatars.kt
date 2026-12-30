package com.github.yutaplug.fixes.channelmedia

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import java.io.ByteArrayOutputStream

/**
 * Discord's own avatars, for people without one, made smaller smoothly. They're 256 pixels in the app, and Discord makes
 * them fit a small view by only keeping every 8th pixel, which leaves the logo in them with jagged edges.
 */
internal object SmoothAvatars {
    private const val ASSET = "asset://asset/"

    /** By link and size: six pictures in the few sizes the page has. */
    private val made = HashMap<String, String>()

    /** A link to [link]'s picture in exactly [size] pixels, or [link] itself when it isn't one of the app's. */
    fun fit(context: Context, link: String, size: Int): String {
        if (!link.startsWith(ASSET) || size <= 0) return link
        return made.getOrPut("$size $link") {
            try {
                val picture = context.assets.open(link.substring(ASSET.length)).use { BitmapFactory.decodeStream(it) }
                if (picture == null) link else dataOf(shrink(picture, size))
            } catch (_: Exception) {
                link
            }
        }
    }

    fun clear() = made.clear()

    /** Halves it as long as it can: each step then counts every pixel. */
    private fun shrink(picture: Bitmap, size: Int): Bitmap {
        var now = picture
        while (now.width >= size * 2) now = Bitmap.createScaledBitmap(now, now.width / 2, now.height / 2, true)
        return Bitmap.createScaledBitmap(now, size, size, true)
    }

    private fun dataOf(picture: Bitmap): String {
        val png = ByteArrayOutputStream()
        picture.compress(Bitmap.CompressFormat.PNG, 100, png)
        return "data:image/png;base64," + Base64.encodeToString(png.toByteArray(), Base64.NO_WRAP)
    }
}
