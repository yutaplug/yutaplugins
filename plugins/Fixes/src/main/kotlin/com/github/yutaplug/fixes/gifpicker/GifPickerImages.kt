package com.github.yutaplug.fixes.gifpicker

import android.view.View
import android.widget.ImageView
import com.aliucord.Utils
import com.discord.utilities.images.MGImages
import com.facebook.drawee.controller.ControllerListener
import java.lang.reflect.Method

/** Where the GIF picker loads its GIFs: Discord's `MGImages.setImage` with a list of URLs, on `gif_item_image`. */
internal object GifPickerImages {
    val SET_IMAGE: Method = MGImages::class.java.getDeclaredMethod(
        "setImage",
        ImageView::class.java,
        List::class.java,
        Integer.TYPE,
        Integer.TYPE,
        java.lang.Boolean.TYPE,
        kotlin.jvm.functions.Function1::class.java,
        MGImages.ChangeDetector::class.java,
        ControllerListener::class.java,
    )

    /** The GIFs in its grids, and the previews of its categories (Trending GIFs, hello, lol, ...). */
    private val imageIds by lazy {
        intArrayOf(Utils.getResId("gif_item_image", "id"), Utils.getResId("gif_category_item_preview", "id"))
    }

    /** Whether [view] is a GIF in the GIF picker: in its grids (trending, categories, search) or a category preview. */
    fun isPickerGif(view: Any?): Boolean {
        if (view !is ImageView || view.id == View.NO_ID) return false
        for (id in imageIds) if (id != 0 && view.id == id) return true
        return false
    }

    /** Shows the GIF at [url] in [view] the way the picker does, through the hooks of both GIF picker fixes. */
    fun show(view: ImageView, url: String) {
        MGImages.setImage(view, listOf(url), 0, 0, false, null, MGImages.AlwaysUpdateChangeDetector.INSTANCE, null)
    }
}
