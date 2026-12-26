package com.github.yutaplug.fixes.newthemes

import android.content.Context
import android.content.res.Resources
import com.aliucord.Logger
import com.aliucord.Utils
import com.github.yutaplug.fixes.ThemeUi

/**
 * Where a look's colors come from: a small resource table ([ResourceTable]) that replaces the background colors
 * 126.21's layouts name directly and adds a style ([styleId]) with the background theme attributes, which each screen's
 * theme gets on top of Discord's. [LookLoader] (Android 11 and later) can swap tables at any time; [LegacyLookTable]
 * (older Android) holds the first one it was attached with until the app restarts.
 */
internal interface LookTable {
    /** Whether a new look can replace the loaded one while the app runs. */
    val swaps: Boolean

    /** The key of the look whose table is loaded ([Look.key]), or null. */
    val key: String?

    /** The style with the look's theme attributes, or 0 while there's no look. */
    val styleId: Int

    /** Builds and loads [look]'s table; null takes every change away (only where [swaps]). */
    fun use(context: Context, look: Look?)

    /** Puts the table in [resources] (each screen can have its own). */
    fun attach(resources: Resources)

    fun detach(resources: Resources)

    /** Takes the table away and deletes its files, where that's possible. */
    fun clear(context: Context)
}

internal object LookTables {
    /**
     * [look]'s table: Discord's background colors (the dark or light ones) and the attributes' style as [style], but
     * for those a custom theme sets: they stay Discord's, which is what the Themes plugin looks for. With
     * an [sdkVersion], every entry is in that configuration only.
     */
    fun build(look: Look, style: Int, sdkVersion: Int, logger: Logger): ByteArray {
        val colorId = ThemeUi.resourceId("primary_600", "color")
        val table = ResourceTable(colorId ushr 24, Utils.appContext.packageName, sdkVersion)
        table.nameType((colorId ushr 16) and 0xFF, "color")
        table.nameType((style ushr 16) and 0xFF, "style")
        // Beside Discord's own table (older Android), as many colors as it has: see [ResourceTable.reserve].
        if (sdkVersion != 0) {
            table.reserve((colorId ushr 16) and 0xFF, firstFree(Utils.appContext.resources, colorId) and 0xFFFF)
        }
        val items = ArrayList<Pair<Int, ResourceTable.Value>>()
        for (surface in Surface.values()) {
            val value = table.color(look.color(surface))
            for (name in if (look.dark) surface.darkColors else surface.lightColors) {
                if (look.leavesColor(name)) continue
                val id = ThemeUi.resourceId(name, "color")
                if (id != 0) table.put(id, name, value) else logger.warn("No color $name")
            }
            for (name in surface.attrs) {
                if (look.leavesAttr(name)) continue
                val id = ThemeUi.resourceId(name, "attr")
                if (id != 0) items.add(id to value) else logger.warn("No attribute $name")
            }
        }
        val cover = look.spoilerCover()
        if (cover != null && !look.leavesAttr(SPOILER_ATTR)) {
            val id = ThemeUi.resourceId(SPOILER_ATTR, "attr")
            if (id != 0) items.add(id to table.color(cover)) else logger.warn("No attribute $SPOILER_ATTR")
        }
        val previewCover = look.spoilerPreviewCover()
        if (previewCover != null && !look.leavesAttr(SPOILER_PREVIEW_ATTR)) {
            val id = ThemeUi.resourceId(SPOILER_PREVIEW_ATTR, "attr")
            val color = ThemeUi.resourceId(previewCover, "color")
            if (id != 0 && color != 0) items.add(id to table.reference(color)) else logger.warn("No attribute $SPOILER_PREVIEW_ATTR")
        }
        table.putStyle(style, "fixes_new_themes", items)
        return table.toBytes()
    }

    /** The first free id of each type asked about ([firstFree]), by type id. */
    private val freeIds = HashMap<Int, Int>()

    /**
     * The first style id after Discord's own: the table adds its style there, since a table can add entries to a type
     * as well as replace them. It starts from the app's own theme in its manifest, a style id: style names can't be
     * looked up (the decompiled `AppTheme_Dark` isn't the name in the app's table, so asking for it gave 0).
     */
    fun freeStyleId(resources: Resources): Int {
        val known = Utils.appContext.applicationInfo.theme
        if ((known ushr 24) != (ThemeUi.resourceId("primary_600", "color") ushr 24)) {
            throw IllegalStateException("The app's theme 0x${Integer.toHexString(known)} isn't one of its own styles")
        }
        return firstFree(resources, known)
    }

    /**
     * The first id after the last of [known]'s type in Discord's table. Found once per type, before any table is in
     * place, by asking which ids exist, doubling the step, then halving it; ids of a type are given out in one run, but
     * a few more after it are checked in case of a gap.
     */
    fun firstFree(resources: Resources, known: Int): Int {
        val type = known and -0x10000
        freeIds[type]?.let { return it }
        var last = known and 0xFFFF
        while (true) {
            var step = 1
            while (exists(resources, type, last + step)) {
                last += step
                step *= 2
            }
            // last exists, last + step doesn't: narrow down to the last one that does.
            var high = last + step
            while (high - last > 1) {
                val middle = (last + high) / 2
                if (exists(resources, type, middle)) last = middle else high = middle
            }
            var gap = 1
            while (gap <= GAP_CHECK && !exists(resources, type, last + gap)) gap++
            if (gap > GAP_CHECK) break
            last += gap
        }
        val free = type or (last + 1)
        freeIds[type] = free
        return free
    }

    private fun exists(resources: Resources, type: Int, entry: Int): Boolean {
        if (entry > 0xFFFF) return false
        return try {
            resources.getResourceName(type or entry)
            true
        } catch (_: Resources.NotFoundException) {
            false
        }
    }

    private const val GAP_CHECK = 64
}
