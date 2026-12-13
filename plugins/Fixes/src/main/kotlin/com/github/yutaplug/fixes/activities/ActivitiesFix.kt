package com.github.yutaplug.fixes.activities

import android.content.Context
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.constraintlayout.widget.Barrier
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.aliucord.Utils
import com.aliucord.api.CommandsAPI
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.aliucord.utils.RxUtils.subscribe
import com.discord.app.AppTransitionActivity
import com.discord.stores.StoreStream
import com.discord.widgets.voice.controls.VoiceControlsSheetView
import com.discord.widgets.voice.model.CallModel
import com.discord.widgets.voice.sheet.WidgetVoiceBottomSheet
import com.github.yutaplug.fixes.newthemes.ChatBoxLook
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.OpenActivities
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.channellist.ChannelListParts
import com.github.yutaplug.fixes.frecents.FrecencyStore
import com.lytefast.flexinput.fragment.FlexInputFragment
import com.lytefast.flexinput.viewmodel.FlexInputState
import rx.Subscription
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.WeakHashMap

/**
 * Newer Discord's app launcher ([AppLauncherSheet]: apps, their commands and activities in one sheet), and activities
 * (games and apps played together, like Wordle), which 126.21 can't run. The launcher opens from a compass button in
 * the chat box and an Apps tab in its + menu; in a call, a controller (a row in the call controls' list, a button in a
 * voice channel's sheet) opens it with activities only (text channels and DMs play them in the chat, voice channels
 * in the call). The activity plays in [ActivityWindow], full size or minimized to a small window while you use the app.
 */
