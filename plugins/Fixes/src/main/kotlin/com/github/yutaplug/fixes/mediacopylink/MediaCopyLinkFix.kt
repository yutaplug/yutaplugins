package com.github.yutaplug.fixes.mediacopylink

import android.content.Context
import android.graphics.PorterDuff
import android.graphics.drawable.Drawable
import android.view.Menu
import android.view.MenuItem
import androidx.appcompat.widget.AppCompatImageButton
import androidx.core.content.ContextCompat
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.app.AppActivity
import com.discord.player.MediaSource
import com.discord.widgets.media.WidgetMedia
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixOption

/**
 * The media viewer's Share button only opens Android's share sheet. It becomes Copy: tapping it copies the link Share
 * would have shared (an upload's own cdn.discordapp.com link, not the media proxy's), holding it copies the picture or
 * video itself ([MediaFileCopy]). With [separateButtons], Share becomes Copy Link and a second Copy button copies the
 * file.
 */
internal class MediaCopyLinkFix :
    Fix(
        "MediaCopyLink",
        "Copy media",
        "Replaces Share in the top bar of the fullscreen image and video viewer with Copy: tap it to copy the media's " +
            "link, hold it to copy the picture or video itself, ready to paste in other apps.",
    ) {
    override val alsoReplaces: List<String> get() = listOf("CopyInsteadOfShareImages", "ImageToClipboard")

    private val separateButtons = FixOption(
        "mediaCopySeparate",
        "Separate buttons",
        "Two buttons instead of one: Copy Link copies the link, and Copy copies the picture or video itself.",
        false,
    )

    override val fixOptions get() = listOf(separateButtons)

    override fun start(context: Context) {
        val separate = isOptionOn(separateButtons)
        // Public, and sets up the viewer's menu again each time the screen is shown (after Discord's own items).
        patcher.patch(
            WidgetMedia::class.java.getDeclaredMethod("onViewBoundOrOnResume"),
            Hook { call ->
                try {
                    setUp(call.thisObject as WidgetMedia, separate)
                } catch (e: Throwable) {
                    // Discord's own Share button stays.
                    logger.error("Couldn't add Copy to the media viewer", e)
                }
            },
        )
    }

    override fun stop(context: Context) {}

    private fun setUp(screen: WidgetMedia, separate: Boolean) {
        val intent = screen.mostRecentIntent ?: return
        val toolbar = (screen.activity as? AppActivity)?.u ?: return
        val menu = toolbar.menu ?: return
        val ctx = toolbar.context
        val link = intent.getStringExtra("INTENT_MEDIA_URL")?.trim()?.takeIf { it.isNotEmpty() }?.let { ownLink(it) }
        // A video plays from its own file; anything else is the picture the viewer shows.
        val source = try {
            intent.getParcelableExtra<android.os.Parcelable>("INTENT_MEDIA_SOURCE") as? MediaSource
        } catch (_: Throwable) {
            null
        }
        val file = (source?.j?.toString() ?: intent.getStringExtra("INTENT_IMAGE_URL")?.trim())?.takeIf { it.isNotEmpty() }
        val share = menu.findItem(Utils.getResId("menu_media_share", "id"))

        if (separate) {
            if (share != null && link != null) {
                share.actionView = null
                val label = Utils.getResId("copy_link", "string")
                share.title = if (label != 0) ctx.getString(label) else "Copy Link"
                // A white link icon, like the share icon it replaces (the viewer's top bar is always dark).
                icon(ctx, "ic_link_white_24dp")?.let { share.icon = it }
                // The item's own listener runs before the toolbar's, which would share it.
                share.setOnMenuItemClickListener {
                    copyLink(ctx, link)
                    true
                }
            }
            if (file != null && menu.findItem(FILE_ITEM_ID) == null) {
                val item = menu.add(Menu.NONE, FILE_ITEM_ID, 1, "Copy")
                item.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
                icon(ctx, "ic_content_copy_white_a60_24dp")?.let { item.icon = it }
                item.setOnMenuItemClickListener {
                    MediaFileCopy.copy(ctx.applicationContext, file)
                    true
                }
            }
            return
        }

        if (share == null || (link == null && file == null)) return
        share.title = "Copy"
        // A menu item can't be held, so it shows a button of the bar's own style that can.
        val button = AppCompatImageButton(ctx, null, Utils.getResId("actionButtonStyle", "attr"))
        icon(ctx, "ic_content_copy_white_a60_24dp")?.let { button.setImageDrawable(it) }
        button.contentDescription = "Copy"
        button.setOnClickListener {
            if (link != null) copyLink(ctx, link) else MediaFileCopy.copy(ctx.applicationContext, file!!)
        }
        button.setOnLongClickListener {
            if (file != null) MediaFileCopy.copy(ctx.applicationContext, file) else copyLink(ctx, link!!)
            true
        }
        share.actionView = button
        share.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
    }

    /** Discord's own copy, with its "Copied to clipboard" toast. */
    private fun copyLink(ctx: Context, link: String) = b.a.d.m.c(ctx, link, 0, 4)

    /** One of Discord's icons in plain white, like the bar's others (the viewer's top bar is always dark). */
    private fun icon(ctx: Context, name: String): Drawable? {
        val id = Utils.getResId(name, "drawable")
        if (id == 0) return null
        return ContextCompat.getDrawable(ctx, id)?.mutate()?.apply { setColorFilter(0xffffffff.toInt(), PorterDuff.Mode.SRC_IN) }
    }

    /** An upload by its own address instead of the media proxy's, as newer Discord copies it. */
    private fun ownLink(link: String): String =
        if (link.startsWith(PROXY_ATTACHMENTS)) CDN_ATTACHMENTS + link.substring(PROXY_ATTACHMENTS.length) else link

    private companion object {
        const val PROXY_ATTACHMENTS = "https://media.discordapp.net/attachments/"
        const val CDN_ATTACHMENTS = "https://cdn.discordapp.com/attachments/"

        /** The separate Copy item's id; menus take any number, and this isn't one of Discord's. */
        const val FILE_ITEM_ID = 0x4f1c0e01
    }
}
