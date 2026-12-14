package com.github.yutaplug.fixes.newthemes

import android.content.Context
import android.graphics.Color
import android.util.AttributeSet
import com.aliucord.Logger
import com.aliucord.patcher.Hook
import com.discord.widgets.servers.member_verification.MemberVerificationView
import com.github.yutaplug.fixes.FixPatcher
import com.aliucord.Utils
import com.discord.utilities.color.ColorCompat
import com.google.android.material.textfield.TextInputLayout

/**
 * Fills 126.21 gives a fixed or hidden color that a Nitro theme left showing:
 * - Search boxes (the `UiKit_TextInputLayout_Search` style: chat search, member lists, invite share and others) are
 *   filled with `colorInteractiveMuted`, a plain grey the theme doesn't change, since icons use it too. They get the
 *   chat box's tint instead, like the other text fields. Recognized by that fill once made, when it's set from the
 *   style; one hook per text field made, which is per screen, not per frame.
 * - The rules screen's email and phone banner (`MemberVerificationView`) is a card whose row is filled with the
 *   panel color. That used to hide the card's own color, but a see-through panel showed the card's default light
 *   grey under it. The card is left empty, so the banner is tinted like the rules under it.
 */
internal object SurfaceFills {
    private val mutedAttr by lazy { Utils.getResId("colorInteractiveMuted", "attr") }

    fun patch(patcher: FixPatcher, logger: Logger, fieldColor: () -> Int?) {
        try {
            patcher.patch(
                TextInputLayout::class.java.getDeclaredConstructor(
                    Context::class.java,
                    AttributeSet::class.java,
                    Int::class.javaPrimitiveType,
                ),
                Hook {
                    val color = fieldColor() ?: return@Hook
                    val box = it.thisObject as TextInputLayout
                    if (mutedAttr == 0) return@Hook
                    val muted = ColorCompat.getThemedColor(box.context, mutedAttr)
                    if (box.boxBackgroundColor != muted) return@Hook
                    box.setBoxBackgroundColor(color)
                },
            )
        } catch (e: Throwable) {
            logger.error("Couldn't patch search boxes", e)
        }
        try {
            patcher.patch(
                MemberVerificationView::class.java.getDeclaredConstructor(
                    Context::class.java,
                    AttributeSet::class.java,
                    Int::class.javaPrimitiveType,
                ),
                Hook {
                    if (fieldColor() == null) return@Hook
                    (it.thisObject as MemberVerificationView).setCardBackgroundColor(Color.TRANSPARENT)
                },
            )
        } catch (e: Throwable) {
            logger.error("Couldn't patch the rules screen's banner", e)
        }
    }
}
