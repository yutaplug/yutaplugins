package com.github.yutaplug.fixes.superreactions

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.content.res.ResourcesCompat
import com.aliucord.Http
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.api.message.reaction.MessageReaction
import com.discord.api.message.reaction.MessageReactionEmoji
import com.discord.api.message.reaction.MessageReactionUpdate
import com.discord.models.domain.emoji.Emoji
import com.discord.stores.StoreForumPostMessages
import com.discord.stores.StoreMessageReactions
import com.discord.stores.StoreMessagesHolder
import com.discord.stores.StoreStream
import com.discord.utilities.user.UserUtils
import com.discord.views.ReactionView
import com.discord.widgets.chat.input.emoji.WidgetEmojiPicker
import com.discord.widgets.chat.input.emoji.WidgetEmojiPickerSheet
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterItemReactions
import com.discord.widgets.chat.managereactions.ManageReactionsModelProvider
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.ThemeUi
import de.robv.android.xposed.XC_MethodHook
import org.json.JSONObject
import java.util.WeakHashMap

/**
 * Super Reactions, from newer Discord. Messages show their super reactions as chips of their own, before the normal
 * ones, in the reaction's colors (outlined when one is yours); tapping one adds or removes your super reaction. The
 * emoji picker opened to react gets a sparkle button next to its search bar: while it's on, the emoji you pick is sent
 * as a super reaction. Sending needs Nitro.
 *
 * 126.21 only knows a reaction's total count and whether you reacted normally: the super reaction counts are read
 * from the messages' JSON ([BurstJson]) and kept in [BurstCounts]. A super reaction event is passed on to 126.21's
 * stores as someone else's, so it still counts in the total without marking your normal reaction.
 */
