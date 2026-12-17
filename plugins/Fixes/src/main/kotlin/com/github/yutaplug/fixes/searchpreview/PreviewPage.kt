package com.github.yutaplug.fixes.searchpreview

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Color
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.FragmentActivity
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.fragments.SettingsPage
import com.aliucord.utils.RxUtils
import com.aliucord.utils.RxUtils.await
import com.aliucord.utils.RxUtils.subscribe
import com.discord.api.channel.Channel
import com.discord.api.channel.ChannelUtils
import com.discord.models.message.Message
import com.discord.stores.StoreStream
import com.discord.utilities.channel.GuildChannelIconUtilsKt
import com.discord.utilities.mg_recycler.MGRecyclerAdapter
import com.discord.utilities.rest.RestAPI
import com.discord.widgets.chat.list.ThreadSpineItemDecoration
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapter
import com.discord.widgets.chat.list.entries.LoadingEntry
import com.github.yutaplug.fixes.ThemeUi
import com.lytefast.flexinput.R
import rx.Subscription
import rx.functions.Action0
import rx.functions.Action1

/**
 * The messages around a search result, in Discord's chat list, with Jump to Message under it. Scrolling to either end
 * loads more. Nothing is put in Discord's own message store, so the channel isn't affected.
 *
 * Run by Aliucord's page proxy: keeps its own [open] flag (see CLAUDE.md).
 */
internal class PreviewPage(private val channelId: Long, private val messageId: Long) : SettingsPage() {
    private val logger = Logger("Fixes/SearchPreview")

    private var open = false
    private var channel: Channel? = null
    private var chat: WidgetChatListAdapter? = null
    private var rows: Subscription? = null

    /** Oldest first. */
    private var messages: List<Message> = emptyList()

    /** From asking for messages until their rows are in the list. */
    private var loading = false

    /** The messages asked for are in [messages], but maybe not in the list yet. */
    private var arrived = false

    /** The list is on its way to the tapped message. */
    private var finding = false
    private var hasOlder = true
    private var hasNewer = true

    /** One for the whole page: a new one counts as another row, and the list would blink. */
    private val loadingRow = LoadingEntry()

