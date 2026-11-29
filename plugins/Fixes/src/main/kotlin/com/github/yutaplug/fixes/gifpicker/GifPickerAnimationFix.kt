package com.github.yutaplug.fixes.gifpicker

import android.content.Context
import android.graphics.drawable.Animatable
import android.os.Handler
import android.os.Looper
import com.aliucord.patcher.PreHook
import com.discord.stores.StoreStream
import com.facebook.drawee.controller.ControllerListener
import com.facebook.imagepipeline.image.ImageInfo
import com.github.yutaplug.fixes.Fix

/**
 * The GIF picker always played every GIF, ignoring Accessibility → "Automatically play GIFs", and dozens of GIFs
 * playing at once can make it lag. With that option off, each GIF stops on its first frame once it loads.
 */
internal class GifPickerAnimationFix :
    Fix(
        "GifPickerAnimation",
        "GIF picker animation",
        "Makes the GIF picker follow \"Automatically play GIFs\" in Accessibility: with it off, GIFs in the picker " +
            "stay still instead of all playing at once.",
    ) {
    private val main = Handler(Looper.getMainLooper())

    /** Stops a GIF as soon as it's shown (Fresco starts it when it's set to autoplay, as the picker does). */
    private val stopper = object : ControllerListener<ImageInfo> {
        override fun onFinalImageSet(id: String?, info: ImageInfo?, animatable: Animatable?) {
            if (animatable == null) return
            animatable.stop()
            // Fresco's own autoplay listener may run after this one.
            main.post { animatable.stop() }
        }

        override fun onSubmit(id: String?, callerContext: Any?) {}

        override fun onIntermediateImageSet(id: String?, info: ImageInfo?) {}

        override fun onIntermediateImageFailed(id: String?, throwable: Throwable?) {}

        override fun onFailure(id: String?, throwable: Throwable?) {}

        override fun onRelease(id: String?) {}
    }

    override fun start(context: Context) {
        patcher.patch(
            GifPickerImages.SET_IMAGE,
            PreHook { call ->
                if (!GifPickerImages.isPickerGif(call.args[0]) || call.args[7] != null || autoplay()) return@PreHook
                call.args[7] = stopper
            },
        )
    }

    override fun stop(context: Context) {}

    private fun autoplay(): Boolean =
        try {
            StoreStream.getUserSettings().isAutoPlayGifsEnabled
        } catch (_: Throwable) {
            true
        }
}
