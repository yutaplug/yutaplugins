package com.github.yutaplug.fixes.frecents

import android.content.Intent
import android.content.res.Resources
import android.net.Uri
import android.graphics.Color
import android.graphics.PorterDuff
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
     * The GIF the viewer shows (or with [anyMedia], any picture or video), or null when it isn't one. Tenor and other GIF embeds play as video (their key is the
     * embed's link, which is what the picker sends, as newer Discord saves them); GIF files and links are images.
     */
    fun fromViewer(intent: Intent, anyMedia: Boolean): FavoriteGif? {
        val url = intent.getStringExtra("INTENT_MEDIA_URL")?.trim().orEmpty()
        val image = intent.getStringExtra("INTENT_IMAGE_URL")?.trim().orEmpty()
        val width = intent.getIntExtra("INTENT_MEDIA_WIDTH", 0)
        val height = intent.getIntExtra("INTENT_MEDIA_HEIGHT", 0)
        val source = try {
            intent.getParcelableExtra<android.os.Parcelable>("INTENT_MEDIA_SOURCE") as? MediaSource
        } catch (_: Throwable) {
            null
        }
        // 126.21 plays embeds from Discord's media proxy; the favorite keeps the real address, as newer clients save it.
        val video = source?.j?.toString()?.let { unproxied(it) }
        if (video != null && (source.l == MediaType.GIFV || isGifSite(url))) {
            // A Klipy GIF's video has no picture version under its name, but the embed's picture is Klipy's own
            // animated webp. Saved as a picture favorite, it shows here, and newer clients show picture favorites too.
            val picture = unproxied(image)
            if (isKlipy(video) && isKlipy(picture)) {
                return FavoriteGif(if (url.isNotEmpty()) url else picture, picture, false, width, height, 0)
            }
            return FavoriteGif(if (url.isNotEmpty()) url else video, video, true, width, height, 0)
        }
        val file = when {
            isGifFile(url) -> url
            isGifFile(image) -> image
            else -> return if (anyMedia) anyMedia(url, image, video, width, height) else null
        }
        // Saved under the file itself (users report desktop does the same). Outside GIF sites, the viewer's
        // link is the embed's page, which a post with several pictures shares: under it, one favorite marked them all.
        // A GIF site's page names one GIF, and is the key its picker saves, so it stays the key.
        return FavoriteGif(if (isGifSite(url)) url else canonical(file), canonical(file), false, width, height, 0)
    }

    /**
     * Any other picture or video, for "Favorite any media": saved like a GIF, a picture as an image and a video as a
     * video (the picker shows a still of it), in the same synced favorites, under the file itself like a GIF file.
     */
    private fun anyMedia(url: String, image: String, video: String?, width: Int, height: Int): FavoriteGif? {
        if (video != null) {
            val file = canonical(video)
            return FavoriteGif(file, file, true, width, height, 0)
        }
        val picture = when {
            isPicture(url) -> url
            image.isNotEmpty() -> unproxied(image)
            else -> return null
        }
        val file = canonical(picture)
        return FavoriteGif(file, file, false, width, height, 0)
    }

    /**
     * A GIF from the picker ([page] is its Tenor page, [image] the small GIF the picker loads), saved the way newer
     * clients save one from their picker: the page as its key and Tenor's mp4 as a video. A picture that isn't
     * Tenor's is saved as an image.
     */
    fun fromPicker(page: String, image: String, width: Int, height: Int): FavoriteGif {
        val tenor = TENOR_GIF.matcher(image)
        if (tenor.find()) {
            val video = image.substring(0, tenor.start()) + tenor.group(1) + TENOR_MP4 + tenor.group(2) + ".mp4"
            return FavoriteGif(page, video, true, width, height, 0)
        }
        return FavoriteGif(if (page.isNotEmpty()) page else image, image, false, width, height, 0)
    }

    /** An animated picture Fresco can draw for [gif]: its own file, or a GIF version of a Tenor or Giphy video. */
    fun previewOf(gif: FavoriteGif): String {
        if (!gif.video) return gif.src
        // Favorites starred here before 1.2.9 were saved with the media proxy's link. The proxy signs the path, so
        // the GIF version below has to come from the real address, or the proxy refuses it and the tile stays blank.
        val src = unproxied(gif.src)
        val tenor = TENOR_VIDEO.matcher(src)
        if (tenor.find()) return src.substring(0, tenor.start()) + tenor.group(1) + TENOR_TINY_GIF + tenor.group(2) + ".gif"
        val giphy = GIPHY_VIDEO.matcher(src)
        if (giphy.find()) return src.substring(0, giphy.start()) + giphy.group(1) + "200w.gif"
        return if (isGifFile(gif.url)) gif.url else gif.src
    }

    /**
     * [link] (a favorite [width] by [height], 0 when unknown) at the size of a picker tile, when its host can make one:
     * Tenor's and Giphy's small GIFs, or Discord's media proxy for uploaded files and links behind it. A video or AVIF
     * picture gets a still from the proxy. Any other link comes back as it is.
     *
     * Fresco decodes every frame of a GIF at its full size, and on the main thread when one isn't ready in time, so
     * a few originals in the picker (Tenor's are 20 times the size of its small ones) froze the app.
     */
    fun tileVersion(link: String, width: Int, height: Int): String {
        val direct = unproxied(link)
        val tenor = TENOR_GIF.matcher(direct)
        if (tenor.find()) return direct.substring(0, tenor.start()) + tenor.group(1) + TENOR_TINY_GIF + tenor.group(2) + ".gif"
        val giphy = GIPHY_GIF.matcher(direct)
        if (giphy.find()) return direct.substring(0, giphy.start()) + giphy.group(1) + "200w.gif"

        val uploaded = canonical(link).startsWith(CDN_ATTACHMENTS)
        if (!uploaded && direct == link) return link
        val still = needsStill(link)
        if (!still && width > 0 && height > 0 && width <= TILE_WIDTH && height <= TILE_MAX_HEIGHT) return link
        val file = canonical(link.substringBefore('#').substringBefore('?'))
        val out = StringBuilder(if (uploaded) PROXY_ATTACHMENTS + file.substring(CDN_ATTACHMENTS.length) else file).append('?')
        // An uploaded file's signature stays, the size and format asked for before don't.
        for (param in link.substringBefore('#').substringAfter('?', "").split('&')) {
            if (param.isEmpty() || param.substringBefore('=').lowercase(Locale.ROOT) in PROXY_PARAMS) continue
            out.append(param).append('&')
        }
        var wide = TILE_WIDTH
        var tall = if (width > 0 && height > 0) (TILE_WIDTH.toLong() * height / width).toInt() else TILE_MAX_HEIGHT
        if (tall > TILE_MAX_HEIGHT) {
            // The proxy crops to the size it's asked for. So a very tall one keeps its shape, with as many pixels.
            val shape = height.toDouble() / width
            wide = Math.sqrt(TILE_WIDTH * TILE_MAX_HEIGHT / shape).toInt()
            tall = (wide * shape).toInt()
        }
        out.append("width=").append(Math.max(1, wide))
        out.append("&height=").append(Math.max(1, tall))
        if (still) {
            out.append("&format=webp")
        } else if (pathOf(link).endsWith(".webp")) {
            // The proxy makes a still of an animated WebP unless it's asked not to.
            out.append("&animated=true")
        }
        return out.toString()
    }

    /** Whether [url] is a video or an AVIF picture, which Fresco can't draw. A still the proxy makes of one is fine. */
    fun needsStill(url: String): Boolean {
        if (url.endsWith("&format=webp")) return false
        val path = pathOf(url)
        return path.endsWith(".mp4") || path.endsWith(".webm") || path.endsWith(".mov") || path.endsWith(".avif")
    }

    private fun pathOf(url: String): String = url.substringBefore('?').substringBefore('#').lowercase(Locale.ROOT)

    /**
     * Whether a saved favorite ([url], [src]) is the same GIF as [gif]. Clients save one GIF under slightly different
     * links (the media proxy or the CDN, attachment links with new `ex`/`is`/`hm` parameters each time, http or
     * https), so links are compared without those differences, and a matching media file counts too.
     */
    fun sameGif(url: String, src: String?, gif: FavoriteGif): Boolean {
        // An empty link names nothing, so it never matches.
        if (url.isNotEmpty() && gif.url.isNotEmpty() && (url == gif.url || identity(url) == identity(gif.url))) return true
        return src != null && src.isNotEmpty() && gif.src.isNotEmpty() && identity(src) == identity(gif.src)
    }

    /**
     * A link as it identifies its media, behind any proxy: without its scheme, fragment, trailing slash, `www.` and
     * the query parameters that change between copies of one file (attachment signatures, the proxy's size and
     * format). The rest stays: paths are case-sensitive on most hosts (Tenor's and Giphy's ids are), and some links
     * name their GIF only in the query, so dropping those made different GIFs count as one (the star showed a GIF as
     * a favorite already, and starring it removed the other one instead).
     */
    fun identity(link: String): String {
        var out = canonical(unproxied(link.trim()))
        val scheme = out.indexOf("://")
        if (scheme >= 0) out = out.substring(scheme + 3)
        val fragment = out.indexOf('#')
        if (fragment >= 0) out = out.substring(0, fragment)
        var query = ""
        val queryAt = out.indexOf('?')
        if (queryAt >= 0) {
            query = kept(out.substring(queryAt + 1))
            out = out.substring(0, queryAt)
        }
        while (out.endsWith("/")) out = out.substring(0, out.length - 1)
        val slash = out.indexOf('/')
        var host = if (slash >= 0) out.substring(0, slash) else out
        val path = if (slash >= 0) out.substring(slash) else ""
        host = host.lowercase(Locale.ROOT)
        if (host.startsWith("www.")) host = host.substring(4)
        return if (query.isEmpty()) host + path else "$host$path?$query"
    }

    /** A query's parameters that name the media, sorted. */
    private fun kept(query: String): String {
        val params = ArrayList<String>()
        for (param in query.split('&')) {
            if (param.isEmpty()) continue
            val name = param.substringBefore('=').lowercase(Locale.ROOT)
            if (name !in VOLATILE_PARAMS) params.add(param)
        }
        params.sort()
        return params.joinToString("&")
    }

    /** Signatures on Discord's attachment links, and the sizes and formats its media proxy is asked for. */
    private val VOLATILE_PARAMS = setOf("ex", "is", "hm", "width", "height", "format", "quality", "size", "animated", "passthrough")

    /**
     * The address behind a Discord media proxy link (`https://images-ext-1.discordapp.net/external/<signature>/
     * [%3F<query>/]https/<host>/<path>`), or [url] itself when it isn't one.
     */
    fun unproxied(url: String): String {
        val marker = url.indexOf(PROXY_EXTERNAL)
        // Any of Discord's proxy hosts (images-ext-1, media.discordapp.net, ...): the host part ends at the marker.
        if (marker < 0 || url.indexOf('/', url.indexOf("://") + 3) < marker) return url
        val rest = url.substring(marker + PROXY_EXTERNAL.length)
        // Past the signature.
        var at = rest.indexOf('/')
        if (at < 0) return url
        var query = ""
        var next = rest.indexOf('/', at + 1)
        if (next < 0) return url
        var segment = rest.substring(at + 1, next)
        if (segment.startsWith("%3F") || segment.startsWith("%3f")) {
            query = "?" + Uri.decode(segment.substring(3))
            at = next
            next = rest.indexOf('/', at + 1)
            if (next < 0) return url
            segment = rest.substring(at + 1, next)
        }
        if (segment != "https" && segment != "http") return url
        return segment + "://" + rest.substring(next + 1) + query
    }

    /** Whether [url] is a picture Fresco can draw (not a video). */
    fun isPicture(url: String): Boolean {
        val path = url.substringBefore('?').substringBefore('#').lowercase(Locale.ROOT)
        return path.endsWith(".gif") || path.endsWith(".webp") || path.endsWith(".png") ||
            path.endsWith(".jpg") || path.endsWith(".jpeg") || path.startsWith("file:")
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
        return lower.contains("://tenor.com/") || lower.contains("://giphy.com/") || lower.contains("://www.giphy.com/") ||
            lower.contains("://klipy.com/") || lower.contains("://www.klipy.com/")
    }

    /**
     * A file on Klipy's media host (`static.klipy.com`). Each format of a GIF has its own name there, and any other
     * name gets a "no longer available" placeholder (with status 200), so formats can't be derived from one another.
     */
    private fun isKlipy(url: String): Boolean = url.lowercase(Locale.ROOT).contains("://static.klipy.com/")

    /** Uploaded files by their own address, not the media proxy's, as Discord's clients save them. */
    private fun canonical(url: String): String =
        if (url.startsWith(PROXY_ATTACHMENTS)) CDN_ATTACHMENTS + url.substring(PROXY_ATTACHMENTS.length) else url

    /** A Tenor video: the media id ends in five characters naming the format (AAAPo for mp4). */
    private val TENOR_VIDEO = Pattern.compile("((?:media\\d*|c)\\.tenor\\.com/[A-Za-z0-9_-]+)[A-Za-z0-9_-]{5}(/[^/?#]+?)\\.mp4")
    private const val TENOR_TINY_GIF = "AAAAM"
    private const val TENOR_MP4 = "AAAPo"

    /** A Tenor GIF file, as the picker loads them: the same media id and format suffix as [TENOR_VIDEO], as .gif. */
    private val TENOR_GIF = Pattern.compile("((?:media\\d*|c)\\.tenor\\.com/[A-Za-z0-9_-]+)[A-Za-z0-9_-]{5}(/[^/?#]+?)\\.gif")
    private val GIPHY_VIDEO = Pattern.compile("(giphy\\.com/media/(?:v1\\.[^/]+/)?[A-Za-z0-9]+/)[^/?#]+\\.mp4")
    private val GIPHY_GIF = Pattern.compile("(giphy\\.com/media/(?:v1\\.[^/]+/)?[A-Za-z0-9]+/)[^/?#]+\\.(?:gif|webp)")

    /** A tile is about this many pixels wide in Tenor's small GIFs too (220). */
    private const val TILE_WIDTH = 240
    private const val TILE_MAX_HEIGHT = 480
    private val PROXY_PARAMS = setOf("width", "height", "format", "quality", "size", "animated")
    private const val PROXY_EXTERNAL = ".discordapp.net/external/"
    private const val PROXY_ATTACHMENTS = "https://media.discordapp.net/attachments/"
    private const val CDN_ATTACHMENTS = "https://cdn.discordapp.com/attachments/"
}

