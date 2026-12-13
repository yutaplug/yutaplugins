package com.github.yutaplug.fixes.newthemes

import android.content.Context
import android.content.res.AssetManager
import android.content.res.Resources
import android.os.Build
import com.aliucord.Logger
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * New themes' colors on Android 5 to 10, which have no resource loaders. The look's table goes into a small zip and is
 * added to Discord's AssetManager with its hidden `addAssetPath`, the way split APKs add theirs. Android puts tables of
 * the same package together and, for each resource, takes the entry whose configuration matches best (AOSP's
 * `ResTable::getEntry` on Android 5 to 8, `AssetManager2::FindEntry` on 9 and 10), so the table's entries, made for
 * this Android version only (`-v<sdk>`), win over Discord's default ones. Its new style is found in it too, since a
 * table only needs the entries it has.
 *
 * A path can't be taken out of an AssetManager there, so the look attached first stays until the app restarts: until
 * then [use] only changes a table that isn't attached yet. One per process, since what's attached outlives the fix.
 */
internal object LegacyLookTable : LookTable {
    private val logger = Logger("Fixes/NewThemes")
    private val addAssetPath by lazy { AssetManager::class.java.getMethod("addAssetPath", String::class.java) }

    private var file: File? = null
    private var style = 0

    /** Whether the table is in an AssetManager: from then on it stays as it is. */
    private var attached = false

    override val swaps: Boolean get() = false

    override var key: String? = null
        private set

    override val styleId: Int get() = style

    override fun use(context: Context, look: Look?) {
        if (attached || look == null || look.key == key) return
        val newStyle = LookTables.freeStyleId(context.resources)
        val dir = File(context.cacheDir, DIR).apply { mkdirs() }
        // Tables of earlier runs: none of them is attached in this one.
        if (file == null) dir.listFiles()?.forEach { it.delete() }
        val next = File(dir, "look-${System.nanoTime()}.zip")
        ZipOutputStream(FileOutputStream(next)).use { zip ->
            // Android 5 to 8 only add a path that has a manifest; they don't read it.
            zip.putNextEntry(ZipEntry("AndroidManifest.xml"))
            zip.write(EMPTY_XML)
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("resources.arsc"))
            zip.write(LookTables.build(look, newStyle, Build.VERSION.SDK_INT, logger))
            zip.closeEntry()
        }
        file?.delete()
        file = next
        style = newStyle
        key = look.key
    }

    /** Adds the table to [resources]' AssetManager; Android skips a path that is already in it. */
    override fun attach(resources: Resources) {
        val path = file?.absolutePath ?: return
        val cookie = addAssetPath.invoke(resources.assets, path) as Int
        if (cookie == 0) throw IllegalStateException("Android refused the theme table")
        attached = true
    }

    /** Not possible here: the table stays until the app restarts. */
    override fun detach(resources: Resources) {}

    /** Not possible here either; the next start deletes the file. */
    override fun clear(context: Context) {}

    private const val DIR = "fixes-looks-legacy"

    /** A binary XML document with nothing in it: its chunk header (type 3, header size 8, size 8). */
    private val EMPTY_XML = byteArrayOf(3, 0, 8, 0, 8, 0, 0, 0)
}
