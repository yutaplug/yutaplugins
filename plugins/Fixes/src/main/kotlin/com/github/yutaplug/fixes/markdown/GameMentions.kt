package com.github.yutaplug.fixes.markdown

import SpoilerSpan
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.ReplacementSpan
import android.text.style.StyleSpan
import com.aliucord.Utils
import com.discord.utilities.spans.ClickableSpan
import com.discord.utilities.textprocessing.MessageParseState
import com.discord.utilities.textprocessing.MessageRenderContext
import com.github.yutaplug.fixes.ThemeUi
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.regex.Matcher
import java.util.regex.Pattern

/**
 * Game mentions (`<@$id>`): shown as the game's icon and name, like newer Discord, and tapping one opens its profile.
 *
 * A mention first shows what's known; names and icons load in the background and are kept on disk for a week, and
 * when one arrives [onChange] runs, so the messages on screen can be [filled] in without being parsed again.
 */
internal class GameMentions(private val folder: File, private val onChange: () -> Unit) {
    class Game(val name: String, val icon: Bitmap?)

    private val games = ConcurrentHashMap<String, Game>()
    private val iconsLoading = ConcurrentHashMap.newKeySet<String>()
    private val loading = ConcurrentHashMap.newKeySet<String>()
    private val failedAt = ConcurrentHashMap<String, Long>()

    @Volatile private var running = true

    fun rule(): ChatRule = MentionRule()

    fun name(id: String): String? = games[id]?.name

