package com.github.yutaplug.fixes.quickbar

import android.content.Context
import android.os.SystemClock
import android.text.InputFilter
import android.text.InputType
import com.aliucord.Utils
import com.aliucord.fragments.InputDialog
import com.aliucord.patcher.Hook
import com.discord.app.AppFragment
import com.discord.models.message.Message
import com.discord.models.user.CoreUser
import com.discord.stores.StoreStream
import com.discord.utilities.channel.ChannelSelector
import com.discord.widgets.chat.list.WidgetChatList
import com.discord.widgets.chat.list.actions.WidgetChatListActions
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterEventsHandler
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixAction
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.SortedRowsPage
import com.github.yutaplug.fixes.channellist.ChannelListParts
import com.github.yutaplug.fixes.messagegestures.QuickActions
import com.github.yutaplug.fixes.messagegestures.QuickReactions
import com.github.yutaplug.fixes.messagegestures.TapTapFix
import com.github.yutaplug.fixes.messagemenu.MessageRows
import com.github.yutaplug.fixes.welcomereplies.WelcomeRepliesFix
import de.robv.android.xposed.XC_MethodHook

/**
 * Tapping a message shows a small bar with the actions the user picked. Taps reach the chat's `onMessageClicked`, as
 * for Tap tap, whose second tap closes the bar again or stops it from opening.
 */
