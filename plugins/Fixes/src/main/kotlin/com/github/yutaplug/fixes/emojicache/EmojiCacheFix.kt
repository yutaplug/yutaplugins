package com.github.yutaplug.fixes.emojicache

import android.content.Context
import com.aliucord.Utils
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixAction
import com.github.yutaplug.fixes.FixChoice
import java.io.File
import b.f.b.b.d as DiskCache
import b.f.j.c.f as ImageCache
import b.f.j.e.m as ImagePipelines

/**
 * Keeps custom emojis on the phone. Discord saves the images it downloads in two folders of 40 MB, one for animated
 * ones and one for the rest, which emojis share with every picture and avatar: those soon push them out, and Android
 * empties both when storage runs low. Emojis get a place of their own ([EmojiStore]) in front of each of the two.
 * That's one object swapped in each, asked on Discord's own background thread only for images that aren't in memory,
 * so nothing is added to drawing emojis.
 */
internal class EmojiCacheFix :
    Fix(
        "EmojiCache",
        "Emoji cache",
        "Keeps the custom emojis you see on your phone, so they show right away next time instead of downloading " +
            "again. Its size can be changed in its options.",
    ) {
    private val sizeChoice = FixChoice(
        "emojiCacheMaxMb",
        "Cache size",
        "The most space the cache uses. When it's full, the emojis you haven't seen for longest are removed first. " +
            "With Unlimited, none are ever removed.",
        listOf(
            "50 MB" to "50",
            "100 MB" to "100",
            "250 MB" to "250",
            "500 MB" to "500",
            "1 GB" to "1024",
            "Unlimited" to NO_LIMIT,
        ),
        "100",
    )

    override val fixChoices get() = listOf(sizeChoice)

    override val fixActions
        get() = listOf(
            FixAction("Clear cache", "Deletes every cached emoji. They download again when you see them.") { context ->
                Utils.threadPool.execute {
                    var freed = 0L
                    // Only the files: the folders are in use.
                    File(context.filesDir, FOLDER).walkBottomUp().forEach { file ->
                        val size = file.length()
                        if (file.isFile && file.delete()) freed += size
                    }
                    Utils.mainThread.post { Utils.showToast("Cleared ${freed / (1024 * 1024)} MB of emojis") }
                }
            },
        )

    /** Which disk cache an [ImageCache] uses: a final field, so it's changed by reflection. */
    private val diskField by lazy { ImageCache::class.java.getDeclaredField("a").apply { isAccessible = true } }

    override fun start(context: Context) {
        val pipelines = ImagePipelines.a ?: throw IllegalStateException("Discord's image loader isn't ready")
        val folder = File(context.applicationContext.filesDir, FOLDER)
        val size = choiceOf(sizeChoice)
        // Half for each.
        val limit = if (size == NO_LIMIT) EmojiStore.UNLIMITED else (size.toLongOrNull() ?: 100L) * 1024 * 1024 / 2
        putInFront(pipelines.f(), folder, "animated", limit, context)
        putInFront(pipelines.i(), folder, "static", limit, context)
    }

    private fun putInFront(cache: ImageCache, folder: File, name: String, limit: Long, context: Context) {
        val own = withoutStore(diskField.get(cache) as DiskCache)
        diskField.set(cache, EmojiStore.create(context.applicationContext, folder, name, limit, own))
    }

    override fun stop(context: Context) {
        val pipelines = ImagePipelines.a ?: return
        for (cache in arrayOf(pipelines.f(), pipelines.i())) {
            diskField.set(cache, withoutStore(diskField.get(cache) as DiskCache))
        }
    }

    private fun withoutStore(cache: DiskCache): DiskCache = if (cache is EmojiStore) cache.discord else cache

    private companion object {
        /** In the app's files, not its cache folder, which Android empties by itself. */
        const val FOLDER = "fixes_emoji_cache"

        /** What's saved for the size "Unlimited". */
        const val NO_LIMIT = "unlimited"
    }
}
