package com.github.yutaplug.fixes.spoilercorners

import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import com.discord.utilities.images.MGImages
import com.facebook.drawee.view.SimpleDraweeView
import com.facebook.imagepipeline.request.ImageRequestBuilder
import b.f.g.e.s as CenterCrop

/**
 * The blurred picture under a hidden spoiler's label, like desktop: a copy of the image about [WIDTH] pixels wide
 * from Discord's media proxy (a few kilobytes), blurred by [SpoilerBlur] and stretched over the cover. It's the
 * cover's first child, so the label stays on top, and it's kept with the row view, which Discord reuses.
 */
internal object SpoilerPreview {
    const val WIDTH = 48

    private val blur = SpoilerBlur()

    /** Shows [proxyUrl]'s blurred copy on [cover], or hides it when [proxyUrl] is null. */
    fun show(cover: ViewGroup, proxyUrl: String?, width: Int?, height: Int?, corner: Float) {
        val existing = cover.getChildAt(0) as? SimpleDraweeView
        val view = existing?.takeIf { (it.tag as? String)?.startsWith(TAG_PREFIX) == true }
        if (proxyUrl == null || cover.visibility != View.VISIBLE) {
            view?.visibility = View.GONE
            return
        }
        val drawee = view ?: SimpleDraweeView(cover.context).also {
            it.tag = TAG_PREFIX
            MGImages.setRoundingParams(it, corner, false, null, null, null)
            // Cropped, never stretched, where a cover isn't the image's shape (an embed's covers the whole embed).
            MGImages.setScaleType(it, CenterCrop.l)
            cover.addView(it, 0, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        drawee.visibility = View.VISIBLE
        val url = smallUrl(proxyUrl, width, height)
        val key = TAG_PREFIX + url
        if (drawee.tag == key) return
        drawee.tag = key
        MGImages.setImage(drawee, url, 0, 0, false) { builder: ImageRequestBuilder ->
            builder.l = blur
        }
    }

    /** Hides the blurred copy, for when the option is turned off. */
    fun hide(cover: ViewGroup?) {
        val view = cover?.getChildAt(0) as? SimpleDraweeView ?: return
        if ((view.tag as? String)?.startsWith(TAG_PREFIX) == true) view.visibility = View.GONE
    }

    /** The proxy's own resizing: `width` and `height` in its query, keeping the image's shape. */
    private fun smallUrl(proxyUrl: String, width: Int?, height: Int?): String {
        val w = WIDTH
        val h = if (width != null && height != null && width > 0 && height > 0) Math.max(1, w * height / width) else w
        val separator = if (proxyUrl.indexOf('?') >= 0) "&" else "?"
        // A video's proxy link gives its first frame as a picture with format=jpeg.
        val video = isVideo(proxyUrl)
        return proxyUrl + separator + "width=$w&height=$h" + if (video) "&format=jpeg" else ""
    }

    private fun isVideo(url: String): Boolean {
        val path = url.substringBefore('?').toLowerCase(java.util.Locale.ROOT)
        return path.endsWith(".mp4") || path.endsWith(".webm") || path.endsWith(".mov") || path.endsWith(".m4v")
    }

    private const val TAG_PREFIX = "FixesSpoilerBlur:"
}
