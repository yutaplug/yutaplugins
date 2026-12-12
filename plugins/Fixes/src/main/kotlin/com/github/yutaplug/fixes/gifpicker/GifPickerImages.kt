package com.github.yutaplug.fixes.gifpicker

import android.widget.ImageView
import com.aliucord.Utils
import com.discord.utilities.images.MGImages

/**
 * The GIF picker's images: the GIFs in its grids (`gif_item_image`, loaded in `GifViewHolder.Gif.configure`) and its
 * category previews (`gif_category_item_preview`, in `GifCategoryViewHolder.configure`). The GIF picker fixes work
 * from those two methods, never from `MGImages.setImage`, which every image in the app goes through.
 */
internal object GifPickerImages {
    val gifImageId by lazy { Utils.getResId("gif_item_image", "id") }
    val previewImageId by lazy { Utils.getResId("gif_category_item_preview", "id") }

    /** Set by GIF picker animation while it runs: keeps a GIF this helper shows still when it should be. */
    @Volatile var stillGifs: ((ImageView) -> Unit)? = null

    /** Shows [url] (a web address, or a cached file's) in one of the picker's images, the way the picker loads it. */
    fun show(view: ImageView, url: String) {
        MGImages.setImage(view, listOf(url), 0, 0, false, null, MGImages.AlwaysUpdateChangeDetector.INSTANCE, null)
        stillGifs?.invoke(view)
    }
}