internal class QuickBarFix :
    Fix(
        "QuickMessageActions",
        "Quick actions",
        "Tap a message to show a small bar with actions, like replying, copying or reacting. You choose what's in it, " +
            "also options that other plugins add to the message menu.",
    ) {
    private val actions by lazy { BarActions(plugin) }

    private val aboveOption = FixOption(
        "quickBarAbove",
        "Open above the message",
        "The bar opens above the message instead of below it. It only goes below when there's no room above.",
        false,
    )

    override val fixOptions get() = listOf(aboveOption)

    /** Read each time the bar opens. */
    override fun onOptionChanged(option: FixOption) {}

    override val fixActions
        get() = listOf(
            FixAction("Choose and sort the actions", "Pick what the bar has, and drag it into the order you want.") {
                Utils.openPageWithProxy(it, ActionsPage(actions))
            },
            FixAction("Add an emoji", "Adds an emoji to the bar that reacts with one tap. You can add as many as you want.") {
                QuickReactions.pick(it) { picked -> actions.addEmoji(picked) }
            },
            FixAction(
                "Delay",
                "How long after your tap the bar opens, in milliseconds. 0 opens it right away. With Tap tap on, a delay leaves " +
                    "time for the second tap.",
                shows = { "${delay()} ms" },
            ) { askDelay(it) },
        )

    private fun delay(): Long = settings.getInt(DELAY, DEFAULT_DELAY).toLong()

    private fun askDelay(context: Context) {
        val manager = ChannelListParts.activityOf(context)?.supportFragmentManager ?: return
        val dialog = InputDialog()
        dialog.setTitle("Delay")
            .setDescription("In milliseconds, from 0 to $MOST_DELAY. The default is $DEFAULT_DELAY.")
            .setPlaceholderText("Milliseconds")
            .setInputType(InputType.TYPE_CLASS_NUMBER)
            .setOnOkListener {
                val typed = dialog.input.trim().toIntOrNull()
                if (typed == null || typed < 0 || typed > MOST_DELAY) {
                    Utils.showToast("Type a number from 0 to $MOST_DELAY")
                } else {
                    settings.setInt(DELAY, typed)
                    refreshOptionsPage()
                    dialog.dismiss()
                }
            }
        dialog.setOnDialogShownListener {
            dialog.inputLayout.editText?.apply {
                filters = arrayOf(InputFilter.LengthFilter(4))
                setText(delay().toString())
                setSelection(text.length)
            }
            dialog.okButton.text = "Save"
        }
        dialog.show(manager, "FixesQuickBarDelay")
    }

    /** The bar that's open, and otherwise the message and time of the last one. */
    private var bar: MessageBar? = null
    private var lastMessage = 0L
    private var lastClosedAt = 0L

    /** The message whose bar is about to open. */
    private var waitingFor = 0L
    private var waiting: Runnable? = null

    private var menuTap: MenuTap? = null

    private val host by lazy {
        WidgetChatListAdapterEventsHandler::class.java.getDeclaredField("host").apply { isAccessible = true }
    }

    override fun start(context: Context) {
        patcher.patch(
            WidgetChatListAdapterEventsHandler::class.java.getDeclaredMethod(
                "onMessageClicked",
                Message::class.java,
                Boolean::class.javaPrimitiveType,
            ),
            Hook { call ->
                // True for a thread's starter message, whose tap jumps to it.
                if (call.args[1] != true) onTap(call.thisObject as WidgetChatListAdapterEventsHandler, call.args[0] as Message)
            },
        )
        // The highest priority runs last after it. One more than the fixes that sort the menu and put it on cards.
        patcher.patch(
            WidgetChatListActions::class.java.getDeclaredMethod("configureUI", WidgetChatListActions.Model::class.java),
            object : XC_MethodHook(PRIORITY_HIGHEST + 2) {
                override fun afterHookedMethod(call: MethodHookParam) {
                    if (call.args[0] != null) menuTap?.onSetUp(call.thisObject as WidgetChatListActions)
                }
            },
        )
    }

    override fun stop(context: Context) {
        cancel()
        menuTap = null
        Utils.mainThread.post { bar?.close() }
    }

    private fun cancel() {
        waiting?.let { Utils.mainThread.removeCallbacks(it) }
        waiting = null
        waitingFor = 0L
    }

    private fun onTap(handler: WidgetChatListAdapterEventsHandler, message: Message) {
        // The touch that closed a message's bar was this tap: it isn't opened again.
        if (message.id == lastMessage && SystemClock.uptimeMillis() - lastClosedAt < SAME_TAP) {
            lastMessage = 0L
            return
        }
        val second = waitingFor == message.id
        // Without Tap tap a second tap means nothing, and the bar still opens.
        if (second && plugin.fixes.none { it is TapTapFix && it.started }) return
        cancel()
        if (second || WelcomeRepliesFix.isWelcome(message)) return
        val open = Runnable {
            cancel()
            try {
                open(handler, message)
            } catch (e: Throwable) {
                logger.error("Couldn't open the quick actions", e)
            }
        }
        val delay = delay()
        if (delay <= 0) {
            open.run()
            return
        }
        waiting = open
        waitingFor = message.id
        Utils.mainThread.postDelayed(open, delay)
    }

    private fun open(handler: WidgetChatListAdapterEventsHandler, tapped: Message) {
        val screen = host.get(handler) as? WidgetChatList ?: return
        if (!screen.isResumed) return
        val list = WidgetChatList.`access$getAdapter$p`(screen)?.recycler ?: return
        // As it is now: the row may still have it from before its last change.
        val message = StoreStream.getMessages().getMessage(tapped.channelId, tapped.id) ?: tapped
        bar?.close()
        val made = MessageBar(
            list,
            message,
            actions,
            isOptionOn(aboveOption),
            { key, text -> run(key, handler, screen, message, text) },
            { closed ->
                lastMessage = closed.message.id
                lastClosedAt = closed.closedAt
                if (bar === closed) bar = null
            },
        )
        if (made.show()) bar = made
    }

    private fun run(
        key: String,
        handler: WidgetChatListAdapterEventsHandler,
        screen: AppFragment,
        message: Message,
        text: CharSequence,
    ) {
        // An action isn't a tap on the message.
        lastMessage = 0L
        try {
            val emoji = BarActions.emojiOf(key)
            when {
                emoji != null -> QuickReactions.toggle(handler, message, emoji)
                key == BarActions.PICK -> handler.onQuickAddReactionClicked(
                    StoreStream.getChannels().getChannel(message.channelId)?.i() ?: 0L,
                    StoreStream.getUsers().me.id,
                    message.channelId,
                    message.id,
                )
                key == "reply" -> QuickActions.reply(message)
                key == "edit" -> QuickActions.edit(message)
                key == "delete" -> QuickActions.confirmDelete(message, screen.activity)
                key == MessageRows.MENTION -> {
                    StoreStream.getChat().appendMention(CoreUser(message.author), StoreStream.getChannels().getChannel(message.channelId)?.i() ?: 0L)
                    QuickActions.openKeyboard(null)
                }
                key == MessageRows.MESSAGE ->
                    ChannelSelector.getInstance().findAndSetDirectMessage(Utils.appContext, CoreUser(message.author).id)
                else -> {
                    val tap = MenuTap(key, actions.menu)
                    // First, as the menu can be set up while it opens.
                    menuTap = tap
                    if (!tap.open(screen.parentFragmentManager, message, text)) menuTap = null
                }
            }
        } catch (e: Throwable) {
            logger.error("Couldn't do $key", e)
        }
    }

    /** What's in the bar, and what isn't. */
    class ActionsPage(private val actions: BarActions) :
        SortedRowsPage(
            "Quick actions",
            "Drag an action to move it, or tap it to add or remove it. The bar only shows what can be done with the message you " +
                "tap. An emoji you remove is gone once you leave this page. An option of a plugin that you don't see here shows " +
                "up after you've held a message that has it once.",
            listOf(Section("In the bar", "Add to the bar"), Section("Not in the bar", "Remove from the bar")),
        ) {
        private var chosen: Set<String> = emptySet()

        override val resetTitle get() = "Reset the quick actions?"
        override val resetText get() = "The bar goes back to the actions it had at first. Emojis you added are removed."

        override fun allRows(): List<String> {
            chosen = HashSet(actions.chosen())
            return actions.all()
        }

        override fun sectionOf(key: String) = if (key in chosen) 0 else 1

        override fun labelOf(key: String, context: Context) = actions.labelOf(key, context)

        override fun iconOf(key: String, context: Context) = actions.iconOf(key, context)

        override fun save(rows: List<Pair<String, Int>>) = actions.saveListed(rows.filter { it.second == 0 }.map { it.first })

        override fun reset() = actions.reset()
    }

    private companion object {
        const val DELAY = "quickBarDelay"
        const val DEFAULT_DELAY = 200
        const val MOST_DELAY = 5000

        /** Longer than a tap takes from touching the screen to letting go. */
        const val SAME_TAP = 500L
    }
}