internal class SuperReactionsFix :
    Fix(
        "SuperReactions",
        "Super reactions",
        "Shows super reactions on messages, in their own colors, and lets you add them: tap a super reaction, or turn " +
            "on the sparkle next to the emoji picker's search bar when reacting. Sending them needs Nitro.",
    ) {
    private val json by lazy { BurstJson(logger) }

    /** Emoji pickers whose super reaction button is on. */
    private val superSheets = WeakHashMap<WidgetEmojiPickerSheet, Boolean>()

    /** Reaction chips currently drawn as super reactions (to give back Discord's background when reused). */
    private val burstChips = WeakHashMap<View, Boolean>()

    override fun start(context: Context) {
        BurstCounts.startSaving(java.io.File(context.cacheDir, "FixesSuperReactions.json"))
        json.start(patcher)
        patchEvents()
        patchChips()
        patchPicker()
        patchReactionsScreen()
    }

    override fun stop(context: Context) {
        json.stop()
        BurstCounts.stopSaving()
        BurstCounts.clear()
        superSheets.clear()
    }

    // region events

    private fun patchEvents() {
        // Counts and "reacted" marks: a super reaction is passed on as someone else's, so 126.21 still counts it in
        // the total (the API's count is normal + super) but doesn't mark it as your normal reaction.
        patcher.patch(
            StoreMessagesHolder::class.java.getDeclaredMethod("updateReactions", List::class.java, java.lang.Boolean.TYPE),
            PreHook { call ->
                @Suppress("UNCHECKED_CAST")
                val updates = call.args[0] as? List<MessageReactionUpdate> ?: return@PreHook
                val adding = call.args[1] as Boolean
                var changed: ArrayList<MessageReactionUpdate>? = null
                for ((index, update) in updates.withIndex()) {
                    val event = json.eventOf(update) ?: continue
                    try {
                        val mine = update.d() == StoreStream.getUsers().me?.id
                        BurstCounts.change(update.c(), update.b().c(), adding, mine, event.colors)
                        val copy = changed ?: ArrayList(updates).also { changed = it }
                        copy[index] = MessageReactionUpdate(0L, update.a(), update.c(), update.b())
                    } catch (e: Throwable) {
                        logger.error("Couldn't count a super reaction", e)
                    }
                }
                changed?.let { call.args[0] = it }
            },
        )

        // Who reacted (the long-press list) and forum post previews only show normal reactions.
        val skipBurst = PreHook { call -> if (json.eventOf(call.args[0]!!) != null) call.result = null }
        for (name in listOf("handleReactionAdd", "handleReactionRemove")) {
            patcher.patch(
                StoreMessageReactions::class.java.getDeclaredMethod(name, MessageReactionUpdate::class.java),
                skipBurst,
            )
            patcher.patch(
                StoreForumPostMessages::class.java.getDeclaredMethod(name, MessageReactionUpdate::class.java),
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(call: MethodHookParam) {
                        if (json.eventOf(call.args[0]) != null) call.result = null
                    }

                    // The last store StoreStream gives the event to.
                    override fun afterHookedMethod(call: MethodHookParam) = json.done(call.args[0])
                },
            )
        }
        patcher.patch(
            StoreMessageReactions::class.java.getDeclaredMethod("handleReactionRemoveAll", MessageReactionUpdate::class.java),
            Hook { call -> BurstCounts.removeAll((call.args[0] as MessageReactionUpdate).c()) },
        )
        patcher.patch(
            StoreMessageReactions::class.java.getDeclaredMethod("handleReactionRemoveEmoji", MessageReactionUpdate::class.java),
            Hook { call ->
                val update = call.args[0] as MessageReactionUpdate
                BurstCounts.removeEmoji(update.c(), update.b().c())
            },
        )
    }

    // endregion

    // region chips

    /** The chips to show: a reaction list with, for each, its super reactions (null for a normal chip). */
    private class Chips : ArrayList<MessageReaction>() {
        val tallies = ArrayList<BurstTally?>()

        fun add(reaction: MessageReaction, tally: BurstTally?) {
            add(reaction)
            tallies.add(tally)
        }
    }

    private fun patchChips() {
        val display = WidgetChatListAdapterItemReactions::class.java.getDeclaredMethod(
            "displayReactions",
            Collection::class.java,
            java.lang.Long.TYPE,
            java.lang.Boolean.TYPE,
            java.lang.Boolean.TYPE,
            java.lang.Boolean.TYPE,
        )
        patcher.patch(
            display,
            object : XC_MethodHook() {
                override fun beforeHookedMethod(call: MethodHookParam) {
                    try {
                        @Suppress("UNCHECKED_CAST")
                        val reactions = call.args[0] as? Collection<MessageReaction> ?: return
                        val tallies = BurstCounts.of(call.args[1] as Long) ?: return
                        call.args[0] = split(reactions, tallies)
                    } catch (e: Throwable) {
                        logger.error("Couldn't show super reactions", e)
                    }
                }

                override fun afterHookedMethod(call: MethodHookParam) {
                    try {
                        styleChips(call.thisObject as WidgetChatListAdapterItemReactions, call.args[0], call.args[1] as Long)
                    } catch (e: Throwable) {
                        logger.error("Couldn't draw super reactions", e)
                    }
                }
            },
        )
    }

    /** Super reactions first (like newer Discord), then the normal ones, each with the normal count only. */
    private fun split(reactions: Collection<MessageReaction>, tallies: Map<String, BurstTally>): Chips {
        val chips = Chips()
        for (reaction in reactions) {
            val tally = tallies[reaction.b().c()] ?: continue
            chips.add(MessageReaction(tally.count, reaction.b(), tally.mine).also { BurstLook.markChip(it) }, tally)
        }
        for (reaction in reactions) {
            val tally = tallies[reaction.b().c()]
            if (tally == null) {
                chips.add(reaction, null)
                continue
            }
            val normal = reaction.a() - tally.count
            if (normal > 0) chips.add(MessageReaction(normal, reaction.b(), reaction.c()), null)
        }
        return chips
    }

    private fun styleChips(holder: WidgetChatListAdapterItemReactions, shown: Any?, messageId: Long) {
        val box = holder.itemView.findViewById<ViewGroup>(Utils.getResId("chat_list_item_reactions", "id")) ?: return
        val tallies = (shown as? Chips)?.tallies
        var i = 0
        while (i < box.childCount) {
            val chip = box.getChildAt(i) as? ReactionView
            val tally = if (tallies != null && i < tallies.size) tallies[i] else null
            i++
            chip ?: continue
            if (tally == null) {
                plain(chip)
                continue
            }
            chip.background = BurstLook.background(chip.context, tally, tally.mine)
            burstChips[chip] = true
            val emoji = chip.reaction?.b() ?: continue
            chip.setOnClickListener {
                val channelId = try {
                    WidgetChatListAdapterItemReactions.`access$getAdapter$p`(holder).data.channelId
                } catch (e: Throwable) {
                    logger.error("Couldn't find the message's channel", e)
                    return@setOnClickListener
                }
                toggle(channelId, messageId, emoji, tally.mine)
            }
        }
    }

    /** A chip reused for a normal reaction gets Discord's own background back. */
    private fun plain(chip: View) {
        if (burstChips.remove(chip) != true) return
        val attr = Utils.getResId("theme_chat_reaction_background", "attr")
        val value = TypedValue()
        if (attr != 0 && chip.context.theme.resolveAttribute(attr, value, true) && value.resourceId != 0) {
            chip.background = chip.context.getDrawable(value.resourceId)
        }
    }

    // endregion

    /**
     * Discord's reactions screen (long-press a reaction) only lists who reacted normally, but its tabs counted super
     * reactions too: each tab now has the normal count, and emojis with only super reactions have no tab. Super
     * reactors are listed in the Layout fix "Reactions sheet".
     */
    private fun patchReactionsScreen() {
        val provider = ManageReactionsModelProvider::class.java
        patcher.patch(
            provider.declaredMethods.single { it.name == "createModel" },
            PreHook { call ->
                try {
                    @Suppress("UNCHECKED_CAST")
                    val reactions = call.args[0] as? List<MessageReaction> ?: return@PreHook
                    val tallies = BurstCounts.of((call.thisObject as ManageReactionsModelProvider).messageId)
                        ?: return@PreHook
                    val normal = ArrayList<MessageReaction>()
                    for (reaction in reactions) {
                        val count = reaction.a() - (tallies[reaction.b().c()]?.count ?: 0)
                        if (count > 0) normal.add(MessageReaction(count, reaction.b(), reaction.c()))
                    }
                    call.args[0] = normal
                } catch (e: Throwable) {
                    logger.error("Couldn't split the reactions screen's counts", e)
                }
            },
        )
    }

    // region picker

    private fun patchPicker() {
        patcher.patch(
            WidgetEmojiPicker::class.java.getDeclaredMethod("onViewBound", View::class.java),
            Hook { call ->
                val picker = call.thisObject as WidgetEmojiPicker
                val sheet = picker.parentFragment as? WidgetEmojiPickerSheet ?: return@Hook
                if (reactionTarget(SHEET_LISTENER.get(sheet)) == null) return@Hook
                try {
                    addToggle(call.args[0] as View, sheet)
                } catch (e: Throwable) {
                    logger.error("Couldn't add the super reaction button", e)
                }
            },
        )

        // With the button on, the picked emoji is sent as a super reaction instead of a normal one: the sheet's
        // listener (which would add it normally) is taken away while the sheet handles the pick, then put back.
        patcher.patch(
            WidgetEmojiPickerSheet::class.java.getDeclaredMethod("onEmojiPicked", Emoji::class.java),
            object : XC_MethodHook() {
                /** The listener taken away for this pick (picks happen on the main thread, one at a time). */
                private var takenListener: Any? = null

                override fun beforeHookedMethod(call: MethodHookParam) {
                    takenListener = null
                    val sheet = call.thisObject as WidgetEmojiPickerSheet
                    if (superSheets[sheet] != true) return
                    val listener = SHEET_LISTENER.get(sheet)
                    val target = reactionTarget(listener) ?: return
                    val emoji = call.args[0] as Emoji
                    takenListener = listener
                    SHEET_LISTENER.set(sheet, null)
                    send(target.first, target.second, emoji.reactionKey)
                    closeMenu(listener, emoji)
                }

                override fun afterHookedMethod(call: MethodHookParam) {
                    val listener = takenListener ?: return
                    takenListener = null
                    SHEET_LISTENER.set(call.thisObject, listener)
                }
            },
        )
    }

    /**
     * The message a picker reacts to (channel id, message id), when it was opened to react: from the message's
     * long-press menu or its reactions' add button. Null for any other picker (the chat box, statuses, ...).
     */
    private fun reactionTarget(listener: Any?): Pair<Long, Long>? {
        listener ?: return null
        return try {
            when (listener.javaClass.name) {
                MENU_LISTENER -> {
                    val opener = outer(listener) ?: return null
                    val menu = outer(opener) ?: return null
                    long(menu, "channelId") to long(menu, "messageId")
                }
                QUICK_ADD_LISTENER -> {
                    val opener = outer(listener) ?: return null
                    long(opener, "\$channelId") to long(opener, "\$messageId")
                }
                else -> null
            }
        } catch (e: Throwable) {
            logger.warn("Couldn't read the picker's message: $e")
            null
        }
    }

    /**
     * After a super reaction from the message's long-press menu, does what Discord does after a normal one: counts
     * the emoji as recently used and closes the menu (the picker closes itself).
     */
    private fun closeMenu(listener: Any?, emoji: Emoji) {
        try {
            StoreStream.getEmojis().onEmojiUsed(emoji)
            if (listener?.javaClass?.name != MENU_LISTENER) return
            val menu = outer(listener)?.let { outer(it) } as? androidx.fragment.app.DialogFragment ?: return
            Utils.mainThread.post {
                try {
                    menu.dismiss()
                } catch (e: Throwable) {
                    logger.warn("Couldn't close the message menu: $e")
                }
            }
        } catch (e: Throwable) {
            logger.warn("Couldn't close the message menu: $e")
        }
    }

    private fun outer(of: Any): Any? = of.javaClass.getDeclaredField("this\$0").apply { isAccessible = true }.get(of)

    private fun long(of: Any, name: String): Long = of.javaClass.getDeclaredField(name).apply { isAccessible = true }.getLong(of)

    /** The Super Reaction button, put next to the search bar. */
    private fun addToggle(root: View, sheet: WidgetEmojiPickerSheet) {
        val bar = root.findViewById<View>(Utils.getResId("emoji_search_bar", "id")) ?: return
        val toolbar = bar.parent as? ViewGroup ?: return
        if (toolbar.findViewWithTag<View>(TOGGLE_TAG) != null) return
        val context = root.context
        val icon = resources?.let { own ->
            val id = own.getIdentifier("ic_super_reaction_24dp", "drawable", "com.github.yutaplug.fixes")
            if (id == 0) null else ResourcesCompat.getDrawable(own, id, null)?.mutate()
        } ?: return
        // Like newer Discord's: a round button the search bar's color, with the face; Nitro's gradient when on.
        val button = ImageView(context).apply {
            setImageDrawable(icon)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            val inset = ThemeUi.dp(context, 8)
            setPadding(inset, inset, inset, inset)
            tag = TOGGLE_TAG
        }
        val offFill = ThemeUi.color(context, "colorBackgroundTertiary", Color.DKGRAY)
        val offIcon = ThemeUi.color(context, "colorHeaderPrimary", Color.WHITE)
        val ripple = ThemeUi.color(context, "colorBackgroundModifierActive", Color.argb(0x40, 0x80, 0x80, 0x80))

        fun draw() {
            val on = superSheets[sheet] == true
            val circle = if (on) {
                GradientDrawable(GradientDrawable.Orientation.TL_BR, NITRO_GRADIENT)
            } else {
                GradientDrawable().apply { setColor(offFill) }
            }
            circle.shape = GradientDrawable.OVAL
            button.background = android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(ripple), circle, null)
            button.imageTintList = ColorStateList.valueOf(if (on) Color.WHITE else offIcon)
            button.contentDescription = if (on) "Super Reaction: on" else "Super Reaction: off"
        }
        draw()
        button.setOnClickListener {
            val on = superSheets[sheet] != true
            if (on && !hasNitro()) {
                Utils.showToast("Super Reactions need Nitro")
                return@setOnClickListener
            }
            superSheets[sheet] = on
            draw()
            if (on) Utils.showToast("Pick an emoji to Super React")
        }

        // The search bar and the button share the bar's row: the bar keeps its margins except on the button's side.
        val index = toolbar.indexOfChild(bar)
        val barParams = bar.layoutParams as ViewGroup.MarginLayoutParams
        toolbar.removeView(bar)
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        row.addView(
            bar,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(barParams.leftMargin, barParams.topMargin, 0, barParams.bottomMargin)
            },
        )
        val size = ThemeUi.dp(context, 40)
        row.addView(
            button,
            LinearLayout.LayoutParams(size, size).apply {
                setMargins(ThemeUi.dp(context, 8), barParams.topMargin, barParams.rightMargin, barParams.bottomMargin)
            },
        )
        barParams.setMargins(0, 0, 0, 0)
        barParams.width = ViewGroup.LayoutParams.MATCH_PARENT
        toolbar.addView(row, index, barParams)
    }

    // endregion

    // region sending

    private fun hasNitro(): Boolean = try {
        StoreStream.getUsers().me?.let { UserUtils.INSTANCE.isPremium(it) } == true
    } catch (_: Throwable) {
        false
    }

    /** A chip's tap: removes your super reaction, or adds one. */
    private fun toggle(channelId: Long, messageId: Long, emoji: MessageReactionEmoji, mine: Boolean) {
        val key = if (emoji.e()) "${emoji.d() ?: "_"}:${emoji.b()}" else emoji.d() ?: return
        if (mine) {
            request("/channels/$channelId/messages/$messageId/reactions/${Uri.encode(key)}/1/@me", "DELETE", "remove the Super Reaction")
        } else {
            send(channelId, messageId, key)
        }
    }

    private fun send(channelId: Long, messageId: Long, key: String) {
        if (!hasNitro()) {
            Utils.showToast("Super Reactions need Nitro")
            return
        }
        request("/channels/$channelId/messages/$messageId/reactions/${Uri.encode(key)}/@me?type=1", "PUT", "Super React")
    }

    /** Sends the request; the gateway's reaction event then updates the message. */
    private fun request(route: String, method: String, what: String) {
        Utils.threadPool.execute {
            try {
                Http.Request.newDiscordRNRequest(route, method).use { request ->
                    val response = if (method == "PUT") request.executeWithBody("") else request.execute()
                    if (response.ok()) return@execute
                    val body = try {
                        request.conn.errorStream?.bufferedReader()?.use { it.readText() }
                    } catch (_: Throwable) {
                        null
                    }
                    logger.warn("$method $route: HTTP ${response.statusCode} $body")
                    val reason = try {
                        JSONObject(body ?: "").optString("message")
                    } catch (_: Throwable) {
                        ""
                    }
                    Utils.showToast("Couldn't $what" + if (reason.isNotEmpty()) ": $reason" else "")
                }
            } catch (e: Throwable) {
                logger.warn("$method $route failed: $e")
                Utils.showToast("Couldn't $what")
            }
        }
    }

    // endregion

    private companion object {
        /** Discord's Nitro pink, for super reactions without a vivid color. */
        val DEFAULT_COLOR = BurstLook.NITRO_PINK

        /** Nitro's purple-to-pink gradient, for the picker's button when on. */
        val NITRO_GRADIENT = intArrayOf(Color.rgb(0x8F, 0x47, 0xD0), Color.rgb(0xD1, 0x48, 0xB4))

        const val TOGGLE_TAG = "FixesSuperReactionButton"

        const val MENU_LISTENER = "com.discord.widgets.chat.list.actions.WidgetChatListActions\$onViewCreated\$2\$1"
        const val QUICK_ADD_LISTENER =
            "com.discord.widgets.chat.list.adapter.WidgetChatListAdapterEventsHandler\$onQuickAddReactionClicked\$1\$1"

        val SHEET_LISTENER = WidgetEmojiPickerSheet::class.java.getDeclaredField("emojiPickerListenerDelegate")
            .apply { isAccessible = true }
    }
}
