package com.github.yutaplug.fixes.activities

import org.json.JSONObject

/**
 * Reads the avatar decoration Aliucord's installer adds to users and members (`avatarDecorationData`, an object with
 * `asset` and `skuId`), which isn't in the jar Fixes is built against, so it's read by reflection.
 */
internal object AvatarDecorations {
    /** The decoration's data object, or null when [owner] has none. */
    private fun data(owner: Any): Any? = read(owner, "getAvatarDecorationData", "avatarDecorationData")

    /** The decoration's asset hash, or null when there's none. */
    fun asset(owner: Any?): String? = owner?.let { data(it) }?.let { read(it, "getAsset", "asset") as? String }

    /**
     * The decoration as the Embedded App SDK reads one, or JSON null. The SDK's schema names the SKU `skuId`, the
     * API `sku_id`, so both are sent.
     */
    fun json(owner: Any): Any {
        val data = data(owner) ?: return JSONObject.NULL
        val asset = read(data, "getAsset", "asset") as? String ?: return JSONObject.NULL
        val out = JSONObject().put("asset", asset)
        read(data, "getSkuId", "skuId")?.toString()?.let { out.put("skuId", it).put("sku_id", it) }
        return out
    }

    /** The decoration's still image, [size] pixels across (the CDN's sizes are powers of two). */
    fun imageUrl(asset: String, size: Int): String =
        "https://cdn.discordapp.com/avatar-decoration-presets/$asset.png?size=$size&passthrough=false"

    private fun read(target: Any, getter: String, field: String): Any? = try {
        target.javaClass.getMethod(getter).invoke(target)
    } catch (_: Throwable) {
        try {
            target.javaClass.getDeclaredField(field).apply { isAccessible = true }.get(target)
        } catch (_: Throwable) {
            null
        }
    }
}
