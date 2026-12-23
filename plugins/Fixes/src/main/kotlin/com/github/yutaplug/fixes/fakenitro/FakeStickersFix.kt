package com.github.yutaplug.fixes.fakenitro

import android.content.Context
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.api.channel.Channel
import com.discord.api.permission.Permission
import com.discord.api.sticker.Sticker
import com.discord.api.sticker.StickerFormatType
import com.discord.api.sticker.StickerPartial
import com.discord.api.sticker.StickerType
import com.discord.models.user.User
import com.discord.stores.StoreStream
import com.discord.utilities.permissions.PermissionUtils
import com.discord.utilities.premium.PremiumUtilsKt
import com.discord.utilities.stickers.StickerUtils
import com.discord.utilities.user.UserUtils
import com.discord.widgets.chat.input.sticker.StickerPickerViewModel
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixChoice
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge

/**
 * Stickers that need Nitro can be picked, and are sent as a link to their picture. Lottie ones stay locked: they're
 * drawings made of instructions, and Discord has no picture of them.
 */
internal class FakeStickersFix :
    Fix(
        "FakeStickers",
        "Fake stickers",
        "Use stickers from other servers, and some of Discord's own, without Nitro. They're sent as a link to the " +
            "sticker's picture. With this on, such links are shown as normal stickers, and people without it see a " +
            "picture if you can embed links in the channel. Most of Discord's own stickers have no picture and stay locked.",
        warning = "Getting around Nitro is against Discord's terms.",
    ) {
    private val size = FixChoice(
        "fakeStickerSize",
        "Size",
        "How big the picture is for people who don't have this option or a mod like it. You see a normal sticker " +
            "either way. Bigger animated ones take longer to load.",
        listOf(
            "Tiny (64 pixels)" to "64",
            "Small (96 pixels)" to "96",
            "Medium (128 pixels)" to "128",
            "Normal (160 pixels)" to "160",
            "Large (240 pixels)" to "240",
            "Largest (320 pixels)" to "320",
        ),
        MediaLinks.STICKER_SIZE.toString(),
    )

    override val fixChoices get() = listOf(size)

    // Read for each sticker that's sent.
    override fun onChoiceChanged(choice: FixChoice) {}

    private val rows by lazy {
        LinkRows("/stickers/", logger) { message ->
            val found = ArrayList<MediaLinks.FoundSticker>()
            val text = MediaLinks.takeStickers(message.content, found)
            if (text == null) null else LinkRows.copy(message, text, found.map { "/stickers/${it.id}." }, found.map { partial(it) })
        }
    }

    /** The thread that's making the sticker picker's lists now. */
    @Volatile private var listing: Thread? = null

    override fun start(context: Context) {
        patchPicker()
        patcher.patch(
            Sending.send,
            // After Paste stickers, which may keep the sticker for the next message.
            object : XC_MethodHook(PRIORITY_HIGHEST - 1) {
                override fun beforeHookedMethod(call: MethodHookParam) {
                    val stickers = call.args[4] as? List<*> ?: return
                    if (stickers.isEmpty()) return
                    val channelId = call.args[3] as Long? ?: StoreStream.getChannelsSelected().id
                    val channel = StoreStream.getChannels().getChannel(channelId)
                    val permissions = StoreStream.getPermissions().permissionsByChannel[channelId]
                    val me = StoreStream.getUsers().me
                    val links = stickers.filter { it is Sticker && hasPicture(it) && needsLink(it, me, channel, permissions) }
                    if (links.isEmpty()) return
                    val text = StringBuilder((call.args[0] as String?)?.trim() ?: "")
                    for (sticker in links) {
                        if (text.isNotEmpty()) text.append('\n')
                        text.append(linkOf(sticker as Sticker))
                    }
                    call.args[0] = text.toString()
                    call.args[4] = stickers.filter { it !in links }
                }
            },
        )
        rows.start(patcher)
    }

    override fun stop(context: Context) {
        rows.stop()
        listing = null
    }

    /**
     * Without Nitro the picker leaves out Discord's own packs, and without the permission other servers' stickers. While
     * it makes its lists both count as given, and what can really be sent is worked out for each sticker below.
     */
    private fun patchPicker() {
        val picker = StickerPickerViewModel::class.java
        val list = picker.declaredMethods.first { it.name == "handleStoreStateForPage" }
        patcher.patch(
            list,
            object : XC_MethodHook(PRIORITY_HIGHEST) {
                override fun beforeHookedMethod(call: MethodHookParam) {
                    listing = Thread.currentThread()
                }

                override fun afterHookedMethod(call: MethodHookParam) {
                    listing = null
                }
            },
        )
        val given = PreHook { call -> if (listing === Thread.currentThread()) call.result = true }
        patcher.patch(UserUtils::class.java.getDeclaredMethod("getCanUsePremiumStickers", User::class.java), given)
        patcher.patch(
            StickerPickerViewModel.StoreState.Loaded::class.java
                .getDeclaredMethod("canUseExternalStickersInCurrentChannel", Long::class.javaPrimitiveType),
            given,
        )
        // Both are short enough for ART to compile them into these, which would skip the hooks.
        for (method in listOf(list, picker.declaredMethods.first { it.name == "createCategoryItems" })) {
            if (!XposedBridge.deoptimizeMethod(method)) logger.warn("Could not run $method interpreted")
        }

        patcher.patch(
            StickerUtils::class.java.getDeclaredMethod(
                "getStickerSendability",
                Sticker::class.java,
                User::class.java,
                Channel::class.java,
                Long::class.javaObjectType,
            ),
            Hook { call ->
                val sticker = call.args[0] as Sticker
                if (!needsLink(sticker, call.args[1] as User, call.args[2] as Channel?, call.args[3] as Long?)) return@Hook
                call.result = if (hasPicture(sticker)) {
                    StickerUtils.StickerSendability.SENDABLE
                } else {
                    StickerUtils.StickerSendability.SENDABLE_WITH_PREMIUM
                }
            },
        )
    }

    /** Whether Discord's servers would refuse the real sticker. Not for one that's locked for everyone (lost boosts). */
    private fun needsLink(sticker: Sticker, me: User, channel: Channel?, permissions: Long?): Boolean {
        val tier = me.premiumTier
        val nitro = tier != null && PremiumUtilsKt.grantsAccessToPremiumStickers(tier)
        if (sticker.k() == StickerType.STANDARD) return !nitro
        if (sticker.k() != StickerType.GUILD || sticker.e() == false) return false
        val server = channel?.i() ?: 0L
        if (server != 0L && sticker.g() == server) return false
        return !nitro || (server != 0L && !PermissionUtils.can(Permission.USE_EXTERNAL_STICKERS, permissions))
    }

    private fun hasPicture(sticker: Sticker) = sticker.a() != StickerFormatType.LOTTIE

    private fun linkOf(sticker: Sticker): String {
        val kind = when {
            // Aliucord gives GIF stickers, which 126.21 doesn't know, the PNG type and this extension.
            sticker.b() == ".gif" -> MediaLinks.Kind.GIF
            sticker.a() == StickerFormatType.APNG -> MediaLinks.Kind.ANIMATED
            else -> MediaLinks.Kind.STILL
        }
        return MediaLinks.stickerLink(sticker.id, kind, sticker.h(), choiceOf(size).toIntOrNull() ?: MediaLinks.STICKER_SIZE)
    }

    private fun partial(found: MediaLinks.FoundSticker): StickerPartial {
        val format = when (found.kind) {
            // The type 126.21 reads a GIF sticker as.
            MediaLinks.Kind.GIF -> StickerFormatType.UNKNOWN
            MediaLinks.Kind.ANIMATED -> StickerFormatType.APNG
            MediaLinks.Kind.STILL -> StickerFormatType.PNG
        }
        return StickerPartial(found.id, format, found.name)
    }
}
