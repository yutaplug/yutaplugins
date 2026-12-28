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

/** Display name styles and the order of badges come with Nitro, and not with its cheaper kinds (Basic and Classic). */
internal object StyleNitro {
    private const val OFFER = "Discord Nitro!"

    /** Read from the field: plugins that fake Nitro patch its getter, and Discord would refuse the style. */
    fun isThere(): Boolean {
        val me = StoreStream.getUsers().me ?: return false
        return MeUser::class.java.getDeclaredField("premiumTier").apply { isAccessible = true }.get(me) == PremiumTier.TIER_2
    }

    fun offer(manager: FragmentManager) =
        offer(manager, "Wanna style your display name?", "Make your name stand out with your own font, effect and colors, with ")

    /** Discord's own Nitro popup, the one for profile banners, about something else. [start] goes before Nitro's name. */
    fun offer(manager: FragmentManager, header: String, start: String) {
        val body = start + OFFER
        val dialog = NitroDialog()
        dialog.arguments = Bundle().apply {
            putInt("extra_image_drawable_res", Utils.getResId("img_profile_banner_value_prop", "drawable"))
            putString("extra_header_text", header)
            putString("extra_body_text", body)
        }
        dialog.show(manager, "FixesStyleNitro")
        // The popup only takes plain text, so the bold part is set once it's there.
        manager.executePendingTransactions()
        val bold = SpannableString(body)
        bold.setSpan(StyleSpan(Typeface.BOLD), start.length, body.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        dialog.view?.findViewById<TextView>(Utils.getResId("upsell_body_text", "id"))?.text = bold
    }
}
