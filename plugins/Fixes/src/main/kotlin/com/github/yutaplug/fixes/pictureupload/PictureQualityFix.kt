package com.github.yutaplug.fixes.pictureupload

import android.content.Context
import android.net.Uri
import b.q.a.j.a
import com.aliucord.patcher.PreHook
import com.discord.media_picker.MediaPicker
import com.discord.utilities.images.MGImages
import com.github.yutaplug.fixes.Fix

/**
 * Pictures keep their quality when they're cropped. Discord's crop screen saves without compression, but it cuts the
 * picture out of the smaller copy it shows (a big photo has half its size there, or less), and makes it fit Discord's
 * size limit by skipping pixels, which leaves jagged edges. [SharpCrop] makes the picture from the file instead.
 *
 * Avatars keep their limit of 1024 pixels, which newer Discord has too. Banners get newer Discord's.
 */
internal class PictureQualityFix :
    Fix(
        "PictureQuality",
        "Profile picture quality",
        "Profile pictures, banners and server icons stay sharp when you crop them, instead of getting blurry or jagged. " +
            "Banners are also saved in newer Discord's larger size.",
    ) {
    override fun start(context: Context) {
        // Once for each cropped picture, on a background thread.
        patcher.patch(
            a::class.java.getDeclaredMethod("a"),
            PreHook { call ->
                try {
                    SharpCrop(call.thisObject as a, logger).save()
                    call.result = true
                } catch (e: Throwable) {
                    // Discord's own crop runs then.
                    logger.error("Couldn't crop the picture", e)
                }
            },
        )
        // Once each time the crop screen is opened.
        patcher.patch(
            MGImages::class.java.getDeclaredMethod(
                "requestImageCrop",
                Context::class.java,
                MediaPicker.Provider::class.java,
                Uri::class.java,
                Float::class.javaPrimitiveType,
                Float::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
            ),
            PreHook { call ->
                if (call.args[5] as Int == OLD_BANNER_SIZE && call.args[3] != call.args[4]) call.args[5] = BANNER_SIZE
            },
        )
    }

    override fun stop(context: Context) {}

    private companion object {
        /** `WidgetEditUserOrGuildMemberProfile.MAX_BANNER_IMAGE_SIZE`. */
        const val OLD_BANNER_SIZE = 1080

        /** The width of a banner in the web client. */
        const val BANNER_SIZE = 2400
    }
}
