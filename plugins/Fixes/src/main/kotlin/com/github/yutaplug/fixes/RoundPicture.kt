package com.github.yutaplug.fixes

import android.os.Build
import android.widget.ImageView
import b.f.g.f.c
import com.facebook.drawee.generic.GenericDraweeHierarchy
import com.facebook.drawee.view.DraweeView

/**
 * Makes still pictures round, on any background. Discord's own MGImages.setRoundingParams can't: its circle paints over
 * the corners in a color it has to be given, and leaves the picture square without one.
 */
internal object RoundPicture {
    /** [view] is one of Fresco's, as all of Discord's pictures are. Fresco cuts the corners off, as in its avatars. */
    fun apply(view: ImageView) {
        val hierarchy = (view as? DraweeView<*>)?.hierarchy as? GenericDraweeHierarchy ?: return
        val rounding = c()
        rounding.b = true
        // What Discord sets on Android 9.
        rounding.h = Build.VERSION.SDK_INT == Build.VERSION_CODES.P
        hierarchy.s(rounding)
    }
}
