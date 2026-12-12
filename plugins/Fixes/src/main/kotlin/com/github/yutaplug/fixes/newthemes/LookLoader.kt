package com.github.yutaplug.fixes.newthemes

import android.annotation.TargetApi
import android.content.Context
import android.content.res.Resources
import android.content.res.loader.ResourcesLoader
import android.content.res.loader.ResourcesProvider
import android.os.ParcelFileDescriptor
import com.aliucord.Logger
import com.aliucord.Utils
import java.io.File

/**
 * Recolors Discord with Android 11's resource loaders: no hooks on color lookups, which run all the time. A small
 * resource table ([ResourceTable]) replaces the background colors 126.21's layouts name directly and adds a style
 * ([styleId]) with the background theme attributes, which each screen's theme gets on top of Discord's. Changing the
 * look swaps the table under the one loader, so every screen it was added to follows.
 *
 * Only built on Android 11 and later; nothing here may run before that.
 */
@TargetApi(30)
internal class LookLoader(private val logger: Logger) {
    private val loader = ResourcesLoader()
    private var provider: ResourcesProvider? = null
    private var file: File? = null

    /** The style with the look's theme attributes, or 0 while there's no look. */
    var styleId = 0
        private set

    /** Which look the table holds, or null. */
    var key: String? = null
        private set

    /** Builds and loads [look]'s table; null takes every change away. */
    fun use(context: Context, look: Look?) {
        if (look?.key == key) return
        val old = provider
        val oldFile = file
        if (look == null) {
            loader.clearProviders()
            provider = null
            file = null
            styleId = 0
            key = null
        } else {
            val style = freeStyleId(context.resources)
            val table = build(look, style)
            val dir = File(context.cacheDir, "fixes-looks").apply { mkdirs() }
            // A new file each time: the old table can still be in use until the loader has switched.
            val next = File(dir, "look-${System.nanoTime()}.arsc")
            next.writeBytes(table)
            val loaded = ParcelFileDescriptor.open(next, ParcelFileDescriptor.MODE_READ_ONLY).use {
                ResourcesProvider.loadFromTable(it, null)
            }
            loader.setProviders(listOf(loaded))
            provider = loaded
            file = next
            styleId = style
            key = look.key
        }
        try {
            old?.close()
        } catch (e: Throwable) {
            logger.warn("Couldn't close the old theme table: $e")
        }
        oldFile?.delete()
    }

    /** Adds the loader to [resources] (each screen has its own); Android ignores one that is already there. */
    fun attach(resources: Resources) {
        resources.addLoaders(loader)
    }

    fun detach(resources: Resources) {
        resources.removeLoaders(loader)
    }

    /** Takes the table away and deletes its file; the loader stays on resources it was added to, empty. */
    fun clear(context: Context) {
        use(context, null)
        File(context.cacheDir, "fixes-looks").listFiles()?.forEach { it.delete() }
    }

    private fun build(look: Look, style: Int): ByteArray {
        val colorId = Utils.getResId("primary_600", "color")
        val table = ResourceTable(colorId ushr 24, Utils.appContext.packageName)
        table.nameType((colorId ushr 16) and 0xFF, "color")
        table.nameType((style ushr 16) and 0xFF, "style")
        val items = ArrayList<Pair<Int, ResourceTable.Value>>()
        for (surface in Surface.values()) {
            val value = table.color(look.color(surface))
            for (name in if (look.dark) surface.darkColors else surface.lightColors) {
                val id = Utils.getResId(name, "color")
                if (id != 0) table.put(id, name, value) else logger.warn("No color $name")
            }
            for (name in surface.attrs) {
                val id = Utils.getResId(name, "attr")
                if (id != 0) items.add(id to value) else logger.warn("No attribute $name")
            }
        }
        table.putStyle(style, "fixes_new_themes", items)
        return table.toBytes()
    }

    private var freeStyle = 0

    /**
     * The first style id after Discord's own: the table adds its style there, since a loader can add entries to a
     * type as well as replace them. Found once by asking which ids exist, doubling the step, then halving it; ids of a
     * type are given out in one run, but a few more after it are checked in case of a gap. It starts from the app's own
     * theme in its manifest, a style id: style names can't be looked up (the decompiled `AppTheme_Dark` isn't the name
     * in the app's table, so asking for it gave 0).
     */
    private fun freeStyleId(resources: Resources): Int {
        if (freeStyle != 0) return freeStyle
        val known = Utils.appContext.applicationInfo.theme
        if ((known ushr 24) != (Utils.getResId("primary_600", "color") ushr 24)) {
            throw IllegalStateException("The app's theme 0x${Integer.toHexString(known)} isn't one of its own styles")
        }
        val type = known and -0x10000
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
        freeStyle = type or (last + 1)
        return freeStyle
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

    private companion object {
        const val GAP_CHECK = 64
    }
}
