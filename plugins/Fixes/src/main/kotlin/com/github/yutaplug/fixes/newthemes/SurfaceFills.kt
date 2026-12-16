package com.github.yutaplug.fixes.newthemes

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup
import androidx.cardview.widget.CardView
import androidx.core.content.ContextCompat
import com.aliucord.Logger
import com.aliucord.patcher.Hook
import com.discord.widgets.servers.guildboost.GuildBoostPerkView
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
 * - The perks of each boost level, and the cards in the boost and sticker pop-ups, are such cards too ([clearCards]).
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
        try {
            // Once per card when the boost page fills them.
            patcher.patch(
                GuildBoostPerkView::class.java.getDeclaredMethod(
                    "configure",
                    Int::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType,
                    Long::class.javaPrimitiveType,
                ),
                Hook { if (fieldColor() != null) clearCards(it.thisObject as View) },
            )
        } catch (e: Throwable) {
            logger.error("Couldn't patch the boost perks", e)
        }
    }

    /**
     * Empties the cards in [view] that show their default color (Android's light or dark grey, as Discord never gave
     * them one) through a see-through panel filling them. Their shadow goes too: it would show through as well.
     */
    fun clearCards(view: View) {
        val group = view as? ViewGroup ?: return
        if (group is CardView) {
            val panel = group.getChildAt(0)?.background as? ColorDrawable
            if (panel != null && (panel.color ushr 24) != 0xff && hasDefaultColor(group)) {
                group.setCardBackgroundColor(Color.TRANSPARENT)
                group.cardElevation = 0f
            }
        }
        var i = 0
        while (i < group.childCount) clearCards(group.getChildAt(i++))
    }

    private fun hasDefaultColor(card: CardView): Boolean {
        val color = card.cardBackgroundColor.defaultColor
        return color == cardColor(card, "cardview_light_background") || color == cardColor(card, "cardview_dark_background")
    }

    private fun cardColor(card: CardView, name: String): Int? {
        val id = Utils.getResId(name, "color")
        return if (id == 0) null else ContextCompat.getColor(card.context, id)
    }
}
