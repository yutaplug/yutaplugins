package com.github.yutaplug.fixes.datasaver

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.view.View
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.api.message.embed.EmbedType
import com.discord.api.message.embed.MessageEmbed
import com.discord.embed.RenderableEmbedMedia
import com.discord.utilities.embed.EmbedResourceUtils
import com.discord.widgets.chat.input.gifpicker.GifAdapterItem
import com.discord.widgets.chat.input.gifpicker.GifViewHolder
import com.discord.widgets.chat.list.InlineMediaView
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterItemEmbed
import com.discord.widgets.chat.list.adapter.WidgetChatListItem
import com.discord.widgets.chat.list.entries.ChatListEntry
import com.discord.stores.StoreStream
import com.discord.widgets.media.WidgetMedia
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixChoice
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.MobileData
import com.github.yutaplug.fixes.OpenActivities
import b.f.j.p.a0 as PictureDownloads

/** What's held back right now, for the hooks and for Fixes' own downloads. */
internal object DataSaver {
    @Volatile var fix: DataSaverFix? = null

    /** Whether the picture at [url] may not be downloaded now. What's already on the phone isn't asked about. */
    fun holds(url: String?): Boolean {
        val fix = fix ?: return false
        return url != null && fix.holds(Uri.parse(url))
    }
}

/**
 * Pictures are held back where Discord's image loader opens a connection for one (`HttpUrlConnectionNetworkFetcher`,
 * `b.f.j.p.a0`), on its own background threads. That's only reached by a picture that's neither in memory nor on the
 * phone, so nothing is added to drawing pictures, and cached ones still show. The loader takes it for a failed
 * download. Opening a picture in Discord's viewer lets it through from then on, by its path, as each place asks for a
 * size of its own.
 *
 * The gateway connection isn't touched: Discord sends servers and DMs over the same one, and leaving servers out needs
 * intents, which Discord's app never sends.
 */