    override fun onViewBound(view: View) {
        super.onViewBound(view)
        open = true
        val context = linearLayout.context
        val channel = StoreStream.getChannels().getChannel(channelId) ?: return close()
        val activity = activityOf(context) ?: return close()
        this.channel = channel
        showTitle(channel, context)

        val list = RecyclerView(context)
        list.isVerticalScrollBarEnabled = true
        val adapter = WidgetChatListAdapter(
            list,
            this,
            activity.supportFragmentManager,
            PreviewTaps(channel, activity.supportFragmentManager) { jump(it.k(), 0L) }.listener(),
        )
        MGRecyclerAdapter.configure(adapter)
        list.addItemDecoration(ThreadSpineItemDecoration(context, adapter))
        adapter.layoutManager?.reverseLayout = true
        // Rows loaded at either end just appear.
        list.itemAnimator = null
        list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) = loadNearEnd()
        })
        // Discord works out what changed in the list in the background, and calls this when it's been changed.
        // The rows are placed a frame later; until then their positions are the old ones.
        adapter.setOnUpdated { _, _ -> list.postDelayed({ settle() }, 100L) }
        chat = adapter
        fillPage(context, list)
        adapter.setData(PreviewData(channel, listOf(loadingRow), emptyMap(), emptySet(), 0L))
        load(Part.AROUND)
    }

    override fun onPause() {
        chat?.onPause()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        chat?.onResume()
    }

    override fun onDestroyView() {
        open = false
        rows?.unsubscribe()
        rows = null
        chat?.dispose()
        chat = null
        super.onDestroyView()
    }

    // region the page

    /** The channel's icon and name, as above the chat. */
    private fun showTitle(channel: Channel, context: Context) {
        val icon = when (channel.D()) {
            Channel.DM -> Utils.getResId("ic_direct_message_header", "drawable")
            Channel.GROUP_DM -> Utils.getResId("ic_group_message_header", "drawable")
            else -> GuildChannelIconUtilsKt.guildChannelIcon(channel)
        }
        requireAppActivity().l(ChannelUtils.d(channel, context, false), icon.takeIf { it != 0 })
        val parent = if (ChannelUtils.H(channel)) StoreStream.getChannels().getChannel(channel.u()) else null
        setActionBarSubtitle(parent?.let { ChannelUtils.d(it, context, false) })
    }

    /** Puts [list] and the button in the place of the page's scrolling part: a chat list scrolls by itself. */
    private fun fillPage(context: Context, list: View) {
        val scroller = linearLayout.parent as View
        val page = scroller.parent as ViewGroup
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            // Keeps clear of the system bars, as the part it replaces.
            fitsSystemWindows = true
            addView(list, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(
                View(context).apply { setBackgroundColor(ThemeUi.color(context, "colorBackgroundModifierAccent", Color.GRAY)) },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1),
            )
            addView(jumpButton(context))
        }
        val place = page.indexOfChild(scroller)
        page.removeView(scroller)
        page.addView(content, place, scroller.layoutParams)
    }

    private fun jumpButton(context: Context): View {
        val label = TextView(context, null, 0, R.i.UiKit_Settings_Item).apply {
            gravity = Gravity.CENTER
            text = context.getString(Utils.getResId("jump_to_message", "string"))
            setTextColor(ThemeUi.color(context, "colorInteractiveNormal", Color.LTGRAY))
            val ripple = TypedValue()
            context.theme.resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)
            setBackgroundResource(ripple.resourceId)
            setOnClickListener { jump(channelId, messageId) }
        }
        return FrameLayout(context).apply {
            setBackgroundColor(ThemeUi.color(context, "colorBackgroundSecondary", Color.DKGRAY))
            addView(label, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
    }

    /** Opens the channel at the message, as tapping a search result did. Without a message, at its newest ones. */
    private fun jump(channelId: Long, messageId: Long) {
        val context = linearLayout.context
        if (messageId != 0L) {
            StoreStream.getMessagesLoader().jumpToMessage(channelId, messageId)
        } else {
            com.discord.utilities.channel.ChannelSelector.getInstance().findAndSet(context, channelId)
        }
        b.a.d.j.c(context, false, null, 6)
    }

    private fun activityOf(context: Context): FragmentActivity? {
        var current: Context? = context
        while (current is ContextWrapper) {
            if (current is FragmentActivity) return current
            current = current.baseContext
        }
        return null
    }

    // endregion

    // region messages

    private enum class Part { AROUND, OLDER, NEWER }

    private fun loadNearEnd() {
        if (loading || messages.isEmpty()) return
        val adapter = chat ?: return
        val layout = adapter.layoutManager ?: return
        // The list is upside down: the newest row is the first.
        val oldestShown = layout.findLastVisibleItemPosition()
        if (oldestShown < 0) return
        val full = messages.size >= MAX_MESSAGES
        if (hasOlder && !full && oldestShown >= adapter.itemCount - NEAR) {
            load(Part.OLDER)
        } else if (hasNewer && !full && layout.findFirstVisibleItemPosition() <= NEAR) {
            load(Part.NEWER)
        }
    }

    private fun load(part: Part) {
        loading = true
        arrived = false
        val oldest = messages.firstOrNull()?.id
        val newest = messages.lastOrNull()?.id
        Utils.threadPool.execute {
            val api = RestAPI.getApi()
            val (answer, error) = when (part) {
                Part.AROUND -> api.getChannelMessagesAround(channelId, PAGE, messageId)
                Part.OLDER -> api.getChannelMessages(channelId, oldest, null, PAGE)
                Part.NEWER -> api.getChannelMessages(channelId, null, newest, PAGE)
            }.await()
            val loaded = answer?.map { Message(it) }?.sortedBy { it.id }
            Utils.mainThread.post { if (open) show(part, loaded, error) }
        }
    }

    private fun show(part: Part, loaded: List<Message>?, error: Throwable?) {
        if (loaded == null) {
            logger.error("Couldn't load messages of $channelId ($part)", error)
            Utils.showToast("Couldn't load the messages")
            // Not asked for again by the next bit of scrolling.
            if (part != Part.NEWER) hasOlder = false
            if (part != Part.OLDER) hasNewer = false
        } else {
            when (part) {
                Part.AROUND -> messages = loaded
                Part.OLDER -> {
                    messages = loaded + messages
                    hasOlder = loaded.size >= PAGE
                }
                Part.NEWER -> {
                    messages = messages + loaded
                    hasNewer = loaded.size >= PAGE
                }
            }
            askForMembers(loaded)
        }
        if (messages.size >= MAX_MESSAGES) hasOlder = false
        arrived = true
        drawRows(part == Part.AROUND)
    }

    private fun drawRows(first: Boolean) {
        val channel = channel ?: return
        rows?.unsubscribe()
        var findMessage = first
        if (first) finding = true
        rows = PreviewRows.observe(channel, messages, if (hasOlder) loadingRow else null).subscribe(
            RxUtils.createActionSubscriber(
                Action1 { data ->
                    val adapter = chat ?: return@Action1
                    adapter.setData(data)
                    if (findMessage) {
                        findMessage = false
                        // Scrolls to the message and lights it up for a moment, as jumping to it does.
                        adapter.scrollToMessageId(
                            messageId,
                            Action0 {
                                finding = false
                                settle()
                            },
                        )
                    }
                },
                Action1 { error -> logger.error("Couldn't show the messages of $channelId", error) },
            ),
        )
    }

    /** Lets the next messages be asked for once the last ones are in the list, and asks if an end is already in sight. */
    private fun settle() {
        if (!open || !loading || !arrived || finding) return
        loading = false
        loadNearEnd()
    }

    /** Asks for the authors' members of this server that aren't known yet, for their nicknames and role colors. */
    private fun askForMembers(loaded: List<Message>) {
        val guildId = channel?.i() ?: return
        if (guildId == 0L) return
        val requester = (StoreStream::class.java.getField("Companion").get(null) as StoreStream.Companion).guildMemberRequester
        val asked = HashSet<Long>()
        for (message in loaded) {
            if (message.isWebhook) continue
            val author = message.author?.id ?: continue
            if (asked.add(author) && StoreStream.getGuilds().getMember(guildId, author) == null) {
                requester.queueRequest(guildId, author)
            }
        }
        requester.performQueuedRequests()
    }

    // endregion

    private companion object {
        /** Messages asked for at once; Discord allows up to 100. */
        const val PAGE = 50

        /** It's a preview: past this many, the channel itself is the better place, and memory stays bounded. */
        const val MAX_MESSAGES = 500

        /** Rows from either end at which more are loaded. */
        const val NEAR = 5
    }
}
