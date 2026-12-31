package com.github.yutaplug.fixes.fakenitro

import android.content.Context
import android.net.Uri
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.api.channel.Channel
import com.discord.api.permission.Permission
import com.discord.api.premium.PremiumTier
import com.discord.api.sticker.Sticker
import com.discord.api.sticker.StickerFormatType
import com.discord.api.sticker.StickerPartial
import com.discord.api.sticker.StickerType
import com.discord.models.user.User
import com.discord.stores.StoreStickers
import com.discord.stores.StoreStream
import com.discord.utilities.permissions.PermissionUtils
import com.discord.utilities.premium.PremiumUtils
import com.discord.utilities.premium.PremiumUtilsKt
import com.discord.utilities.rest.SendUtils
import com.discord.utilities.stickers.StickerUtils
import com.discord.utilities.user.UserUtils
import com.discord.widgets.chat.MessageManager
import com.discord.widgets.chat.input.sticker.StickerPickerViewModel
import com.github.yutaplug.fixes.ChatRows
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixChoice
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.slowmodequeue.QueueingNow
import com.lytefast.flexinput.model.Attachment
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import java.io.File
import java.lang.reflect.Method

/**
 * Stickers that need Nitro can be picked, and are sent as a link to their picture. Discord's own don't need it anymore,
 * though 126.21 thinks so, and are sent as themselves ([isFree]). Only ones from packs Discord no longer lists aren't:
 * most of those are Lottie, drawings made of instructions that Discord has no picture of, so they're drawn on the phone
 * and sent as a GIF file ([StickerGifs]).
 */