internal class ActivitiesFix :
    Fix(
        "Activities",
        "Apps and activities",
        "Newer Discord's app launcher: tap the compass in the chat box (or Apps in its + menu) for your recent " +
            "commands, this server's apps and Discord's app directory, and play activities like Wordle with others, " +
            "also from a call or a voice channel's sheet. Minimize an activity to keep using the app while it runs " +
            "in a small window.",
    ) {
    private val sheetButtons = WeakHashMap<WidgetVoiceBottomSheet, WeakReference<View>>()
    private val sheetButtonId = View.generateViewId()
    private val chatButtonId = View.generateViewId()
    private val controlsRowId = View.generateViewId()

    /** The rows added to the call controls' expanded lists, to update and take out again. */
    private val controlsRows: MutableSet<TextView> = Collections.newSetFromMap(WeakHashMap())

    /** A chat box's button, with the Discord button whose visibility it follows (the gallery button, else gift). */
    private class ChatButton(val button: View, val leader: View)

    /**
     * The chat box buttons, held weakly: the views hold each other only, so a closed chat screen is freed. Held
     * strongly, every chat screen Discord ever made stayed in memory, since a dead screen's button keeps its parent.
     */
    private val chatButtons = ArrayList<WeakReference<ChatButton>>()
    private val subscriptions = ArrayList<Subscription>()

    /** Whether each call controls row would show if not hidden (connected, where activities can be played). */
    private val controlsUsable = WeakHashMap<TextView, Boolean>()

    val chatHidden = FixOption(
        "activitiesChatButtonHidden",
        "Hide the chat box button",
        "No compass in the chat box: open the app launcher with the /$COMMAND command, or the + menu's Apps tab.",
        false,
    )
    val callHidden = FixOption(
        "activitiesCallButtonHidden",
        "Hide the call button",
        "No Activities row in the call controls' list (with Deafen and Invite). Activities can still be started " +
            "from the chat box or a voice channel's sheet.",
        false,
    )

    val pickerHidden = FixOption(
        "activitiesPickerTabHidden",
        "Hide the + menu tab",
        "No Apps tab in the chat box's + menu, next to the gallery, files, camera and polls. Applies the next " +
            "time the menu opens.",
        false,
    )

    override val fixOptions get() = listOf(chatHidden, callHidden, pickerHidden)

    override val alsoReplaces get() = listOf("ActivitiesV2")

    private var commandOn = false

    /** Applied at once (from the settings or the long-press sheet), without restarting: a running activity stays. */
    override fun onOptionChanged(option: FixOption) {
        updateCommand()
        refreshChatButtons()
        val hideCall = isOptionOn(callHidden)
        for (row in controlsRows) {
            row.visibility = if (!hideCall && controlsUsable[row] == true) View.VISIBLE else View.GONE
        }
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
        plugin.commandsApi.registerCommand(COMMAND, "Open the app launcher: apps, commands and activities") { ctx ->
            val context = ctx.context
            val channelId = ctx.channelId
            Utils.mainThread.post { openSheet(context, channelId) }
            CommandsAPI.CommandResult(null, null, false)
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
        ActivityLauncher.follow()
        PickerTab.install(this)
        CommandPicker.start(patcher)
        FrecencyStore.start(id)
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

        // The call controls at the bottom of the call screen; their public configureUI runs on every call change.
        patcher.patch(
            VoiceControlsSheetView::class.java.declaredMethods.first { it.name.startsWith("configureUI") },
            Hook { call ->
                try {
                    configureControlsRow(call.thisObject as VoiceControlsSheetView, call.args[0] as? CallModel ?: return@Hook)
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
        // Discord's chat box state handler shows or hides its left buttons (gallery, gift) as you start or stop typing.
        // Following it right there hides this button in the same layout pass: following the next layout instead
        // drew one frame with the text after the button, then the text jumped left.
        val stateHandler = Class.forName(FlexInputFragment::class.java.name + "\$d")
        patcher.patch(
            stateHandler.declaredMethods.firstOrNull { it.name == "invoke" && it.parameterTypes.singleOrNull() == Any::class.java }
                ?: stateHandler.getDeclaredMethod("invoke", FlexInputState::class.java),
            Hook { refreshChatButtons() },
        )

        // Shown in chats, which changes with the channel.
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
        CommandPicker.stop()
        FrecencyStore.stop(id)
        LauncherApi.clear()
        for (button in sheetButtons.values) button.get()?.let { (it.parent as? ViewGroup)?.removeView(it) }
        sheetButtons.clear()
        for (chat in chatButtons.mapNotNull { it.get() }) (chat.button.parent as? ViewGroup)?.removeView(chat.button)
        chatButtons.clear()
        for (row in controlsRows) (row.parent as? ViewGroup)?.removeView(row)
        controlsRows.clear()
    }

    fun openSheetFrom(screen: FragmentActivity, channelId: Long) {
        AppLauncherSheet(channelId).show(screen.supportFragmentManager, "FixesAppLauncher")
    }

    private fun openSheet(context: Context, channelId: Long) {
        val screen = ChannelListParts.activityOf(context) ?: OpenActivities.front() as? FragmentActivity ?: return
        AppLauncherSheet(channelId).show(screen.supportFragmentManager, "FixesAppLauncher")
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

    // region call controls

    /**
     * An Activities row in the call controls' expanded list (Screen Share, Deafen, ..., Invite), right after Invite: a
     * copy of the Invite row from a fresh inflation of the controls, so it has the list's padding, font and white icon.
     */
    private fun configureControlsRow(view: VoiceControlsSheetView, call: CallModel) {
        val invite = view.findViewById<View>(Utils.getResId("invite_secondary_button", "id")) ?: return
        val list = invite.parent as? ViewGroup ?: return
        var row = list.findViewById<TextView>(controlsRowId)
        if (row == null) {
            val holder = FrameLayout(view.context)
            LayoutInflater.from(view.context).inflate(Utils.getResId("voice_controls_sheet_view", "layout"), holder, true)
            row = holder.findViewById(Utils.getResId("invite_secondary_button", "id")) ?: return
            (row.parent as ViewGroup).removeView(row)
            row.id = controlsRowId
            row.text = "Activities"
            val icon = Utils.getResId("ic_controller_24dp", "drawable")
            // The row's layout tints its icon white, and AppCompat reapplies that tint to a drawable set later.
            if (icon != 0) {
                row.setCompoundDrawablesRelativeWithIntrinsicBounds(ContextCompat.getDrawable(row.context, icon), null, null, null)
            }
            list.addView(row, list.indexOfChild(invite) + 1)
            controlsRows.add(row)
        }
        val channelId = call.channel.k()
        val usable = call.isConnected && ActivityLauncher.canPlayIn(channelId)
        controlsUsable[row] = usable
        row.visibility = if (usable && !isOptionOn(callHidden)) View.VISIBLE else View.GONE
        row.setOnClickListener { v -> openSheet(v.context, channelId) }
        row.setOnLongClickListener(longPress)
    }

    // endregion

    // region chat box

    /**
     * A copy of the chat box's gift button, with a compass (newer Discord's Apps button), right after it. Discord hides
     * its buttons on the left while you type (the arrow shows instead); this one hides with them. Shown in chats, not
     * in voice channels (their activities are started from the call).
     */
    private fun addChatButton(root: View) {
        val gift = root.findViewById<View>(Utils.getResId("gift_btn", "id")) ?: return
        val row = gift.parent as? LinearLayout ?: return
        if (row.findViewById<View>(chatButtonId) != null) return
        val template = LayoutInflater.from(root.context).inflate(Utils.getResId("flex_input_widget", "layout"), null)
        val button = template.findViewById<ImageView>(Utils.getResId("gift_btn", "id")) ?: return
        val params = button.layoutParams
        (button.parent as ViewGroup).removeView(button)
        ChatBoxLook.dress(button)
        button.id = chatButtonId
        val icon = Utils.getResId("ic_compass", "drawable")
        if (icon != 0) button.setImageResource(icon)
        // The compass is drawn at 20dp, the chat box's other icons at 24dp: the button gets their size (24dp and its 8dp
        // padding), and the icon is scaled up to fill it.
        button.scaleType = ImageView.ScaleType.FIT_CENTER
        val side = ThemeUi.dp(root.context, 40)
        params.width = side
        params.height = side
        button.contentDescription = "Apps"
        button.setOnLongClickListener(longPress)
        button.setOnClickListener { view ->
            StoreStream.getChannelsSelected().selectedChannel?.k()?.let { openSheet(view.context, it) }
        }
        row.addView(button, row.indexOfChild(gift) + 1, params)
        val chat = ChatButton(button, row.findViewById(Utils.getResId("gallery_btn", "id")) ?: gift)
        chatButtons.removeAll { it.get() == null }
        chatButtons.add(WeakReference(chat))
        refresh(chat)
    }

    private fun refreshChatButtons() {
        for (ref in chatButtons) ref.get()?.let { refresh(it) }
    }

    private fun refresh(chat: ChatButton) {
        val channelId = StoreStream.getChannelsSelected().selectedChannel?.k()
        // Discord hides its left buttons while you type (the gallery button tells, since Hide gift button may hide
        // the gift button by itself).
        val leftShown = chat.leader.visibility == View.VISIBLE
        val wanted = if (!isOptionOn(chatHidden) && leftShown && channelId != null && !ActivityLauncher.needsCall(channelId)) View.VISIBLE else View.GONE
        if (chat.button.visibility != wanted) chat.button.visibility = wanted
    }

    // endregion

    private companion object {
        const val COMMAND = "apps"
    }
}
