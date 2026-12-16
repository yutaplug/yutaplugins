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
        DiskLimits(config.f, config.e, config.d),
        config.i,
        config.h,
        config.j,
        Utils.threadPool,
        false,
    ) {
    /** Reads an image, or null when it isn't there. */
    override fun b(key: CacheKey): StoredImage? = if (isEmoji(key)) super.b(key) else discord.b(key)

    /** Saves an image. */
    override fun d(key: CacheKey, writer: ImageWriter): StoredImage? =
        if (isEmoji(key)) super.d(key, writer) else discord.d(key, writer)

    /** Removes an image. */
    override fun f(key: CacheKey) = if (isEmoji(key)) super.f(key) else discord.f(key)

    /** Keys are the image's address (`ModelEmojiCustom.emojiUriFormat`: `https://cdn.discordapp.com/emojis/…`). */
    private fun isEmoji(key: CacheKey): Boolean = key.b().contains("/emojis/")

    companion object {
        fun create(context: Context, folder: File, name: String, limit: Long, discord: DiskCache): EmojiStore {
            val options = DiskCacheConfig.b(context, null)
            options.a = name
            options.b = Supplier { folder }
            options.c = limit
            return EmojiStore(DiskCacheConfig(options), discord)
        }
    }
}
