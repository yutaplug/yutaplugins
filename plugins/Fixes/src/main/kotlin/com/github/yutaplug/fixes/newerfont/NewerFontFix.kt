package com.github.yutaplug.fixes.newerfont

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.AssetManager
import android.content.res.Resources
import android.graphics.Typeface
import android.os.Build
import android.util.LruCache
import android.util.TypedValue
import androidx.core.graphics.TypefaceCompat
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.databinding.WidgetHomeBinding
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapter
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterItemMessage
import com.discord.widgets.home.WidgetHome
import com.discord.widgets.home.WidgetHomeHeaderManager
import com.discord.widgets.home.WidgetHomeModel
import com.github.yutaplug.fixes.ChatRows
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixChoice
import com.github.yutaplug.fixes.FixOption

/**
 * gg sans, newer Discord's font, in place of Whitney.
 *
 * Fonts are asked for with every text that's made, so nothing that runs then is hooked. The hooks are on what makes a
 * font from its file the first time, whose result AndroidX and Android each keep in a cache of their own. That's also
 * why plugins with fonts of their own still win: Themes and ForceSystemFont answer before those caches are looked at,
 * FallbackFont puts its fonts on the text itself, and TextEmoji only changes emojis.
 */
internal class NewerFontFix :
    Fix(
        "NewerFont",
        "Newer font",
        "Shows text in gg sans, newer Discord's font, with bolder names and brighter messages in chat. " +
            "Fonts from the Themes, FallbackFont and ForceSystemFont plugins are used instead of it when you have those.",
        requiresRestart = true,
    ) {
    private val channelName = FixOption(
        "newerFontChannelName",
        "Smaller channel name",
        "Shows the name above a chat in the same font and a little smaller, like Discord 205, so more of it fits.",
        false,
    )

    private val messageLook = FixChoice(
        "newerFontMessages",
        "Message text",
        "Newer is as big as in newer Discord. Classic is Discord 205's \"classic chat text size\", smaller and less bright. " +
            "Unchanged keeps the size from here. Your font scaling still applies on top.",
        MessageLook.values().map { it.label to it.saved },
        MessageLook.NEWER.saved,
    )

    override val fixOptions = listOf(channelName)
    override val fixChoices = listOf(messageLook)

    // Both applied right away, without the restart the font needs.
    override fun onOptionChanged(option: FixOption) {
        channelTitle?.refresh()
    }

    override fun onChoiceChanged(choice: FixChoice) = ChatRows.remake()

    private val fonts by lazy { GgSans(resources, logger) }
    private var channelTitle: ChannelTitle? = null

    /** Up to 1.2.62 there was only a switch for the newer size. Whoever turned it off keeps the size from here. */
    private fun keepOldChoice() {
        if (!settings.exists(OLD_SIZE_SWITCH)) return
        if (!settings.getBool(OLD_SIZE_SWITCH, true) && !settings.exists(messageLook.key)) {
            settings.setString(messageLook.key, MessageLook.UNCHANGED.saved)
        }
        settings.remove(OLD_SIZE_SWITCH)
    }

    /** Whitney's three fonts by their id, and by the path of their file in Discord's APK. */
    private val byId = HashMap<Int, GgSans.Weight>()
    private val byPath = HashMap<String, GgSans.Weight>()

    override fun start(context: Context) {
        val value = TypedValue()
        for (weight in GgSans.Weight.values()) {
            val id = Utils.getResId(weight.replaces, "font")
            if (id == 0) continue
            byId[id] = weight
            context.resources.getValue(id, value, true)
            value.string?.let { byPath[it.toString()] = weight }
        }
        inAndroidX()
        if (Build.VERSION.SDK_INT >= 26) {
            try {
                inAndroid()
            } catch (e: Throwable) {
                // Only for texts made without AndroidX, which keep Whitney then.
                logger.error("Couldn't change the font Android itself loads", e)
            }
        }
        forgetFonts()

        keepOldChoice()
        val chat = ChatText(fonts) { MessageLook.of(choiceOf(messageLook)) }
        ChatText.active = chat
        patcher.patch(
            WidgetChatListAdapterItemMessage::class.java.getDeclaredConstructor(Integer.TYPE, WidgetChatListAdapter::class.java),
            Hook { call ->
                try {
                    chat.dressRow((call.thisObject as WidgetChatListAdapterItemMessage).itemView)
                } catch (e: Throwable) {
                    logger.error("Couldn't change a message's text", e)
                }
            },
        )

        val name = ChannelTitle(fonts) { isOptionOn(channelName) }
        channelTitle = name
        patcher.patch(
            WidgetHomeHeaderManager::class.java.getDeclaredMethod(
                "configure",
                WidgetHome::class.java,
                WidgetHomeModel::class.java,
                WidgetHomeBinding::class.java,
            ),
            Hook { call ->
                try {
                    (call.args[0] as WidgetHome).actionBarTitleLayout?.title?.let(name::dress)
                } catch (e: Throwable) {
                    logger.error("Couldn't change the channel's name", e)
                }
            },
        )
    }

    override fun stop(context: Context) {
        channelTitle?.stop()
        channelTitle = null
        ChatText.active = null
        forgetFonts()
        byId.clear()
        byPath.clear()
    }

    /** What nearly all of Discord's texts use. The implementation differs by Android version. */
    private fun inAndroidX() {
        val maker = TypefaceCompat::class.java.getDeclaredField("sTypefaceCompatImpl").apply { isAccessible = true }.get(null)!!
        patcher.patch(
            maker.javaClass.getMethod(
                "createFromResourcesFontFile",
                Context::class.java,
                Resources::class.java,
                Integer.TYPE,
                String::class.java,
                Integer.TYPE,
            ),
            PreHook { call ->
                val weight = byId[call.args[2] as Int] ?: return@PreHook
                fonts.get(weight)?.let { call.result = it }
            },
        )
    }

    /**
     * Texts made in code and texts with a style of their own get their font from Android. It puts the font in its cache
     * before returning it, so ours has to take that place.
     */
    @SuppressLint("NewApi", "SoonBlockedPrivateApi")
    private fun inAndroid() {
        if (Build.VERSION.SDK_INT >= 29) {
            val path = Typeface.Builder::class.java.getDeclaredField("mPath").apply { isAccessible = true }
            patcher.patch(
                Typeface.Builder::class.java.getDeclaredMethod("build"),
                Hook { call -> call.result = replaced(path.get(call.thisObject) as? String, call.result as? Typeface) },
            )
        } else {
            patcher.patch(
                Typeface::class.java.getDeclaredMethod(
                    "createFromResources",
                    AssetManager::class.java,
                    String::class.java,
                    Integer.TYPE,
                ),
                Hook { call -> call.result = replaced(call.args[1] as? String, call.result as? Typeface) },
            )
        }
    }

    private fun replaced(path: String?, made: Typeface?): Typeface? {
        if (path == null || made == null) return made
        val font = fonts.get(byPath[path] ?: return made) ?: return made
        if (made !== font) {
            androidCache?.let { cache ->
                for ((key, kept) in cache.snapshot()) if (kept === made) cache.put(key, font)
            }
        }
        return font
    }

    @Suppress("UNCHECKED_CAST")
    private val androidCache: LruCache<String, Typeface>? by lazy {
        try {
            Typeface::class.java.getDeclaredField("sDynamicTypefaceCache").apply { isAccessible = true }.get(null)
                as? LruCache<String, Typeface>
        } catch (e: Throwable) {
            logger.warn("Android's font cache can't be reached: ${e.message}")
            null
        }
    }

    /** So the fonts loaded before the fix was turned on or off are loaded again. */
    private fun forgetFonts() {
        TypefaceCompat.clearCache()
        if (Build.VERSION.SDK_INT < 26) return
        val cache = androidCache ?: return
        for (key in cache.snapshot().keys) if (byPath.keys.any { key.contains(it) }) cache.remove(key)
    }

    private companion object {
        const val OLD_SIZE_SWITCH = "newerFontTextSize"
    }
}
