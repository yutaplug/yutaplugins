package com.github.yutaplug.fixes.gifpicker

import android.content.Context
import com.aliucord.Utils
import com.aliucord.patcher.PreHook
import com.discord.api.sticker.BaseSticker
import com.discord.views.sticker.StickerView
import com.github.yutaplug.fixes.Fix

/**
 * The sticker picker draws every sticker with an "always animate" override (`StickerView.d(sticker, 0)`), so they
 * all played whatever Text & Images → "Sticker animation" was set to. Without the override, StickerView uses that
 * setting, like stickers in chat. GIF stickers follow it too through the GIF sticker animation fix.
 */
internal class StickerPickerAnimationFix :
    Fix(
        "StickerPickerAnimation",
        "Sticker picker animation",
        "Makes the sticker picker follow \"Sticker animation\" in Text & Images: set it to animate on interaction " +
            "or never, and stickers in the picker stay still instead of all playing at once.",
    ) {
    private val pickerStickerId by lazy { Utils.getResId("sticker_picker_sticker", "id") }

    override fun start(context: Context) {
        patcher.patch(
            StickerView::class.java.getDeclaredMethod("d", BaseSticker::class.java, Integer::class.java),
            PreHook { call ->
                val view = call.thisObject as StickerView
                if (pickerStickerId == 0 || view.id != pickerStickerId) return@PreHook
                // null: the user's sticker animation setting, as in chat.
                if (call.args[1] == ALWAYS_ANIMATE) call.args[1] = null
            },
        )
    }

    override fun stop(context: Context) {}

    private companion object {
        /** ModelUserSettings.STICKER_ANIMATION_ALWAYS_ANIMATE */
        const val ALWAYS_ANIMATE = 0
    }
}
