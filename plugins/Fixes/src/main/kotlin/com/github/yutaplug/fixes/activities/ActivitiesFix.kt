package com.github.yutaplug.fixes.activities

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.appcompat.widget.Toolbar
import androidx.constraintlayout.widget.Barrier
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.content.res.ResourcesCompat
import androidx.fragment.app.FragmentActivity
import com.aliucord.Utils
import com.aliucord.api.CommandsAPI
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.aliucord.utils.RxUtils.subscribe
import com.discord.app.AppFragment
import com.discord.app.AppTransitionActivity
import com.discord.stores.StoreStream
import com.discord.utilities.color.ColorCompat
import com.discord.widgets.voice.controls.VoiceControlsSheetView
import com.discord.widgets.voice.model.CallModel
import com.discord.widgets.voice.fullscreen.WidgetCallFullscreen
import com.discord.widgets.voice.sheet.WidgetVoiceBottomSheet
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.OpenActivities
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.channellist.ChannelListParts
import com.lytefast.flexinput.fragment.FlexInputFragment
import rx.Subscription
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/**
 * Activities (games and apps played together, like Wordle), which 126.21 can't run. A controller button opens
 * [ActivitiesSheet], with what's running in the channel and what can be started: in the call screen's toolbar, in a
 * voice channel's sheet, and in the chat box (text channels and DMs play them in the chat, voice channels in the
 * call). The activity plays in [ActivityWindow], full size or minimized to a small window while you use the app.
 */