/** The star in the media viewer's top bar for a GIF: favorites or unfavorites it. */
internal object GifStar {
    fun add(screen: WidgetMedia, resources: Resources?, anyMedia: Boolean, newIcons: Boolean) {
        val intent = screen.mostRecentIntent ?: return
        // A GIF, or with "Favorite any media" any other picture or video: newer Discord saves those with the GIFs too.
        val gif = GifMedia.fromViewer(intent, false) ?: (if (anyMedia) GifMedia.fromViewer(intent, true) else null) ?: return
        // Discord inflated the viewer's menu again just before, so the star is added each time.
        val toolbar = (screen.activity as? AppActivity)?.u ?: return
        val menu = toolbar.menu ?: return
        val item = menu.findItem(ITEM_ID) ?: menu.add(Menu.NONE, ITEM_ID, Menu.NONE, "Favorite").apply {
            setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
        }
        show(item, resources, FrecencyStore.isFavoriteGif(gif), newIcons)
        // The item's own listener runs before the toolbar's, which only knows Discord's items.
        item.setOnMenuItemClickListener {
            val favorite = !FrecencyStore.isFavoriteGif(gif)
            FrecencyStore.setFavoriteGif(gif, favorite)
            // What was saved and what the picker will draw for it: favorites starred here have shown blank on some
            // phones, and a log with this line shows which link broke. These are public media links.
            if (favorite) {
                val source = try {
                    intent.getParcelableExtra<android.os.Parcelable>("INTENT_MEDIA_SOURCE") as? MediaSource
                } catch (_: Throwable) {
                    null
                }
                LOG.info(
                    "Favorited: page ${gif.url}, file ${gif.src}, ${if (gif.video) "video" else "image"} " +
                        "${gif.width}x${gif.height}, preview ${GifMedia.previewOf(gif)}; viewer had " +
                        "${source?.l} ${source?.j}, image ${intent.getStringExtra("INTENT_IMAGE_URL")}",
                )
            }
            show(item, resources, favorite, newIcons)
            Utils.showToast(if (favorite) "Added to favorites" else "Removed from favorites")
            true
        }
    }