    /**
     * Puts games in place of the raw `<@$id>` mentions in a custom status, which Discord shows without parsing: the icon
     * and name in the text's own color. True if there were any.
     */
    fun showIn(text: SpannableStringBuilder): Boolean {
        if (text.indexOf("<@$") < 0) return false
        val matcher = IN_STATUS.matcher(text.toString())
        val found = ArrayList<Pair<Int, String>>()
        while (matcher.find()) found.add(matcher.start() to matcher.group(1)!!)
        // From the end, so replacing one doesn't move the others.
        var index = found.size - 1
        while (index >= 0) {
            val (at, id) = found[index--]
            val known = games[id]
            val content = label(id, known, Color.TRANSPARENT)
            text.replace(at, at + id.length + 4, content)
            if (known == null || id in iconsLoading) {
                text.setSpan(Waiting(id, Color.TRANSPARENT), at, at + content.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            if (known == null) load(id)
        }
        return found.isNotEmpty()
    }

    /** Puts the names and icons that arrived into the mentions still waiting for them. True if any changed. */
    fun fill(text: SpannableStringBuilder): Boolean {
        val waiting = text.getSpans(0, text.length, Waiting::class.java)
        if (waiting.isEmpty()) return false
        // From the end, so filling one doesn't move the others.
        waiting.sortByDescending { text.getSpanStart(it) }
        var changed = false
        for (mention in waiting) {
            val arrived = games[mention.id]
            val at = text.getSpanStart(mention)
            val until = text.getSpanEnd(mention)
            // Nothing new yet, or the mention's text is gone.
            if (arrived == null || at < 0 || until <= at) continue
            text.removeSpan(mention)
            val content = label(mention.id, arrived, mention.background)
            replaceKeepingSpans(text, at, until, content)
            // Still marked while its icon is on its way.
            if (mention.id in iconsLoading) text.setSpan(mention, at, at + content.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            changed = true
        }
        return changed
    }

    fun stop() {
        running = false
        games.clear()
        iconsLoading.clear()
        loading.clear()
        failedAt.clear()
    }

    private inner class MentionRule : ChatRule(GAME_MENTION) {
        override fun parse(match: Matcher, parser: ChatParser, state: MessageParseState): ChatSpec =
            ChatSpec(MentionNode(match.group(1)!!), state)
    }

    private inner class MentionNode(private val id: String) : ChatNode() {
        override fun render(builder: SpannableStringBuilder, context: MessageRenderContext) {
            val ctx = context.context
            val background = ThemeUi.color(ctx, "theme_chat_mention_background", Color.TRANSPARENT)
            val foreground = ThemeUi.color(ctx, "theme_chat_mention_foreground", Color.WHITE)
            val known = games[id]
            val from = builder.length
            builder.append(label(id, known, background))
            val look = mutableListOf<Any>(
                StyleSpan(Typeface.BOLD),
                ForegroundColorSpan(foreground),
                BackgroundColorSpan(background),
                ClickableSpan(foreground, false, null, { tapped ->
                    GameSheet.open(tapped, id, games[id]?.name)
                    kotlin.Unit.a
                }),
            )
            // Marks the mention, wherever later changes to the text move it, until it's filled in.
            if (known == null || id in iconsLoading) look.add(Waiting(id, background))
            for (span in look) builder.setSpan(span, from, builder.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (known == null) load(id)
        }
    }

    private class Waiting(val id: String, val background: Int)

    // region loading

    private fun load(id: String) {
        val appId = id.toLongOrNull() ?: return
        if (appId <= 0 || !running || games.containsKey(id)) return
        val failed = failedAt[id]
        if (failed != null && SystemClock.elapsedRealtime() - failed < RETRY_AFTER_MS) return
        if (!loading.add(id)) return
        Utils.threadPool.execute {
            try {
                if (running) loadNow(id, appId)
            } catch (_: Throwable) {
                failedAt[id] = SystemClock.elapsedRealtime()
            } finally {
                loading.remove(id)
            }
        }
    }

    private fun loadNow(id: String, appId: Long) {
        val saved = File(folder, "$id.json")
        var info = if (saved.exists() && System.currentTimeMillis() - saved.lastModified() < KEEP_MS) {
            try {
                JSONObject(saved.readText())
            } catch (_: Exception) {
                null
            }
        } else {
            null
        }
        if (info == null) {
            val app = GameDetails.get("/applications/$appId/rpc")
            val name = app?.optString("name")?.trim()
            if (app == null || name.isNullOrEmpty()) {
                failedAt[id] = SystemClock.elapsedRealtime()
                return
            }
            info = JSONObject().put("name", name)
            if (!app.isNull("icon")) info.put("icon", app.optString("icon"))
            write(saved, info.toString().toByteArray())
        }
        val name = info.optString("name")
        val iconHash = if (info.isNull("icon")) null else info.optString("icon").takeIf { it.isNotEmpty() }
        val iconFile = File(folder, "$id.png")
        if (iconHash == null) {
            publish(id, Game(name, null), iconComing = false)
            return
        }
        val savedIcon = if (iconFile.exists()) BitmapFactory.decodeFile(iconFile.path) else null
        if (savedIcon != null) {
            publish(id, Game(name, savedIcon), iconComing = false)
            return
        }
        // The name now, the icon once it's downloaded.
        publish(id, Game(name, null), iconComing = true)
        val downloaded = download("https://cdn.discordapp.com/app-icons/$appId/$iconHash.png?size=$ICON_SIZE")
        val bitmap = downloaded?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
        if (bitmap != null) write(iconFile, downloaded)
        publish(id, Game(name, bitmap), iconComing = false)
    }

    /** The file at [url], or null if it couldn't be had in 10 seconds. */
    private fun download(url: String): ByteArray? {
        val http = URL(url).openConnection() as? HttpURLConnection ?: return null
        http.connectTimeout = 10_000
        http.readTimeout = 10_000
        try {
            if (http.responseCode != 200) return null
            return http.inputStream.use { it.readBytes() }
        } catch (_: Exception) {
            return null
        } finally {
            http.disconnect()
        }
    }

    /** Through a temporary file, so a crash halfway never leaves a broken one. */
    private fun write(file: File, bytes: ByteArray) {
        try {
            folder.mkdirs()
            val partial = File(folder, file.name + ".part")
            partial.writeBytes(bytes)
            val moved = partial.renameTo(file)
            if (!moved) partial.delete()
        } catch (_: Exception) {
        }
    }

    private fun publish(id: String, game: Game, iconComing: Boolean) {
        if (!running) return
        if (iconComing) iconsLoading.add(id) else iconsLoading.remove(id)
        games[id] = game
        Utils.mainThread.post { if (running) onChange() }
    }

    // endregion

    private companion object {
        const val RETRY_AFTER_MS = 60_000L
        const val KEEP_MS = 7L * 24 * 60 * 60 * 1000
        const val ICON_SIZE = 64

        /** What a mention shows: `@` and the name (or id), or the icon in place of the `@`. */
        fun label(id: String, game: Game?, background: Int): CharSequence {
            val icon = game?.icon ?: return "@" + (game?.name ?: id)
            val text = SpannableStringBuilder("￼").append(game.name)
            text.setSpan(IconInMention(icon, background), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            return text
        }

        /**
         * Replaces [start]..[end] with [content], keeping the spans around it (quote bars, list markers, spoilers,
         * the mention's own style): Android drops a span whose whole text is replaced.
         */
        fun replaceKeepingSpans(text: SpannableStringBuilder, start: Int, end: Int, content: CharSequence) {
            val around = ArrayList<Any>()
            val bounds = ArrayList<IntArray>()
            for (span in text.getSpans(start, end, Any::class.java)) {
                val spanStart = text.getSpanStart(span)
                val spanEnd = text.getSpanEnd(span)
                if (spanStart <= start && spanEnd >= end) {
                    around.add(span)
                    bounds.add(intArrayOf(spanStart, spanEnd, text.getSpanFlags(span)))
                }
            }
            for (span in around) text.removeSpan(span)
            text.replace(start, end, content)
            val shift = content.length - (end - start)
            var index = 0
            while (index < around.size) {
                val (spanStart, spanEnd, flags) = bounds[index]
                text.setSpan(around[index], spanStart, spanEnd + shift, flags)
                index++
            }
        }
    }
}

/**
 * A game's icon in place of the mention's `@`, on the mention's background (which doesn't reach a replaced character).
 * In a hidden spoiler it's covered like the text around it. With a [tint], it's a plain icon in that color, for links to
 * a server's pages.
 */
internal class IconInMention(private val icon: Bitmap, private val background: Int, private val tint: Int? = null) : ReplacementSpan() {
    private val imagePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        if (tint != null) colorFilter = PorterDuffColorFilter(tint, PorterDuff.Mode.SRC_IN)
    }
    private val fillPaint = Paint()
    private val bounds = RectF()
    private val round = Path()

    override fun getSize(paint: Paint, text: CharSequence?, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int {
        fm?.let { paint.getFontMetricsInt(it) }
        return (paint.textSize * 1.35f).toInt()
    }

    override fun draw(
        canvas: Canvas,
        text: CharSequence?,
        start: Int,
        end: Int,
        x: Float,
        top: Int,
        y: Int,
        bottom: Int,
        paint: Paint,
    ) {
        val width = getSize(paint, text, start, end, null).toFloat()
        val spoiler = (text as? Spanned)?.getSpans(start, end, SpoilerSpan::class.java)?.firstOrNull { !it.l }
        val cover = spoiler?.j ?: background
        if (Color.alpha(cover) != 0) {
            fillPaint.color = cover
            canvas.drawRect(x, top.toFloat(), x + width, bottom.toFloat(), fillPaint)
        }
        if (spoiler != null) return
        val size = paint.textSize * 1.1f
        val left = x + paint.textSize * 0.1f
        val middle = y + (paint.fontMetrics.ascent + paint.fontMetrics.descent) / 2
        bounds.set(left, middle - size / 2, left + size, middle + size / 2)
        if (tint != null) {
            canvas.drawBitmap(icon, null, bounds, imagePaint)
            return
        }
        round.reset()
        round.addRoundRect(bounds, size / 4, size / 4, Path.Direction.CW)
        val saved = canvas.save()
        canvas.clipPath(round)
        canvas.drawBitmap(icon, null, bounds, imagePaint)
        canvas.restoreToCount(saved)
    }
}

/** `<@$id>`, compiled once rather than for each parse. */
private val GAME_MENTION: Pattern = Pattern.compile("^<@\\$([0-9]{1,20})>")
private val IN_STATUS: Pattern = Pattern.compile("<@\\$([0-9]{1,20})>")
