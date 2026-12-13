package com.github.yutaplug.fixes.newthemes

import android.annotation.TargetApi
import android.content.Context
import android.content.res.Resources
import android.content.res.loader.ResourcesLoader
import android.content.res.loader.ResourcesProvider
import android.os.ParcelFileDescriptor
import com.aliucord.Logger
import java.io.File

/**
 * Recolors Discord with Android 11's resource loaders: no hooks on color lookups, which run all the time. The look's
 * table ([LookTables.build]) is loaded through one loader, and changing the look swaps the table under it, so every
 * screen it was added to follows.
 *
 * Only built on Android 11 and later; nothing here may run before that.
 */
@TargetApi(30)
internal class LookLoader(private val logger: Logger) : LookTable {
    private val loader = ResourcesLoader()
    private var provider: ResourcesProvider? = null
    private var file: File? = null

    override val swaps: Boolean get() = true

    override var styleId = 0
        private set

    override var key: String? = null
        private set

    override fun use(context: Context, look: Look?) {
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
            val style = LookTables.freeStyleId(context.resources)
            val table = LookTables.build(look, style, 0, logger)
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

    /** Adds the loader to [resources]; Android ignores one that is already there. */
    override fun attach(resources: Resources) {
        resources.addLoaders(loader)
    }

    override fun detach(resources: Resources) {
        resources.removeLoaders(loader)
    }

    /** Takes the table away and deletes its file; the loader stays on resources it was added to, empty. */
    override fun clear(context: Context) {
        use(context, null)
        File(context.cacheDir, "fixes-looks").listFiles()?.forEach { it.delete() }
    }
}
