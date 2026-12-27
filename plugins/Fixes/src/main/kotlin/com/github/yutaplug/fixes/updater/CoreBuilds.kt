package com.github.yutaplug.fixes.updater

import android.os.SystemClock
import com.aliucord.Logger
import com.aliucord.Utils
import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.regex.Pattern

/** Aliucord's own builds, from the `builds` branch of Aliucord/Aliucord on GitHub. */
internal object CoreBuilds {
    private const val REPO = "Aliucord/Aliucord"
    const val DATA_URL = "https://raw.githubusercontent.com/$REPO/builds/data.json"
    const val ZIP_URL = "https://raw.githubusercontent.com/$REPO/builds/Aliucord.zip"

    /** Aliucord has no changelog of its own; this one is kept on yutaplug's Aliucord documentation site. */
    private const val CHANGELOG_SOURCE = "https://raw.githubusercontent.com/yutaplug/Aliucord/refs/heads/main/index.md"
    const val CHANGELOG_URL = "https://yutaplug.github.io/Aliucord/#changelog"

    private val NEWLINE = Pattern.compile("\\r?\\n")
    private val VERSION_HEADER = Pattern.compile("^#{2,4}\\s*v?(\\d+(?:\\.\\d+){1,2})\\b.*$")

    /** The date that ends a version's header, like `- December 15, 2026`. */
    private val HEADER_DATE = Pattern.compile("-\\s*(\\p{L}+ \\d{1,2}, \\d{4})$")

    /** Whether Aliucord is loading a custom core pushed by a developer, which must not be replaced. */
    fun isCustomCoreLoaded(): Boolean = try {
        val updater = Class.forName("com.aliucord.updater.CoreUpdater")
        updater.getDeclaredMethod("isCustomCoreLoaded").apply { isAccessible = true }.invoke(null) as Boolean
    } catch (_: Throwable) {
        false
    }

    /** The documentation site's page as last loaded, so the changelog opens without waiting for it. */
    @Volatile
    private var page: String? = null
    private var pageLoadedAt = 0L

    private const val PAGE_AGE_MS = 10 * 60_000L

    /** Loads the changelog's page unless that was done recently. Does network requests; call it off the main thread. */
    @Synchronized
    private fun loadPage(logger: Logger): String {
        val now = SystemClock.elapsedRealtime()
        page?.let { if (now - pageLoadedAt < PAGE_AGE_MS) return it }
        return try {
            GitHubFiles(logger).text(CHANGELOG_SOURCE).also {
                page = it
                pageLoadedAt = now
            }
        } catch (e: Throwable) {
            page ?: throw e
        }
    }

    /** Gets the changelog ready where a button for it is shown. */
    fun prepareChangelog(logger: Logger) = Utils.threadPool.execute {
        try {
            loadPage(logger)
        } catch (e: Throwable) {
            logger.warn("Could not load Aliucord's changelog: ${e.message}")
        }
    }

    /** [changelog] from the page that's already here, or null if there's none yet. */
    fun knownChangelog(from: String?, to: String): String? = try {
        page?.let { buildChangelog(from, to, it) }
    } catch (_: Throwable) {
        null
    }

    /**
     * Aliucord's changes after [from] up to [to] (every version up to [to] if [from] is null), from the
     * `# Changelog` section of the documentation site, with a warning if [to] isn't listed there yet.
     */
    fun changelog(from: String?, to: String, logger: Logger): String = try {
        buildChangelog(from, to, loadPage(logger))
    } catch (e: Throwable) {
        logger.warn("Could not load Aliucord's changelog: ${e.message}")
        "# Aliucord $to\n* Couldn't load the changelog. Tap the icon below to open it in your browser."
    }

    /** The date next to [version] in a [changelog] made here, or null if it has none. */
    fun dateIn(changelog: String, version: String): String? = NEWLINE.split(changelog)
        .firstOrNull { it.startsWith("# $version · ") }?.substringAfter(" · ")

    private fun buildChangelog(from: String?, to: String, page: String): String {
        val dates = HashMap<String, String>()
        // version -> its bullet points, newest first, as listed on the page.
        val versions = LinkedHashMap<String, MutableList<String>>()
        var inChangelog = false
        var current: MutableList<String>? = null
        for (raw in NEWLINE.split(page)) {
            val line = raw.trim()
            if (line.startsWith("# ")) {
                if (inChangelog) break
                inChangelog = line.substring(2).trim().equals("Changelog", ignoreCase = true)
                continue
            }
            if (!inChangelog) continue
            val m = VERSION_HEADER.matcher(line)
            if (m.matches()) {
                val version = m.group(1)!!
                current = versions.getOrPut(version) { ArrayList() }
                val date = HEADER_DATE.matcher(line)
                if (date.find()) dates[version] = localDate(date.group(1)!!)
                continue
            }
            if (current != null && (line.startsWith("- ") || line.startsWith("* "))) {
                current.add(line.substring(2).trim())
            }
        }
        if (versions.isEmpty()) throw IllegalStateException("No versions in the changelog")

        val newestListed = versions.keys.firstOrNull { Versions.parse(it) != null }
        val included = versions.filterKeys { version ->
            (from == null || Versions.newer(version, from)) && !Versions.newer(version, to)
        }
        return buildString {
            if (Versions.newer(to, newestListed)) {
                append("# Changelog not updated yet\n")
                append("* The changelog hasn't been updated for Aliucord ").append(to).append(" yet")
                append(if (included.isEmpty()) ", so its changes aren't listed.\n\n" else ". Only older changes are listed below.\n\n")
            }
            for ((version, lines) in included) {
                append("# ").append(version)
                dates[version]?.let { append(" · ").append(it) }
                append('\n')
                if (lines.isEmpty()) append("* No user-facing changes.\n")
                for (line in lines) append("* ").append(line).append('\n')
                append('\n')
            }
        }.trim()
    }

    /** The page's [date] written the way plugins' release dates are, or as it is if it can't be read. */
    private fun localDate(date: String): String = try {
        // Read in the phone's time zone, which it is also shown in, so the day stays the same.
        ReleaseDates.format(SimpleDateFormat("MMMM d, yyyy", Locale.US).parse(date)!!.time)
    } catch (_: ParseException) {
        date
    }
}
