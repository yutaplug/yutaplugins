package com.github.yutaplug.fixes.profilestyles

import android.graphics.Typeface
import android.widget.TextView
import com.aliucord.Http
import com.aliucord.Logger
import com.aliucord.Utils
import java.io.File
import java.lang.ref.WeakReference
import java.util.regex.Pattern

/**
 * The display name fonts. Discord serves them only as woff2, which Android can't be counted on to read, so each is
 * fetched once as TTF and kept in the app's files: from Google Fonts, or the type foundry's own release. The one made
 * for Discord (Pricedown) is Discord's own file, which [Woff2] can unpack. The Discord ids are `display_name_styles.font_id` (docs.discord.food, Display Name Font).
 */
internal object StyleFonts {
    /**
     * Where a font comes from: a Google Fonts family at a weight ([family]), or a TTF link ([url]). Google Fonts makes
     * a static file of any weight, even of a variable font, so it draws at that weight on every Android version. With
     * [packed], the link is to a woff2 file.
     */
    private class Source(val family: String?, val weight: Int, val url: String?, val packed: Boolean = false) {
        /** Names the saved file, so a font whose source changes in an update is downloaded again. */
        val key: String get() = Integer.toHexString((family?.let { "$it@$weight" } ?: url).hashCode())
    }

    private fun google(family: String, weight: Int = 400) = Source(family, weight, null)

    private fun file(url: String) = Source(null, 0, url)

    private fun discord(asset: String) = Source(null, 0, "https://discord.com/assets/$asset.woff2", packed = true)

    /**
     * By font id. 11 (gg Sans, the default) and the retired ones without a free release use the app's own font. The
     * weights are the ones Discord's web app declares for its copy of each font (`@font-face` `font-weight`; it turns
     * off synthesized bold, so that's the weight names are drawn at).
     */
    private val sources = mapOf(
        1 to google("Bangers"),
        2 to google("BioRhyme"),
        3 to google("Cherry Bomb One"),
        4 to google("Chicle"),
        6 to google("MuseoModerno", 500),
        7 to file("https://raw.githubusercontent.com/aeranelya/neo-castel/HEAD/Neo-castel.ttf"),
        8 to google("Pixelify Sans"),
        10 to file("https://raw.githubusercontent.com/collletttivo/sinistre/HEAD/fonts/Sinistre-Regular.ttf"),
        12 to google("Zilla Slab", 600),
        13 to google("Playpen Sans", 700),
        14 to google("Orbitron", 700),
        15 to google("New Rocker"),
        16 to google("Kalam", 700),
        // HEXAGON in Discord's settings protobuf: the GTA VI campaign's font, a Pricedown drawn for Discord.
        17 to discord("a7bafac436428e6c"),
    )

    /** How much wider than gg Sans each font is drawn, from Discord's `letter-spacing` (em). */
    private val spacing = mapOf(3 to 0.04f, 6 to 0.01f, 7 to 0.02f, 8 to 0.02f, 10 to 0.01f, 12 to 0.03f, 14 to 0.03f)

    /** The font file's link in Google Fonts' stylesheet. */
    private val ttfLink = Pattern.compile("url\\((https://fonts\\.gstatic\\.com/[^)\\s]+\\.ttf)\\)")

    private val logger = Logger("Fixes/StyleFonts")
    private val ready = HashMap<Int, Typeface>()
    private val loading = HashSet<Int>()

    /** When each font last failed to download, so a bad connection doesn't retry on every row. */
    private val failedAt = HashMap<Int, Long>()

    /** Views waiting for a font, to be redrawn when it arrives. Weak: a closed screen's rows mustn't stay. */
    private val waiting = ArrayList<WeakReference<TextView>>()

    fun has(fontId: Int) = sources.containsKey(fontId)

    /**
     * How big each font's letters are next to the file this downloads. Discord's own copies of three fonts have
     * more units per em than the public releases (MuseoModerno 1086, Playpen Sans 1100, Orbitron 1220, against 1000)
     * with the same outlines, so the same text size draws their letters that much smaller.
     */
    private val sizes = mapOf(6 to 1000f / 1086f, 13 to 1000f / 1100f, 14 to 1000f / 1220f)

    fun letterSpacing(fontId: Int) = spacing[fontId] ?: 0f

    fun sizeScale(fontId: Int) = sizes[fontId] ?: 1f

    /** The font, or null while it downloads ([view] is redrawn then). Main thread only. */
    fun get(fontId: Int, view: TextView): Typeface? {
        ready[fontId]?.let { return it }
        val source = sources[fontId] ?: return null
        val failed = failedAt[fontId]
        if (failed != null && System.currentTimeMillis() - failed < RETRY_MS) return null
        if (waiting.size >= MAX_WAITING) waiting.removeAll { it.get() == null }
        if (waiting.size < MAX_WAITING) waiting.add(WeakReference(view))
        if (loading.add(fontId)) Utils.threadPool.execute { load(fontId, source) }
        return null
    }

    private fun load(fontId: Int, source: Source) {
        val face = try {
            val dir = File(Utils.appContext.filesDir, "fixes_name_fonts").apply { mkdirs() }
            val name = "$fontId-${source.key}"
            val file = File(dir, "$name.ttf")
            if (!file.exists() || file.length() == 0L) {
                // The font's older files (another source or weight, or from before files were named this way).
                dir.listFiles()?.forEach {
                    if ((it.name.startsWith("$fontId.") || it.name.startsWith("$fontId-")) && it.name != file.name) it.delete()
                }
                val part = File(dir, "$name.part")
                Http.simpleDownload(source.url ?: googleLink(source), part)
                if (source.packed) part.writeBytes(Woff2.unpack(part.readBytes()))
                if (!part.renameTo(file)) throw IllegalStateException("Couldn't save the font")
            }
            Typeface.createFromFile(file)
        } catch (e: Throwable) {
            logger.warn("Couldn't load display name font $fontId: ${e.message}")
            null
        }
        Utils.mainThread.post {
            loading.remove(fontId)
            if (face == null) {
                failedAt[fontId] = System.currentTimeMillis()
                return@post
            }
            ready[fontId] = face
            val views = waiting.mapNotNull { it.get() }
            waiting.clear()
            for (view in views) NamePainter.repaint(view)
        }
    }

    /**
     * Asks Google Fonts' stylesheet API for the family's TTF at the weight. It answers browsers too old for woff2
     * with one whole TTF (no unicode-range subsets), hence the old user agent.
     */
    private fun googleLink(source: Source): String {
        val family = source.family!!.replace(' ', '+')
        val css = Http.Request("https://fonts.googleapis.com/css2?family=$family:wght@${source.weight}").use { request ->
            request.setHeader("User-Agent", "Mozilla/4.0")
            val response = request.execute()
            if (!response.ok()) throw IllegalStateException("Google Fonts answered ${response.statusCode}")
            response.text()
        }
        val match = ttfLink.matcher(css)
        if (!match.find()) throw IllegalStateException("No TTF for ${source.family} ${source.weight}")
        return match.group(1)!!
    }

    fun clear() {
        waiting.clear()
        failedAt.clear()
    }

    private const val RETRY_MS = 10 * 60_000L
    private const val MAX_WAITING = 300
}