    /**
     * A filled yellow star when it's a favorite (newer Discord's color), an outlined white one when not. With Newer
     * icons on, they're newer Discord's stars, like the icons beside it.
     */
    private fun show(item: MenuItem, resources: Resources?, favorite: Boolean, newIcons: Boolean) {
        item.title = if (favorite) "Remove from favorites" else "Add to favorites"
        val name = if (newIcons) {
            if (favorite) "new_icon_star" else "new_icon_staroutline"
        } else {
            if (favorite) "ic_star_filled_24dp" else "ic_star_outline_24dp"
        }
        val id = resources?.getIdentifier(name, "drawable", OWN_PACKAGE) ?: 0
        val icon: Drawable? = if (id == 0) null else ResourcesCompat.getDrawable(resources!!, id, null)
        // The newer ones are light grey pictures, made to be tinted.
        if (newIcons) icon?.mutate()?.setColorFilter(if (favorite) YELLOW else Color.WHITE, PorterDuff.Mode.SRC_IN)
        if (icon != null) item.icon = icon
    }

    /** Any id works for a menu item; this one isn't used by the viewer's own menu. */
    private const val ITEM_ID = 0x46524543
    private const val YELLOW = 0xFFF0B232.toInt()
    private val LOG = com.aliucord.Logger("Fixes/Frecents")
    private const val OWN_PACKAGE = "com.github.yutaplug.fixes"
}
