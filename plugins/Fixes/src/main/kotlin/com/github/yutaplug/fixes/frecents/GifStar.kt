package com.github.yutaplug.fixes.frecents

import android.content.Intent
import android.content.res.Resources
import android.graphics.drawable.Drawable
import android.view.Menu
import android.view.MenuItem
import androidx.core.content.res.ResourcesCompat
import com.aliucord.Utils
import com.discord.app.AppActivity
import com.discord.player.MediaSource
import com.discord.player.MediaType
import com.discord.widgets.media.WidgetMedia
import java.util.Locale
import java.util.regex.Pattern

/** What a GIF in Discord's fullscreen viewer is, and how a favorite GIF is previewed in the picker. */
internal object GifMedia {
    /**
     * The GIF the viewer shows, or null when it isn't one. Tenor and other GIF embeds play as video (their key is the
     * embed's link, which is what the picker sends, as newer Discord saves them); GIF files and links are images.
     */
    fun fromViewer(intent: Intent): FavoriteGif? {
        val url = intent.getStringExtra("INTENT_MEDIA_URL")?.trim().orEmpty()
        val image = intent.getStringExtra("INTENT_IMAGE_URL")?.trim().orEmpty()
        val width = intent.getIntExtra("INTENT_MEDIA_WIDTH", 0)
        val height = intent.getIntExtra("INTENT_MEDIA_HEIGHT", 0)
        val source = try {
            intent.getParcelableExtra<android.os.Parcelable>("INTENT_MEDIA_SOURCE") as? MediaSource
        } catch (_: Throwable) {
            null
        }
        val video = source?.j?.toString()
        if (video != null && (source.l == MediaType.GIFV || isGifSite(url))) {
            return FavoriteGif(if (url.isNotEmpty()) url else video, video, true, width, height, 0)
        }
        val file = when {
            isGifFile(url) -> url
            isGifFile(image) -> image
            else -> return null
        }
        return FavoriteGif(canonical(if (url.isNotEmpty()) url else file), canonical(file), false, width, height, 0)
    }

    /** An animated picture Fresco can draw for [gif]: its own file, or a GIF version of a Tenor or Giphy video. */
    fun previewOf(gif: FavoriteGif): String {
        if (!gif.video) return gif.src
        val tenor = TENOR_VIDEO.matcher(gif.src)
        if (tenor.find()) return gif.src.substring(0, tenor.start()) + tenor.group(1) + TENOR_TINY_GIF + tenor.group(2) + ".gif"
        val giphy = GIPHY_VIDEO.matcher(gif.src)
        if (giphy.find()) return gif.src.substring(0, giphy.start()) + giphy.group(1) + "200w.gif"
        return if (isGifFile(gif.url)) gif.url else gif.src
    }

    private fun isGifFile(url: String): Boolean {
        var end = url.length
        val query = url.indexOf('?')
        if (query >= 0) end = query
        val fragment = url.indexOf('#')
        if (fragment >= 0 && fragment < end) end = fragment
        return url.substring(0, end).lowercase(Locale.ROOT).endsWith(".gif")
    }

    private fun isGifSite(url: String): Boolean {
        val lower = url.lowercase(Locale.ROOT)
        return lower.contains("://tenor.com/") || lower.contains("://giphy.com/") || lower.contains("://www.giphy.com/")
    }

    /** Uploaded files by their own address, not the media proxy's, as Discord's clients save them. */
    private fun canonical(url: String): String =
        if (url.startsWith(PROXY_ATTACHMENTS)) CDN_ATTACHMENTS + url.substring(PROXY_ATTACHMENTS.length) else url

    /** A Tenor video: the media id ends in five characters naming the format (AAAPo for mp4). */
    private val TENOR_VIDEO = Pattern.compile("((?:media\\d*|c)\\.tenor\\.com/[A-Za-z0-9_-]+)[A-Za-z0-9_-]{5}(/[^/?#]+?)\\.mp4")
    private const val TENOR_TINY_GIF = "AAAAM"
    private val GIPHY_VIDEO = Pattern.compile("(giphy\\.com/media/(?:v1\\.[^/]+/)?[A-Za-z0-9]+/)[^/?#]+\\.mp4")
    private const val PROXY_ATTACHMENTS = "https://media.discordapp.net/attachments/"
    private const val CDN_ATTACHMENTS = "https://cdn.discordapp.com/attachments/"
}

/** The star in the media viewer's top bar for a GIF: favorites or unfavorites it. */
internal object GifStar {
    fun add(screen: WidgetMedia, resources: Resources?) {
        val intent = screen.mostRecentIntent ?: return
        val gif = GifMedia.fromViewer(intent) ?: return
        // Discord inflated the viewer's menu again just before, so the star is added each time.
        val toolbar = (screen.activity as? AppActivity)?.u ?: return
        val menu = toolbar.menu ?: return
        val item = menu.findItem(ITEM_ID) ?: menu.add(Menu.NONE, ITEM_ID, Menu.NONE, "Favorite").apply {
            setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
        }
        show(item, resources, FrecencyStore.isFavoriteGif(gif.url))
        // The item's own listener runs before the toolbar's, which only knows Discord's items.
        item.setOnMenuItemClickListener {
            val favorite = !FrecencyStore.isFavoriteGif(gif.url)
            FrecencyStore.setFavoriteGif(gif, favorite)
            show(item, resources, favorite)
            Utils.showToast(if (favorite) "Added to favorite GIFs" else "Removed from favorite GIFs")
            true
        }
    }

    /** A filled yellow star when it's a favorite (newer Discord's color), an outlined white one when not. */
    private fun show(item: MenuItem, resources: Resources?, favorite: Boolean) {
        item.title = if (favorite) "Remove from favorites" else "Add to favorites"
        val name = if (favorite) "ic_star_filled_24dp" else "ic_star_outline_24dp"
        val id = resources?.getIdentifier(name, "drawable", OWN_PACKAGE) ?: 0
        val icon: Drawable? = if (id == 0) null else ResourcesCompat.getDrawable(resources!!, id, null)
        if (icon != null) item.icon = icon
    }

    /** Any id works for a menu item; this one isn't used by the viewer's own menu. */
    private const val ITEM_ID = 0x46524543
    private const val OWN_PACKAGE = "com.github.yutaplug.fixes"
}
