package com.github.yutaplug.fixes.layout

import android.content.Context
import com.aliucord.patcher.PreHook
import com.discord.stores.StoreMaskedLinks
import com.github.yutaplug.fixes.Fix

/**
 * Opens links without Discord's "Hold Up" prompt. Tapped links go through `UriHandler.handleOrUntrusted`, which opens
 * them right away when `StoreMaskedLinks.isTrustedDomain(url, mask)` says so and shows the prompt otherwise; that check
 * (only used there) answers yes for every link.
 */
internal class SkipLinkWarningFix :
    Fix(
        "SkipLinkWarning",
        "Skip Hold Up for links",
        "Opens links straight in your browser, without Discord's Hold Up prompt asking if you're sure.",
    ) {
    override val alsoReplaces get() = listOf("LayoutController", "AlwaysTrust")

    override fun start(context: Context) {
        patcher.patch(
            StoreMaskedLinks::class.java.getDeclaredMethod("isTrustedDomain", String::class.java, String::class.java),
            PreHook { call -> call.result = true },
        )
    }

    override fun stop(context: Context) {}
}
