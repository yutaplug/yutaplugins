package com.github.yutaplug.fixes.emojicache

import android.content.Context
import com.aliucord.Utils
import com.facebook.cache.common.CacheKey
import com.facebook.cache.disk.DiskCacheConfig
import com.facebook.common.internal.Supplier
import java.io.File
import b.f.a.a as StoredImage
import b.f.b.a.g as ImageWriter
import b.f.b.b.d as DiskCache
import b.f.b.b.d.c as DiskLimits
import b.f.b.b.e as DiskFolder

/**
 * A disk cache of Discord's image loader (Fresco's `DiskStorageCache`) that only keeps custom emojis, and passes every
 * other image on to [discord], the one it stands in front of. A subclass, not a wrapper of the interface: Discord's
 * code expects this very class.
 */
internal class EmojiStore private constructor(config: DiskCacheConfig, val discord: DiskCache) :
    DiskCache(
        DiskFolder(config.a, config.c, config.b, config.h),
        config.g,
        // The same limit three times. The second is for low storage, which Fresco takes any free space smaller than the
        // room left in the cache for: with its usual 10 MB there, it deleted nearly everything in a large cache.
        DiskLimits(config.d, config.d, config.d),
        config.i,
        config.h,
        config.j,
        Utils.threadPool,
        false,
    ) {
    /** Where the free space is looked up: the cache's own folder is only made with its first image. */
    private val storage = config.k.filesDir

    init {
        if (config.d == UNLIMITED) {
            // Fresco goes through every file each half hour to add up their sizes, which nothing needs without a limit.
            // So it's told that it already has, in a future that never comes.
            o.a = true
            o.b = 0L
            o.c = 0L
            i = Long.MAX_VALUE
        }
    }

    /** Reads an image, or null when it isn't there. */
    override fun b(key: CacheKey): StoredImage? {
        if (!isEmoji(key)) return discord.b(key)
        return super.b(key) ?: if (isStorageLow()) discord.b(key) else null
    }

    /** Saves an image. While the phone is nearly full, new emojis go where they'd go without this cache. */
    override fun d(key: CacheKey, writer: ImageWriter): StoredImage? =
        if (isEmoji(key) && !isStorageLow()) super.d(key, writer) else discord.d(key, writer)

    /** Removes an image. */
    override fun f(key: CacheKey) {
        if (isEmoji(key)) super.f(key)
        discord.f(key)
    }

    private fun isStorageLow(): Boolean = storage.usableSpace < KEEP_FREE

    /** Keys are the image's address (`ModelEmojiCustom.emojiUriFormat`: `https://cdn.discordapp.com/emojis/…`). */
    private fun isEmoji(key: CacheKey): Boolean = key.b().contains("/emojis/")

    companion object {
        /** A limit that's never reached. */
        const val UNLIMITED = Long.MAX_VALUE

        /** Nothing is added to the cache while the phone has less free space than this. */
        private const val KEEP_FREE = 300L * 1024 * 1024

        fun create(context: Context, folder: File, name: String, limit: Long, discord: DiskCache): EmojiStore {
            val options = DiskCacheConfig.b(context, null)
            options.a = name
            options.b = Supplier { folder }
            options.c = limit
            return EmojiStore(DiskCacheConfig(options), discord)
        }
    }
}