internal class DataSaverFix :
    Fix(
        "DataSaver",
        "Data saver",
        "Uses less mobile data: pictures in servers only load when you tap them, and servers' chats only when you open " +
            "them. DMs load as usual, except for profile pictures. What's already on your phone still shows. Discord " +
            "still sends the list of your servers and their new messages, which can't be turned off.",
    ) {
    private val whenChoice = FixChoice(
        "dataSaverWhen",
        "Save data",
        "On Wi-Fi, pictures that were held back load the next time they come on screen.",
        listOf("On mobile data" to MOBILE, "Always" to ALWAYS),
        MOBILE,
    )
    private val startInDms = FixOption(
        "dataSaverDms",
        "Start in your DMs",
        "The app opens on your DMs instead of the last server, so that server's chat isn't loaded. Not when you open it " +
            "from a notification or link.",
        true,
        header = "Servers' chats",
    )
    private val waitForList = FixOption(
        "dataSaverChats",
        "Only load the chat you pick",
        "Tapping a server doesn't load a chat until you pick a channel or close the channel list.",
        true,
    )
    private val chat = FixOption(
        "dataSaverMedia",
        "Images, videos and GIFs in chat",
        "Tap one to load it. GIFs don't play by themselves.",
        true,
        header = "Hold back pictures",
    )
    private val dms = FixOption(
        "dataSaverDmMedia",
        "In DMs too",
        "Also holds back the images, videos and GIFs people send you in DMs.",
        false,
    )
    private val avatars = FixOption("dataSaverAvatars", "Profile pictures", "Also the icons of group DMs.", true)
    private val icons = FixOption("dataSaverIcons", "Server icons", "Servers whose icon isn't on your phone yet have none.", true)
    private val expressions = FixOption(
        "dataSaverEmojis",
        "Emojis and stickers",
        "Those that aren't on your phone yet are left blank, also in the pickers.",
        false,
    )
    private val others = FixOption(
        "dataSaverOthers",
        "Banners, decorations and the rest",
        "Also profile effects, role icons, badges and app icons.",
        true,
    )

    override val fixOptions get() = listOf(startInDms, waitForList, chat, dms, avatars, icons, expressions, others)
    override val fixChoices get() = listOf(whenChoice)

    /** The options, read on background threads. */
    private class Picked(
        val always: Boolean,
        val waitForList: Boolean,
        val chat: Boolean,
        val dms: Boolean,
        val avatars: Boolean,
        val icons: Boolean,
        val expressions: Boolean,
        val others: Boolean,
    )

    @Volatile private lateinit var picked: Picked

    @Volatile private var onMobile = false

    @Volatile private var checkedAt = 0L

    /** The paths of pictures that were opened, the last [MAX_OPENED]. */
    private val opened = object : LinkedHashMap<String, Boolean>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?) = size > MAX_OPENED
    }

    private val chats by lazy { HeldChats(logger) { picked.waitForList && isSaving() } }

    override fun start(context: Context) {
        readOptions()
        checkedAt = 0L
        DataSaver.fix = this
        patcher.patch(
            PictureDownloads::class.java.getDeclaredMethod("a", Uri::class.java, Integer.TYPE),
            PreHook { call -> if (holds(call.args[0] as? Uri)) call.throwable = PictureHeld },
        )
        followOpened()
        holdChatMedia()
        chats.start(patcher)
        // Only when the app starts, not when this is turned on: nothing was in front before.
        if (!OpenActivities.hasResumed && isOptionOn(startInDms) && isSaving() && openedFromIcon()) {
            StoreStream.getGuildSelected().set(0L)
        }
    }

    override fun stop(context: Context) {
        DataSaver.fix = null
        chats.stop()
        synchronized(opened) { opened.clear() }
    }

    override fun onOptionChanged(option: FixOption) = changed()

    override fun onChoiceChanged(choice: FixChoice) = changed()

    private fun changed() {
        readOptions()
        if (started) chats.release()
    }

    private fun readOptions() {
        picked = Picked(
            choiceOf(whenChoice) == ALWAYS,
            isOptionOn(waitForList),
            isOptionOn(chat),
            isOptionOn(dms),
            isOptionOn(avatars),
            isOptionOn(icons),
            isOptionOn(expressions),
            isOptionOn(others),
        )
    }

    /** Asking Android costs a call to another process, so it's done every few seconds at most. */
    private fun isSaving(): Boolean {
        if (picked.always) return true
        val now = SystemClock.elapsedRealtime()
        if (checkedAt == 0L || now - checkedAt > CHECK_MS) {
            onMobile = MobileData.isUsed()
            checkedAt = now
        }
        return onMobile
    }

    fun holds(uri: Uri?): Boolean {
        if (uri == null) return false
        val options = picked
        val held = when (PictureKind.of(uri.host, uri.path)) {
            PictureKind.CHAT -> options.chat && (options.dms || !isInDm())
            PictureKind.AVATAR -> options.avatars
            PictureKind.SERVER_ICON -> options.icons
            PictureKind.EXPRESSION -> options.expressions
            PictureKind.OTHER -> options.others
            null -> false
        }
        return held && isSaving() && !wasOpened(uri)
    }

    private fun wasOpened(uri: Uri): Boolean {
        val path = uri.path ?: return false
        return synchronized(opened) { opened[path] != null }
    }

    private fun open(url: String?) {
        val path = Uri.parse(url ?: return).path ?: return
        synchronized(opened) { opened[path] = true }
    }

    /** DMs and group DMs have no server. */
    private fun isInDm(): Boolean = StoreStream.getChannelsSelected().selectedChannel?.i() == 0L

    private fun openedFromIcon(): Boolean {
        val intent = OpenActivities.front()?.intent ?: return false
        return intent.action == Intent.ACTION_MAIN && intent.data == null
    }

    private fun followOpened() {
        // Before the viewer asks for its picture. The chat asks for its own again once the viewer is closed.
        patcher.patch(
            WidgetMedia::class.java.getDeclaredMethod("onViewBoundOrOnResume"),
            PreHook { call ->
                val intent = (call.thisObject as WidgetMedia).mostRecentIntent
                open(intent.getStringExtra("INTENT_IMAGE_URL"))
                open(intent.getStringExtra("INTENT_MEDIA_URL"))
            },
        )
        // Someone looking for a GIF to send has to see them. Only favorites come from Discord's servers.
        patcher.patch(
            GifViewHolder.Gif::class.java.getDeclaredMethod(
                "configure",
                GifAdapterItem.GifItem::class.java,
                Integer.TYPE,
                Function1::class.java,
            ),
            PreHook { call -> open((call.args[0] as GifAdapterItem.GifItem).gif.gifImageUrl) },
        )
    }

    private fun holdChatMedia() {
        // Without this, a GIF from a link has no "GIF" label while it doesn't play.
        patcher.patch(
            InlineMediaView::class.java.getDeclaredMethod(
                "updateUIWithEmbed",
                MessageEmbed::class.java,
                Integer::class.java,
                Integer::class.java,
                java.lang.Boolean.TYPE,
            ),
            PreHook { call ->
                if (call.args[3] != true) return@PreHook
                val embed = call.args[0] as MessageEmbed
                if (DataSaver.holds(EmbedResourceUtils.INSTANCE.getPreviewImage(embed)?.a)) call.args[3] = false
            },
        )
        val previewId = Utils.getResId("inline_media_image_preview", "id")
        patcher.patch(
            InlineMediaView::class.java.getDeclaredMethod(
                "updateUI",
                RenderableEmbedMedia::class.java,
                String::class.java,
                EmbedType::class.java,
                Integer::class.java,
                Integer::class.java,
                String::class.java,
            ),
            PreHook { call ->
                if (!DataSaver.holds((call.args[0] as? RenderableEmbedMedia)?.a)) return@PreHook
                HeldPicture.prepare((call.thisObject as View).findViewById(previewId))
                // These are videos, which Discord starts loading at once, also when they don't play by themselves.
                if (call.args[2] == EmbedType.GIFV) call.args[1] = null
            },
        )
        val pictures = intArrayOf(
            Utils.getResId("chat_list_item_embed_image", "id"),
            Utils.getResId("chat_list_item_embed_image_thumbnail", "id"),
        )
        patcher.patch(
            WidgetChatListAdapterItemEmbed::class.java.getDeclaredMethod("onConfigure", Integer.TYPE, ChatListEntry::class.java),
            Hook { call ->
                if (!picked.chat || !isSaving()) return@Hook
                val row = (call.thisObject as WidgetChatListItem).itemView
                for (id in pictures) HeldPicture.prepare(row.findViewById(id))
            },
        )
    }

    private companion object {
        const val MOBILE = "mobile"
        const val ALWAYS = "always"
        const val CHECK_MS = 5_000L
        const val MAX_OPENED = 300
    }
}
