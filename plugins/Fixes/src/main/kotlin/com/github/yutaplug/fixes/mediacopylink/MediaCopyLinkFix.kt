package com.github.yutaplug.fixes.mediacopylink

import android.content.Context
import androidx.core.content.ContextCompat
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.app.AppActivity
import com.discord.widgets.media.WidgetMedia
import com.github.yutaplug.fixes.Fix

/**
 * The media viewer's Share button only opens Android's share sheet. It becomes Copy Link: same place, a copy icon, and
 * tapping it copies the link Share would have shared (an upload's own cdn.discordapp.com link, not the media proxy's).
 */
internal class MediaCopyLinkFix :
    Fix(
        "MediaCopyLink",
        "Copy link in the media viewer",
        "Replaces Share in the top bar of the fullscreen image and video viewer with Copy Link, which copies the " +
            "media's link.",
    ) {
    override val alsoReplaces: List<String> get() = listOf("CopyInsteadOfShareImages")

    override fun start(context: Context) {
        // Public, and sets up the viewer's menu again each time the screen is shown.
        patcher.patch(
            WidgetMedia::class.java.getDeclaredMethod("onViewBoundOrOnResume"),
            Hook { call ->
                try {
                    turnIntoCopyLink(call.thisObject as WidgetMedia)
                } catch (e: Throwable) {
                    // Discord's own Share button stays.
                    logger.error("Couldn't add Copy Link to the media viewer", e)
                }
            },
        )
    }

    override fun stop(context: Context) {}

    private fun turnIntoCopyLink(screen: WidgetMedia) {
        val link = screen.mostRecentIntent?.getStringExtra("INTENT_MEDIA_URL")?.trim() ?: return
        if (link.isEmpty()) return
        val toolbar = (screen.activity as? AppActivity)?.u ?: return
        val item = toolbar.menu?.findItem(Utils.getResId("menu_media_share", "id")) ?: return
        val ctx = toolbar.context
        val label = Utils.getResId("copy_link", "string")
        item.title = if (label != 0) ctx.getString(label) else "Copy Link"
        // A white link icon, like the share icon it replaces (the viewer's top bar is always dark).
        val icon = Utils.getResId("ic_link_white_24dp", "drawable")
        if (icon != 0) ContextCompat.getDrawable(ctx, icon)?.let { item.icon = it }
        val copied = ownLink(link)
        // The item's own listener runs before the toolbar's, which would share it.
        item.setOnMenuItemClickListener {
            // Discord's own copy, with its "Copied to clipboard" toast.
            b.a.d.m.c(ctx, copied, 0, 4)
            true
        }
    }

    /** An upload by its own address instead of the media proxy's, as newer Discord copies it. */
    private fun ownLink(link: String): String =
        if (link.startsWith(PROXY_ATTACHMENTS)) CDN_ATTACHMENTS + link.substring(PROXY_ATTACHMENTS.length) else link

    private companion object {
        const val PROXY_ATTACHMENTS = "https://media.discordapp.net/attachments/"
        const val CDN_ATTACHMENTS = "https://cdn.discordapp.com/attachments/"
    }
}
