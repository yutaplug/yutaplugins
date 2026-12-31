package com.github.yutaplug.fixes.pictureupload

import android.app.Activity
import android.content.Context
import android.net.Uri
import android.os.Bundle
import com.aliucord.patcher.PreHook
import com.discord.media_picker.MediaPicker
import com.discord.utilities.images.MGImages
import com.discord.widgets.guilds.profile.WidgetChangeGuildIdentity
import com.discord.widgets.settings.profile.WidgetEditUserOrGuildMemberProfile
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixOption
import com.yalantis.ucrop.UCropActivity
import de.robv.android.xposed.XC_MethodHook

/**
 * The circle a profile picture gets, on the screen where it's cropped, and a way to crop it again ([CropAgain]), like
 * in newer Discord. The crop screen can already darken what's outside of a circle, but Discord never asks it to.
 */
internal class RoundCropFix :
    Fix(
        "RoundCrop",
        "Cropping profile pictures",
        "Shows the circle your profile picture will be in while you crop it, and lets you crop the same picture again.",
    ) {
    private val circle = FixOption(
        "roundCropCircle",
        "Show the circle",
        "Instead of a square with a grid.",
        true,
    )
    private val again = FixOption(
        "roundCropAgain",
        "Crop again",
        "After cropping a picture, tap your profile picture and then \"Crop Again\" to change how it's cropped. It's " +
            "there until you close the page or pick another picture.",
        true,
    )

    override val fixOptions get() = listOf(circle, again)

    /** The crop screen that opens next is for a profile picture, and gets the circle. */
    private var isAvatar = false

    override fun start(context: Context) {
        isAvatar = false
        val withCircle = isOptionOn(circle)
        val cropAgain = if (isOptionOn(again)) CropAgain(patcher, logger).also { it.start() } else null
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
                val page = call.args[1]
                // The same pages crop banners, which aren't square.
                val forAvatar = call.args[3] == call.args[4] &&
                    (page is WidgetEditUserOrGuildMemberProfile || page is WidgetChangeGuildIdentity)
                isAvatar = forAvatar && withCircle
                cropAgain?.onOpened(page, call.args[2] as Uri, forAvatar)
            },
        )
        patcher.patch(
            UCropActivity::class.java.getDeclaredMethod("onCreate", Bundle::class.java),
            object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (!isAvatar) return
                    isAvatar = false
                    // Kept in the intent, so it's still there when the phone is turned.
                    (param.thisObject as Activity).intent
                        .putExtra(CIRCLE, true)
                        .putExtra("com.yalantis.ucrop.ShowCropFrame", false)
                        .putExtra("com.yalantis.ucrop.ShowCropGrid", false)
                }

                override fun afterHookedMethod(param: MethodHookParam) {
                    val screen = param.thisObject as UCropActivity
                    if (!screen.intent.getBooleanExtra(CIRCLE, false)) return
                    // Its outline is as dark as what's around it, so it gets the frame's color and width.
                    val overlay = screen.x ?: return
                    overlay.x.color = overlay.z.color
                    overlay.x.strokeWidth = overlay.z.strokeWidth
                }
            },
        )
    }

    override fun stop(context: Context) {
        isAvatar = false
    }

    private companion object {
        const val CIRCLE = "com.yalantis.ucrop.CircleDimmedLayer"
    }
}
