package com.github.yutaplug.fixes.profilepickers

import android.graphics.Typeface
import android.os.Bundle
import android.text.SpannableString
import android.text.Spanned
import android.text.style.StyleSpan
import android.widget.TextView
import androidx.fragment.app.FragmentManager
import com.aliucord.Utils
import com.discord.api.premium.PremiumTier
import com.discord.models.user.MeUser
import com.discord.stores.StoreStream
import b.a.a.b.d as NitroDialog

/** Display name styles come with Nitro, and not with its cheaper kinds (Basic and Classic). */
internal object StyleNitro {
    private const val OFFER = "Discord Nitro!"
    private const val BODY = "Make your name stand out with your own font, effect and colors, with $OFFER"

    /** Read from the field: plugins that fake Nitro patch its getter, and Discord would refuse the style. */
    fun isThere(): Boolean {
        val me = StoreStream.getUsers().me ?: return false
        return MeUser::class.java.getDeclaredField("premiumTier").apply { isAccessible = true }.get(me) == PremiumTier.TIER_2
    }

    /** Discord's own Nitro popup, the one for profile banners, about name styles. */
    fun offer(manager: FragmentManager) {
        val dialog = NitroDialog()
        dialog.arguments = Bundle().apply {
            putInt("extra_image_drawable_res", Utils.getResId("img_profile_banner_value_prop", "drawable"))
            putString("extra_header_text", "Wanna style your display name?")
            putString("extra_body_text", BODY)
        }
        dialog.show(manager, "FixesStyleNitro")
        // The popup only takes plain text, so the bold part is set once it's there.
        manager.executePendingTransactions()
        val bold = SpannableString(BODY)
        bold.setSpan(StyleSpan(Typeface.BOLD), BODY.length - OFFER.length, BODY.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        dialog.view?.findViewById<TextView>(Utils.getResId("upsell_body_text", "id"))?.text = bold
    }
}
