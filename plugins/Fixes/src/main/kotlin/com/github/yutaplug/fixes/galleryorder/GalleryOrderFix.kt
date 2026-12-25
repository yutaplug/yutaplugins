package com.github.yutaplug.fixes.galleryorder

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.database.CursorWrapper
import android.os.Build
import android.provider.MediaStore
import com.aliucord.Utils
import com.aliucord.patcher.InsteadHook
import com.github.yutaplug.fixes.Fix
import java.lang.ref.WeakReference
import b.b.a.d.h as GalleryAdapter

/**
 * The chat box's gallery sorts by the date Android has for each image, which is in seconds. Some apps save theirs in
 * milliseconds (Ancestry does), so their images count as thousands of years newer and stay at the top for good.
 *
 * Discord's own query is made here instead, with the date in it, and those images are put where they belong before
 * the list is shown.
 */
internal class GalleryOrderFix :
    Fix(
        "GalleryOrder",
        "Image order in the gallery",
        "Old images from some apps no longer stay above your newest ones when you pick an image to send.",
    ) {
    override fun start(context: Context) {
        val handler = Class.forName("b.b.a.d.h\$b")
        val newHandler = handler.getDeclaredConstructor(GalleryAdapter::class.java, ContentResolver::class.java)
        val show = handler.getDeclaredMethod("onQueryComplete", Integer.TYPE, Any::class.java, Cursor::class.java)

        // Runs once each time the gallery is opened or refreshed.
        patcher.patch(
            GalleryAdapter::class.java,
            "b",
            arrayOf(ContentResolver::class.java),
            InsteadHook { param ->
                val gallery = WeakReference(param.thisObject as GalleryAdapter)
                val resolver = param.args[0] as ContentResolver
                Utils.threadPool.execute {
                    val images = try {
                        load(resolver)
                    } catch (e: Throwable) {
                        logger.error("Couldn't load the gallery", e)
                        null
                    } ?: return@execute
                    Utils.mainThread.post {
                        val adapter = gallery.get()
                        if (adapter == null) {
                            images.close()
                        } else {
                            show.invoke(newHandler.newInstance(adapter, resolver), 1, adapter, images)
                        }
                    }
                }
                null
            },
        )
    }

    override fun stop(context: Context) {
        patcher.unpatchAll()
    }

    /** What Discord asks Android for, in the right order. */
    private fun load(resolver: ContentResolver): Cursor? {
        val videos = Build.VERSION.SDK_INT >= 29
        val columns = arrayListOf("_id", "_data", "_display_name", "media_type", "date_added")
        if (videos) columns.add("duration")
        val images = resolver.query(
            MediaStore.Files.getContentUri("external"),
            columns.toTypedArray(),
            if (videos) "media_type = 1 OR media_type = 3" else "media_type = 1",
            null,
            "date_added DESC",
        ) ?: return null
        try {
            val date = images.getColumnIndexOrThrow("date_added")
            val order = RowOrder.of(images.count) { row -> if (images.moveToPosition(row)) images.getLong(date) else 0 }
            return if (order == null) images else OrderedRows(images, order)
        } catch (e: Throwable) {
            images.close()
            throw e
        }
    }
}

/** [images] in another [order], for the methods the gallery's adapter uses. */
private class OrderedRows(images: Cursor, private val order: RowOrder) : CursorWrapper(images) {
    override fun moveToPosition(position: Int): Boolean =
        position >= 0 && position < count && super.moveToPosition(order.row(position))
}