internal class FakeStickersFix :
    Fix(
        "FakeStickers",
        "Fake stickers",
        "Use stickers from other servers without Nitro, and ones that are locked because their server lost boosts. " +
            "They're sent as a link to the sticker's picture. With this on, such links are shown as normal stickers, " +
            "and people without it see a picture if you can embed links in the channel. Discord's own stickers are " +
            "free, so they're sent as normal stickers. Old ones it no longer offers can be sent as a GIF file.",
        warning = "Getting around Nitro is against Discord's terms.",
    ) {
    private val size = FixChoice(
        "fakeStickerSize",
        "Size",
        "How big the picture is for people who don't have this option or a mod like it, and how big GIF files are " +
            "for everyone. You see a sticker sent as a link as a normal one, unless \"Show as pictures\" is on. " +
            "Bigger animated ones take longer to load.",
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

    private val pictures = FixOption(
        "fakeStickerAsPictures",
        "Show as pictures",
        "Shows fake stickers, yours and other people's, like people without this option see them: as the picture or " +
            "GIF of a link, instead of as a normal sticker.",
        false,
    )

    override val fixChoices get() = listOf(size)

    override val fixOptions get() = listOf(pictures)

    // Read for each sticker that's sent.
    override fun onChoiceChanged(choice: FixChoice) {}

    override fun onOptionChanged(option: FixOption) {
        if (!started) return
        rows.asSent = isOptionOn(pictures)
        ChatRows.rebuild()
    }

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
                    val locked = stickers.filter { it is Sticker && needsLink(it, me, channel, permissions) }
                    if (locked.isEmpty()) return
                    val links = locked.filter { hasPicture(it as Sticker) }
                    val drawn = locked.filter { it !in links }.map { it as Sticker }
                    if (drawn.isNotEmpty() && !Sending.may(Permission.ATTACH_FILES, channel?.i() ?: 0L, channelId)) {
                        Utils.showToast("This sticker is sent as a GIF, and you can't send files in this channel")
                        call.result = false
                        return
                    }
                    val text = StringBuilder((call.args[0] as String?)?.trim() ?: "")
                    for (sticker in links) {
                        if (text.isNotEmpty()) text.append('\n')
                        text.append(linkOf(sticker as Sticker))
                    }
                    call.args[0] = text.toString()
                    call.args[4] = stickers.filter { it !in links }
                    if (drawn.isNotEmpty()) sendDrawn(call, drawn, channelId)
                }
            },
        )
        rows.asSent = isOptionOn(pictures)
        rows.start(patcher)
    }

    /**
     * Adds the GIFs of [drawn] to the message's files. When one has to be made first, which takes a moment, the message
     * is sent again once it's there.
     */
    private fun sendDrawn(call: XC_MethodHook.MethodHookParam, drawn: List<Sticker>, channelId: Long) {
        // One that's refused now keeps its text in the chat box, so Discord gets to refuse it before anything is made.
        if (isRefused(call)) return
        val args = call.args.clone()
        args[3] = channelId
        args[4] = (args[4] as List<*>).filter { it !in drawn }
        val pixels = pixels()
        val kept = drawn.map { StickerGifs.kept(it, pixels) }
        if (!kept.contains(null)) {
            call.args[4] = args[4]
            call.args[2] = withFiles(call.args[2] as MessageManager.AttachmentsRequest?, drawn, kept.filterNotNull())
            return
        }
        val manager = call.thisObject
        val send = call.method as Method
        call.result = true
        Utils.showToast("Making a GIF of the sticker…")
        Utils.threadPool.execute {
            val files = try {
                drawn.map { StickerGifs.make(it, pixels) }
            } catch (e: Throwable) {
                logger.error("Couldn't make a GIF of a sticker", e)
                null
            }
            Utils.mainThread.post {
                try {
                    if (files == null) {
                        Utils.showToast("Couldn't make a GIF of the sticker")
                        // What was sent with it still goes.
                        val others = (args[2] as MessageManager.AttachmentsRequest?)?.attachments
                        if ((args[0] as String).isEmpty() && others.isNullOrEmpty() && (args[4] as List<*>).isEmpty()) return@post
                    } else {
                        args[2] = withFiles(args[2] as MessageManager.AttachmentsRequest?, drawn, files)
                    }
                    send.invoke(manager, *args)
                } catch (e: Throwable) {
                    logger.error("Couldn't send a sticker's GIF", e)
                }
            }
        }
    }

    /** Whether Discord won't send this message, as it's too long or has a file that's too large. */
    private fun isRefused(call: XC_MethodHook.MethodHookParam): Boolean {
        // Files can't wait for a slowmode, and the queue says so.
        if (QueueingNow.channelId != 0L) return true
        val most = if (Sending.tier() == PremiumTier.TIER_2) {
            SendUtils.MAX_MESSAGE_CHARACTER_COUNT_PREMIUM
        } else {
            SendUtils.MAX_MESSAGE_CHARACTER_COUNT
        }
        if ((call.args[0] as String).length > most) return true
        val request = call.args[2] ?: return false
        val check = MessageManager::class.java.getDeclaredMethod("validateAttachments", MessageManager.AttachmentsRequest::class.java)
        check.isAccessible = true
        return check.invoke(call.thisObject, request) is MessageManager.AttachmentValidationResult.FilesTooLarge
    }

    private fun withFiles(
        request: MessageManager.AttachmentsRequest?,
        stickers: List<Sticker>,
        files: List<File>,
    ): MessageManager.AttachmentsRequest {
        val all = ArrayList<Attachment<*>>(request?.attachments ?: emptyList())
        var megabytes = request?.currentFileSizeMB ?: 0f
        var at = 0
        while (at < files.size) {
            val name = stickers[at].h().filter { it.isLetterOrDigit() || it == '-' || it == '_' }
            all.add(Attachment<Any?>(stickers[at].id, Uri.fromFile(files[at]), (if (name.isEmpty()) "sticker" else name) + ".gif", null, false))
            megabytes += files[at].length() / 1048576f
            at++
        }
        val most = request?.maxFileSizeMB ?: PremiumUtils.INSTANCE.getMaxFileSizeMB(StoreStream.getUsers().me)
        return MessageManager.AttachmentsRequest(megabytes, most, all)
    }

    private fun pixels() = choiceOf(size).toIntOrNull() ?: MediaLinks.STICKER_SIZE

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
                // Discord's own can always be sent, one way or the other.
                if (sticker.k() != StickerType.STANDARD &&
                    !needsLink(sticker, call.args[1] as User, call.args[2] as Channel?, call.args[3] as Long?)
                ) {
                    return@Hook
                }
                call.result = StickerUtils.StickerSendability.SENDABLE
            },
        )
    }

    /**
     * Whether Discord's servers would refuse the real sticker. One that's locked because its server lost boosts is
     * refused for everyone, also with Nitro and in its own server, but its picture is still there.
     */
    private fun needsLink(sticker: Sticker, me: User, channel: Channel?, permissions: Long?): Boolean {
        val tier = me.premiumTier
        val nitro = tier != null && PremiumUtilsKt.grantsAccessToPremiumStickers(tier)
        if (sticker.k() == StickerType.STANDARD) return !nitro && !isFree(sticker)
        if (sticker.k() != StickerType.GUILD) return false
        if (sticker.e() == false) return true
        val server = channel?.i() ?: 0L
        if (server != 0L && sticker.g() == server) return false
        return !nitro || (server != 0L && !PermissionUtils.can(Permission.USE_EXTERNAL_STICKERS, permissions))
    }

    /** Whether one of Discord's own stickers is in a pack it still lists: its web client lets everyone send those. */
    private fun isFree(sticker: Sticker): Boolean {
        val pack = sticker.i() ?: return false
        return ownStickers.enabledStickerPacks.any { it.id == pack }
    }

    private val ownStickers by lazy {
        val stores = StoreStream::class.java.getField("Companion").get(null)!!
        stores.javaClass.getMethod("getStickers").invoke(stores) as StoreStickers
    }

    /** Not a Lottie one: Discord only has the instructions it's drawn from. */
    private fun hasPicture(sticker: Sticker) = sticker.a() != StickerFormatType.LOTTIE

    private fun linkOf(sticker: Sticker): String {
        val kind = when {
            // Aliucord gives GIF stickers, which 126.21 doesn't know, the PNG type and this extension.
            sticker.b() == ".gif" -> MediaLinks.Kind.GIF
            sticker.a() == StickerFormatType.APNG -> MediaLinks.Kind.ANIMATED
            else -> MediaLinks.Kind.STILL
        }
        return MediaLinks.stickerLink(sticker.id, kind, sticker.h(), pixels())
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