internal class ActivitiesFix :
    Fix(
        "Activities",
        "Activities",
        "Play activities like Wordle with others: tap the controller in the chat box, in a call or in a voice " +
            "channel's sheet to start one or join one that's running. Minimize it to keep using the app while it " +
            "runs in a small window.",
    ) {
    private val sheetButtons = WeakHashMap<WidgetVoiceBottomSheet, WeakReference<View>>()
    private val sheetButtonId = View.generateViewId()
    private val menuItemId = View.generateViewId()
    private val chatButtonId = View.generateViewId()
    private val controlsButtonId = View.generateViewId()
    private val controlsButtons = ArrayList<WeakReference<ImageView>>()

    /** The chat boxes' buttons, with what keeps each in step with the gift button beside it. */
    private class ChatButton(val button: View, val gift: View, val listener: ViewTreeObserver.OnGlobalLayoutListener)

    private val chatButtons = ArrayList<ChatButton>()
    private val subscriptions = ArrayList<Subscription>()

    /** Whether each call controls button would show if not hidden (connected, where activities can be played). */
    private val controlsUsable = WeakHashMap<ImageView, Boolean>()

    val chatHidden = FixOption(
        "activitiesChatButtonHidden",
        "Hide the chat box button",
        "No controller in the chat box: start activities with the /$COMMAND command, or from a call.",
        false,
    )
    val callHidden = FixOption(
        "activitiesCallButtonHidden",
        "Hide the call buttons",
        "No controller in the call controls or the call screen's top bar. Activities can still be started from the " +
            "chat box or a voice channel's sheet.",
        false,
    )

    override val fixOptions get() = listOf(chatHidden, callHidden)

    override val alsoReplaces get() = listOf("ActivitiesV2")

    private var commandOn = false

    /** Applied at once (from the settings or the long-press sheet), without restarting: a running activity stays. */
    override fun onOptionChanged(option: FixOption) {
        updateCommand()
        refreshChatButtons()
        val hideCall = isOptionOn(callHidden)
        for (ref in controlsButtons) {
            val button = ref.get() ?: continue
            button.visibility = if (!hideCall && controlsUsable[button] == true) View.VISIBLE else View.GONE
        }
        OpenActivities.front()?.findViewById<Toolbar>(Utils.getResId("action_bar_toolbar", "id"))?.menu
            ?.findItem(menuItemId)?.isVisible = !hideCall
    }

    fun setOption(option: FixOption, on: Boolean) {
        settings.setBool(option.key, on)
        onOptionChanged(option)
    }

    /** /activities, while the chat box button is hidden. */
    private fun updateCommand() {
        val wanted = isOptionOn(chatHidden)
        if (wanted == commandOn) return
        commandOn = wanted
        if (!wanted) {
            plugin.commandsApi.unregisterCommand(COMMAND)
            return
        }
        plugin.commandsApi.registerCommand(COMMAND, "Start or join an activity in this channel") { ctx ->
            if (!ActivityLauncher.canPlayIn(ctx.channelId)) {
                CommandsAPI.CommandResult("Activities can't be played here.", null, false)
            } else {
                val context = ctx.context
                val channelId = ctx.channelId
                Utils.mainThread.post { openSheet(context, channelId) }
                CommandsAPI.CommandResult(null, null, false)
            }
        }
    }

    /** Holding any Activities button: the sheet to hide them. */
    private val longPress = View.OnLongClickListener { view ->
        val screen = ChannelListParts.activityOf(view.context) ?: OpenActivities.front() as? FragmentActivity
        screen?.let { ActivityButtonsSheet(this).show(it.supportFragmentManager, "FixesActivityButtons") }
        screen != null
    }

    override fun start(context: Context) {
        ActivityInstances.start()
        updateCommand()

        patcher.patch(
            WidgetVoiceBottomSheet::class.java.getDeclaredMethod("onViewCreated", View::class.java, Bundle::class.java),
            Hook { call ->
                try {
                    addSheetButton(call.thisObject as WidgetVoiceBottomSheet, call.args[0] as View)
                } catch (e: Throwable) {
                    logger.error("Couldn't add Activities to the voice sheet", e)
                }
            },
        )

        // The call screen sets its toolbar's menu each time its state changes; the item is added each time after.
        patcher.patch(
            AppFragment::class.java.getDeclaredMethod(
                "setActionBarOptionsMenu",
                Int::class.javaPrimitiveType!!,
                rx.functions.Action2::class.java,
                rx.functions.Action1::class.java,
            ),
            Hook { call ->
                val screen = call.thisObject as? WidgetCallFullscreen ?: return@Hook
                try {
                    addMenuItem(screen, call.result as Toolbar? ?: return@Hook)
                } catch (e: Throwable) {
                    logger.error("Couldn't add Activities to the call screen", e)
                }
            },
        )

        // The call controls at the bottom of the call screen; their public configureUI runs on every call change.
        patcher.patch(
            VoiceControlsSheetView::class.java.declaredMethods.first { it.name.startsWith("configureUI") },
            Hook { call ->
                try {
                    configureControlsButton(call.thisObject as VoiceControlsSheetView, call.args[0] as? CallModel ?: return@Hook)
                } catch (e: Throwable) {
                    logger.error("Couldn't add Activities to the call controls", e)
                }
            },
        )

        patcher.patch(
            FlexInputFragment::class.java.getDeclaredMethod("onViewCreated", View::class.java, Bundle::class.java),
            Hook { call ->
                try {
                    addChatButton(call.args[0] as View)
                } catch (e: Throwable) {
                    logger.error("Couldn't add Activities to the chat box", e)
                }
            },
        )
        // Shown only where activities can be played, which changes with the channel and its permissions.
        val refresh = Runnable { refreshChatButtons() }
        val later: Any.() -> Unit = {
            Utils.mainThread.removeCallbacks(refresh)
            Utils.mainThread.post(refresh)
        }
        subscriptions.add(StoreStream.getChannelsSelected().observeSelectedChannel().subscribe(later))
        subscriptions.add(StoreStream.getPermissions().observePermissionsForAllChannels().subscribe(later))

        patcher.patch(
            AppTransitionActivity::class.java.getDeclaredMethod("onBackPressed"),
            PreHook { call -> if (ActivityWindow.handleBack(call.thisObject as AppTransitionActivity)) call.result = null },
        )
    }

    override fun stop(context: Context) {
        subscriptions.forEach { it.unsubscribe() }
        subscriptions.clear()
        if (commandOn) plugin.commandsApi.unregisterCommand(COMMAND)
        commandOn = false
        ActivityLauncher.stopWaiting()
        ActivityWindow.close(leave = true)
        ActivityInstances.stop()
        for (button in sheetButtons.values) button.get()?.let { (it.parent as? ViewGroup)?.removeView(it) }
        sheetButtons.clear()
        for (chat in chatButtons) {
            chat.gift.viewTreeObserver.takeIf { it.isAlive }?.removeOnGlobalLayoutListener(chat.listener)
            (chat.button.parent as? ViewGroup)?.removeView(chat.button)
        }
        chatButtons.clear()
        for (ref in controlsButtons) ref.get()?.let { button ->
            (button.parent as? ViewGroup)?.let { row ->
                row.removeOnLayoutChangeListener(rowFitter)
                row.removeView(button)
            }
        }
        controlsButtons.clear()
        // The call screen's item goes away the next time it sets its menu.
        (OpenActivities.front()?.findViewById<Toolbar>(Utils.getResId("action_bar_toolbar", "id")))?.menu?.removeItem(menuItemId)
    }

    private fun openSheet(context: Context, channelId: Long) {
        val screen = ChannelListParts.activityOf(context) ?: OpenActivities.front() as? FragmentActivity ?: return
        ActivitiesSheet(channelId).show(screen.supportFragmentManager, "FixesActivities")
    }

    // region voice sheet

    /** A copy of the header's Invite button, with a controller, left of Deafen. */
    private fun addSheetButton(sheet: WidgetVoiceBottomSheet, root: View) {
        val deafen = root.findViewById<View>(Utils.getResId("voice_bottom_sheet_header_deafen", "id")) ?: return
        val header = deafen.parent as? ConstraintLayout ?: return
        if (header.findViewById<View>(sheetButtonId) != null) return
        val template = LayoutInflater.from(header.context)
            .inflate(Utils.getResId("layout_voice_bottom_sheet_header", "layout"), null) as ViewGroup
        val button = template.findViewById<ImageView>(Utils.getResId("voice_bottom_sheet_header_invite", "id")) ?: return
        // Its own params, from the template: a copied ConstraintLayout.LayoutParams would share the source's widget.
        val params = button.layoutParams as ConstraintLayout.LayoutParams
        (button.parent as ViewGroup).removeView(button)
        params.rightToLeft = deafen.id
        params.rightToRight = ConstraintLayout.LayoutParams.UNSET
        params.rightMargin = (deafen.layoutParams as? ViewGroup.MarginLayoutParams)?.rightMargin ?: params.rightMargin
        params.marginEnd = params.rightMargin
        button.id = sheetButtonId
        val icon = Utils.getResId("ic_controller_24dp", "drawable")
        if (icon != 0) button.setImageResource(icon)
        button.contentDescription = "Activities"
        button.setOnClickListener { view -> openSheet(view.context, WidgetVoiceBottomSheet.`access$getChannelId$p`(sheet)) }
        button.setOnLongClickListener(longPress)
        header.addView(button, params)
        // The title stops before the buttons: the barrier it ends at has to include this one.
        header.findViewById<Barrier>(Utils.getResId("title_text_barrier", "id"))?.let { barrier ->
            barrier.referencedIds = barrier.referencedIds + sheetButtonId
        }
        sheetButtons[sheet] = WeakReference(button)
    }

    // endregion

    // region call screen

    /**
     * A round Activities button in the call controls (camera, audio, mute, ..., disconnect), before Disconnect, like
     * newer Discord's: a copy of the controls' own Invite button, colored like a button that isn't on.
     */
    private fun configureControlsButton(view: VoiceControlsSheetView, call: CallModel) {
        val mute = view.findViewById<View>(Utils.getResId("mute_button", "id")) ?: return
        val row = mute.parent as? ViewGroup ?: return
        var button = row.findViewById<ImageView>(controlsButtonId)
        if (button == null) {
            val holder = FrameLayout(view.context)
            LayoutInflater.from(view.context).inflate(Utils.getResId("voice_controls_sheet_view", "layout"), holder, true)
            button = holder.findViewById(Utils.getResId("invite_button", "id")) ?: return
            (button.parent as ViewGroup).removeView(button)
            button.id = controlsButtonId
            button.contentDescription = "Activities"
            val icon = Utils.getResId("ic_controller_24dp", "drawable")
            if (icon != 0) button.setImageResource(icon)
            val disconnect = view.findViewById<View>(Utils.getResId("disconnect_button", "id"))
            val index = row.indexOfChild(disconnect)
            row.addView(button, if (index >= 0) index else row.childCount)
            controlsButtons.add(WeakReference(button))
            row.addOnLayoutChangeListener(rowFitter)
        }
        button.backgroundTintList = ColorStateList.valueOf(ColorCompat.getColor(view.context, Utils.getResId("white_alpha_24", "color")))
        button.imageTintList = ColorStateList.valueOf(Color.WHITE)
        val channelId = call.channel.k()
        val usable = call.isConnected && ActivityLauncher.canPlayIn(channelId)
        controlsUsable[button] = usable
        button.visibility = if (usable && !isOptionOn(callHidden)) View.VISIBLE else View.GONE
        button.setOnClickListener { v -> openSheet(v.context, channelId) }
        button.setOnLongClickListener(longPress)
    }

    /**
     * The controls' 60dp buttons are 12dp apart, so another one can push the outer ones off a narrow screen. When the
     * row is wider than its space, the gaps get smaller, down to 4dp. (The soundboard shrinks the buttons too.)
     */
    private val rowFitter = View.OnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
        val row = v as ViewGroup
        val parent = row.parent as? View ?: return@OnLayoutChangeListener
        val available = parent.width - parent.paddingLeft - parent.paddingRight
        if (available <= 0) return@OnLayoutChangeListener
        var used = 0
        var shown = 0
        var i = 0
        while (i < row.childCount) {
            val child = row.getChildAt(i++)
            if (child.visibility == View.GONE) continue
            val params = child.layoutParams as? ViewGroup.MarginLayoutParams
            used += child.measuredWidth + (params?.leftMargin ?: 0) + (params?.rightMargin ?: 0)
            shown++
        }
        if (shown == 0 || used <= available) return@OnLayoutChangeListener
        var widths = 0
        i = 0
        while (i < row.childCount) row.getChildAt(i++).takeIf { it.visibility != View.GONE }?.let { widths += it.measuredWidth }
        val gap = Math.max(ThemeUi.dp(row.context, 4), (available - widths) / (2 * shown))
        row.post {
            var j = 0
            while (j < row.childCount) {
                val child = row.getChildAt(j++)
                val params = child.layoutParams as? ViewGroup.MarginLayoutParams ?: continue
                if (params.leftMargin == gap && params.rightMargin == gap) continue
                params.leftMargin = gap
                params.rightMargin = gap
                child.layoutParams = params
            }
        }
    }

    /** An Activities item in the call screen's toolbar, drawn like its others (a white icon on a dark circle). */
    private fun addMenuItem(screen: WidgetCallFullscreen, toolbar: Toolbar) {
        val menu = toolbar.menu ?: return
        if (menu.findItem(menuItemId) != null || isOptionOn(callHidden)) return
        val channelId = WidgetCallFullscreen.`access$getChannelId`(screen)
        val item = menu.add(Menu.NONE, menuItemId, Menu.NONE, "Activities")
        // Always in the bar: it's full, so "if room" put it out of sight in the overflow.
        item.setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_ALWAYS)
        resources?.let { own ->
            val id = own.getIdentifier("ic_call_toolbar_activities", "drawable", "com.github.yutaplug.fixes")
            if (id != 0) item.icon = ResourcesCompat.getDrawable(own, id, null)
        }
        logger.debug("Added Activities to the call screen's toolbar ($channelId)")
        item.setOnMenuItemClickListener {
            openSheet(toolbar.context, channelId)
            true
        }
    }

    // endregion

    // region chat box

    /**
     * A copy of the chat box's gift button, with a controller, right after it. Discord hides its buttons on the left
     * while you type (the arrow shows instead); this one follows the gift button's visibility, where activities can
     * be played.
     */
    private fun addChatButton(root: View) {
        val gift = root.findViewById<View>(Utils.getResId("gift_btn", "id")) ?: return
        val row = gift.parent as? LinearLayout ?: return
        if (row.findViewById<View>(chatButtonId) != null) return
        val template = LayoutInflater.from(root.context).inflate(Utils.getResId("flex_input_widget", "layout"), null)
        val button = template.findViewById<ImageView>(Utils.getResId("gift_btn", "id")) ?: return
        val params = button.layoutParams
        (button.parent as ViewGroup).removeView(button)
        button.id = chatButtonId
        val icon = Utils.getResId("ic_controller_24dp", "drawable")
        if (icon != 0) button.setImageResource(icon)
        button.contentDescription = "Activities"
        button.setOnLongClickListener(longPress)
        button.setOnClickListener { view ->
            StoreStream.getChannelsSelected().selectedChannel?.k()?.let { openSheet(view.context, it) }
        }
        row.addView(button, row.indexOfChild(gift) + 1, params)
        lateinit var chat: ChatButton
        val listener = ViewTreeObserver.OnGlobalLayoutListener { refresh(chat) }
        chat = ChatButton(button, gift, listener)
        gift.viewTreeObserver.addOnGlobalLayoutListener(listener)
        chatButtons.removeAll { !it.button.isAttachedToWindow && it.button.parent == null }
        chatButtons.add(chat)
        refresh(chat)
    }

    private fun refreshChatButtons() {
        for (chat in chatButtons) refresh(chat)
    }

    private fun refresh(chat: ChatButton) {
        val channelId = StoreStream.getChannelsSelected().selectedChannel?.k()
        // The gift button is hidden while typing, or by Hide gift button: then the left buttons are collapsed or
        // Discord's own gallery button tells whether they show.
        val gallery = (chat.gift.parent as? ViewGroup)?.findViewById<View>(Utils.getResId("gallery_btn", "id"))
        val leftShown = (gallery ?: chat.gift).visibility == View.VISIBLE
        val wanted = if (!isOptionOn(chatHidden) && leftShown && channelId != null && ActivityLauncher.canPlayIn(channelId)) View.VISIBLE else View.GONE
        if (chat.button.visibility != wanted) chat.button.visibility = wanted
    }

    // endregion

    private companion object {
        const val COMMAND = "activities"
    }
}
