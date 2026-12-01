package com.github.yutaplug.fixes.newemojis

import android.content.Context
import com.aliucord.patcher.Hook
import com.discord.models.domain.Model
import com.discord.models.domain.emoji.ModelEmojiUnicode
import com.discord.stores.StoreEmoji
import com.discord.stores.StoreStream
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixOption
import java.io.InputStreamReader

/**
 * Discord 126.21's emoji list (its `data/emojis.json` and an image per emoji) stops at Emoji 13.0, so newer emojis
 * aren't in the picker, can't be typed as `:name:`, and show as the phone's own font (or a box) in messages.
 *
 * Emoji 13.1 to 17.0 (Fixes' `res/raw/new_emojis.json`, made from Unicode's emoji-test.txt with their snake_case
 * names, as Discord names them) are added to Discord's list at the end of their categories, with skin tones; the
 * skin tones added later to older emojis (`new_emoji_tones.json`, like 🤝's) are attached to Discord's own entries.
 * Emojis without an image of their own load Twemoji's (Discord's emoji art) from jsDelivr.
 */
internal class NewEmojisFix :
    Fix(
        "NewEmojis",
        "Newer emojis",
        "Adds the emojis from Emoji 13.1 to 17.0 (like 🫠 🫶 🥹 🩷) to the emoji picker and messages, with skin tones.",
        // The list is read once when the app starts.
        requiresRestart = true,
    ) {
    override val alsoReplaces get() = listOf("NewEmojis_")

    /** 🥺: 126.21 has its own (older) picture of it; this loads today's, like current Discord. */
    private val newPleading = FixOption(
        "newEmojisNewPleading",
        "Newer 🥺",
        "Shows 🥺 (pleading face) the way current Discord draws it, instead of this version's older picture.",
        true,
    )

    /** 🥹: newer than 126.21, so it always comes from Twemoji; off, from Twemoji 14, the look it first had. */
    private val newHoldingTears = FixOption(
        "newEmojisNewHoldingTears",
        "Newer 🥹",
        "Shows 🥹 (face holding back tears) the way current Discord draws it. Off, it keeps its first, older look.",
        true,
    )

    override val fixOptions get() = listOf(newPleading, newHoldingTears)

    private val store get() = StoreStream.getEmojis()

    override fun start(context: Context) {
        patcher.patch(
            ModelEmojiUnicode::class.java.getDeclaredMethod("getImageUri", String::class.java, Context::class.java),
            Hook { call -> call.result = withTwemoji(call.result as String?, call.args[0] as String?) },
        )
        patcher.patch(
            ModelEmojiUnicode::class.java.getDeclaredMethod(
                "getImageUri",
                java.lang.Boolean.TYPE,
                Integer.TYPE,
                Context::class.java,
            ),
            Hook { call -> call.result = withTwemoji(call.result as String?, (call.thisObject as ModelEmojiUnicode).codePoints) },
        )
        // Messages and reactions get an emoji's image from EmojiNode's lambda, which calls the static getImageUri
        // above. That method is so small that ART can inline it into the lambda, skipping its hook, so newer emojis
        // showed in the picker but were blank in messages. The lambda is called through Function3, which isn't
        // inlined: its bridge invoke(Object, Object, Object) is hooked too.
        try {
            val lambda = Class.forName("com.discord.utilities.textprocessing.node.EmojiNode\$Companion\$from\$1")
            val codePoints = lambda.getDeclaredField("\$codePoints").apply { isAccessible = true }
            patcher.patch(
                lambda.getDeclaredMethod("invoke", Any::class.java, Any::class.java, Any::class.java),
                Hook { call -> call.result = withTwemoji(call.result as String?, codePoints.get(call.thisObject) as String?) },
            )
        } catch (e: Throwable) {
            logger.error("Could not hook message emoji images", e)
        }
        try {
            load(context, withNew = true)
        } catch (e: Throwable) {
            logger.error("Could not add the newer emojis", e)
        }
    }

    override fun stop(context: Context) {
        try {
            load(context, withNew = false)
        } catch (e: Throwable) {
            logger.error("Could not remove the newer emojis", e)
        }
    }

    /** Has Discord's store read its emoji list again, with the newer emojis added when [withNew]. */
    private fun load(context: Context, withNew: Boolean) {
        val type = StoreEmoji::class.java
        val read = type.getDeclaredMethod("loadUnicodeEmojisFromDisk", Context::class.java).apply { isAccessible = true }
        val use = type.getDeclaredMethod("handleLoadedUnicodeEmojis", ModelEmojiUnicode.Bundle::class.java)
            .apply { isAccessible = true }
        val bundle = read.invoke(store, context) as ModelEmojiUnicode.Bundle
        if (withNew) addTo(bundle)
        use.invoke(store, bundle)
    }

    private fun addTo(bundle: ModelEmojiUnicode.Bundle) {
        val lists = bundle.emojis
        val known = HashMap<String, ModelEmojiUnicode>()
        for (list in lists.values) for (emoji in list) known[emoji.surrogates] = emoji

        var added = 0
        for ((category, extras) in ownBundle("new_emojis").emojis) {
            val list = ArrayList(lists[category] ?: emptyList())
            for (emoji in extras) {
                if (known.containsKey(emoji.surrogates)) continue
                list.add(emoji)
                added++
            }
            lists[category] = list
        }

        var toned = 0
        for (extras in ownBundle("new_emoji_tones").emojis.values) {
            for (entry in extras) {
                val own = known[entry.surrogates] ?: continue
                if (own.asDiverse.isNotEmpty()) continue
                val name = own.firstName
                val children = entry.asDiverse.mapIndexed { index, child ->
                    set(child, "names", listOf("${name}_tone${index + 1}", "${name}_${TONE_NAMES[index]}"))
                    child
                }
                set(own, "hasDiversity", true)
                set(own, "diversityChildren", children)
                toned++
            }
        }
        logger.info("Added $added newer emojis and skin tones to $toned emojis")
    }

    /** One of Fixes' raw JSON files, read by Discord's own emoji list reader. */
    private fun ownBundle(name: String): ModelEmojiUnicode.Bundle {
        val res = resources ?: throw IllegalStateException("Fixes' resources aren't loaded")
        val id = res.getIdentifier(name, "raw", "com.github.yutaplug.fixes")
        if (id == 0) throw IllegalStateException("$name is missing")
        return InputStreamReader(res.openRawResource(id), Charsets.UTF_8).use { reader ->
            Model.JsonReader(reader).parse(ModelEmojiUnicode.Bundle())
        }
    }

    private fun set(emoji: ModelEmojiUnicode, field: String, value: Any) {
        ModelEmojiUnicode::class.java.getDeclaredField(field).apply { isAccessible = true }.set(emoji, value)
    }

    /**
     * [uri] when the app has the emoji's image, else Twemoji's. The app's images are named by code points with `_`
     * (`res:///0` when there's none); Twemoji's use `-` and leave out FE0F unless the emoji is a ZWJ sequence.
     */
    private fun withTwemoji(uri: String?, codePoints: String?): String? {
        if (codePoints == null || codePoints.isEmpty()) return uri
        // The two emojis with a choice of look.
        if (codePoints == PLEADING && isOptionOn(newPleading)) return "$TWEMOJI$PLEADING.png"
        if (codePoints == HOLDING_TEARS && !isOptionOn(newHoldingTears)) return "$FIRST_TWEMOJI$HOLDING_TEARS.png"
        if (uri != MISSING) return uri
        val parts = codePoints.split('_')
        val kept = if (parts.contains("200d")) parts else parts.filter { it != "fe0f" }
        return TWEMOJI + kept.joinToString("-") + ".png"
    }

    private companion object {
        const val MISSING = "res:///0"
        const val TWEMOJI = "https://cdn.jsdelivr.net/gh/jdecked/twemoji@17.0.3/assets/72x72/"

        /** Twemoji 14, where 🥹 first came in (its first look). */
        const val FIRST_TWEMOJI = "https://cdn.jsdelivr.net/gh/twitter/twemoji@14.0.2/assets/72x72/"
        const val PLEADING = "1f97a"
        const val HOLDING_TEARS = "1f979"
        val TONE_NAMES = listOf("light_skin_tone", "medium_light_skin_tone", "medium_skin_tone", "medium_dark_skin_tone", "dark_skin_tone")
    }
}
