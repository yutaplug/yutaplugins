package com.github.yutaplug.fixes.settings

import android.content.Context
import android.content.SharedPreferences
import com.aliucord.Logger
import com.aliucord.patcher.InsteadHook
import com.aliucord.patcher.PreHook
import com.aliucord.utils.ReflectUtils
import com.discord.app.AppActivity
import com.discord.stores.StoreStream
import com.discord.stores.StoreUserSettings
import com.discord.utilities.persister.Persister
import com.github.yutaplug.fixes.FixPatcher
import java.lang.reflect.Method

/**
 * The options in Text & Images and Accessibility that Discord 126.21 syncs with the account through its old
 * settings API, which doesn't carry them anymore: every start (and every settings update) reset them to what
 * that API sends back, and "Automatically play GIFs" was read from a different place than where it was saved,
 * so it never changed. Each choice you make is kept on the phone instead and wins over what the account sends.
 */
internal class MediaChoices(private val patcher: FixPatcher, private val logger: Logger) {
    /**
     * One option: its key in the saved choices, Discord's setter for it, and the Persister that holds it (when
     * Discord keeps it in one instead of its preferences).
     */
    private class Choice(val key: String, setter: String, val persister: String?, isInt: Boolean = false) {
        val method: Method = StoreUserSettings::class.java.getDeclaredMethod(
            setter,
            AppActivity::class.java,
            if (isInt) Integer.TYPE else java.lang.Boolean.TYPE,
        )
    }

    private lateinit var saved: SharedPreferences

    fun start(context: Context) {
        // The file name of the plugin this replaced, so choices made with it are kept.
        saved = context.getSharedPreferences("MediaSettingsFix", Context.MODE_PRIVATE)
        val choices = listOf(
            Choice("animated_emoji", "setIsAnimatedEmojisEnabled", "allowAnimatedEmojisPublisher"),
            Choice("sticker_animation", "setStickerAnimationSettings", "stickerAnimationSettingsPublisher", isInt = true),
            Choice("inline_attachments", "setIsAttachmentMediaInline", null),
            Choice("inline_embed_media", "setIsEmbedMediaInlined", null),
            Choice("render_embeds", "setIsRenderEmbedsEnabled", null),
        )
        for (choice in choices) patchChoice(choice)
        patchAutoplayGifs()

        val userSettings = StoreStream.getUserSettings()
        for (choice in choices) {
            // Only choices made since, so until then the account's own value is still used.
            if (saved.contains(choice.key)) choice.method.invoke(userSettings, null, read(choice))
        }
        if (saved.contains(AUTOPLAY_KEY)) savedSetting<Boolean>(userSettings, AUTOPLAY_FIELD).set(saved.getBoolean(AUTOPLAY_KEY, true), true)
    }

    private fun patchChoice(choice: Choice) {
        patcher.patch(
            choice.method,
            PreHook { call ->
                if (call.args[0] != null) {
                    // From the settings screen (it passes its activity): your choice.
                    write(choice, call.args[1])
                } else if (saved.contains(choice.key)) {
                    // From the account's settings: your choice wins.
                    call.args[1] = read(choice)
                }
                val persister = choice.persister
                if (persister != null) {
                    // Saved right away, and not sent to the old settings API.
                    savedSetting<Any>(call.thisObject as StoreUserSettings, persister).set(call.args[1], true)
                    call.result = null
                } else {
                    // Discord saves it in its preferences; without an activity it isn't sent to the old API.
                    call.args[0] = null
                }
            },
        )
    }

    private fun patchAutoplayGifs() {
        patcher.patch(
            StoreUserSettings::class.java.getDeclaredMethod("getIsAutoPlayGifsEnabled"),
            InsteadHook { call -> savedSetting<Boolean>(call.thisObject as StoreUserSettings, AUTOPLAY_FIELD).get() },
        )
        patcher.patch(
            StoreUserSettings::class.java.getDeclaredMethod("setIsAutoPlayGifsEnabled", java.lang.Boolean.TYPE),
            InsteadHook { call ->
                val on = call.args[0] as Boolean
                if (!saved.edit().putBoolean(AUTOPLAY_KEY, on).commit()) logger.warn("Could not save $AUTOPLAY_KEY")
                // Returns the previous value, like Discord's own.
                savedSetting<Boolean>(call.thisObject as StoreUserSettings, AUTOPLAY_FIELD).set(on, true)
            },
        )
    }

    private fun read(choice: Choice): Any =
        if (choice.method.parameterTypes[1] == Integer.TYPE) saved.getInt(choice.key, 0) else saved.getBoolean(choice.key, true)

    private fun write(choice: Choice, value: Any?) {
        val editor = saved.edit()
        when (value) {
            is Int -> editor.putInt(choice.key, value)
            is Boolean -> editor.putBoolean(choice.key, value)
            else -> return
        }
        if (!editor.commit()) logger.warn("Could not save ${choice.key}")
    }

    /** One of the store's saved settings, by its field name. */
    @Suppress("UNCHECKED_CAST")
    private fun <T> savedSetting(owner: StoreUserSettings, name: String): Persister<T> {
        val found = ReflectUtils.getField(owner, name)
        return found as Persister<T>
    }

    private companion object {
        const val AUTOPLAY_KEY = "autoplay_gifs"
        const val AUTOPLAY_FIELD = "autoPlayGifsPublisher"
    }
}
