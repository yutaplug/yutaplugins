package com.github.yutaplug.fixes.voicemessages

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Gravity
import android.view.ViewTreeObserver
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RelativeLayout
import com.aliucord.api.CommandsAPI
import com.aliucord.utils.RxUtils.subscribe
import rx.Subscription
import com.github.yutaplug.fixes.newthemes.ChatBoxLook
import com.github.yutaplug.fixes.FixChoice
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.OpenActivities
import com.github.yutaplug.fixes.ThemeUi
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.api.channel.Channel
import com.discord.stores.StoreStream
import com.github.yutaplug.fixes.ChatBoxScroll
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.channellist.ChannelListParts
import com.github.yutaplug.fixes.modernlayout.ChatBoxCard
import com.github.yutaplug.fixes.modernlayout.ModernChatBoxFix
import com.github.yutaplug.fixes.readonlykeyboard.FlexInputUpdates
import com.lytefast.flexinput.fragment.FlexInputFragment
import java.lang.ref.WeakReference

/**
 * Voice messages, like newer Discord: a microphone button next to the chat box's attachment button opens a sheet to
 * record one or to turn an audio file into one. They're sent as real voice messages (the IS_VOICE_MESSAGE flag, with
 * a duration and waveform), as replies when you're replying. The button only shows where you can send voice messages.
 */
internal class VoiceMessagesFix :
    Fix(
        "VoiceMessages",
        "Voice messages",
        "Adds a microphone button next to the chat box: record a voice message, or send an audio file as one.",
    ) {
    private val outsideId = View.generateViewId()
    private val insideId = View.generateViewId()

    val holdOption = FixOption(
        "voiceHoldToRecord",
        "Hold to record",
        "Like Discord's newer apps: hold the microphone button to record and let go to send. Slide left to cancel. " +
            "A tap still opens the voice message sheet.",
        false,
    )

    val previewOption = FixOption(
        "voicePreviewButton",
        "Preview button",
        "Adds a Preview button while recording, to listen to your message before you send or delete it.",
        true,
    )

    val listenOption = FixOption(
        "voiceHoldListen",
        "Listen before sending",
        "With Hold to record, letting go opens the recording so you can listen to it, then send or delete it, instead " +
            "of sending it right away.",
        false,
    )

    val insideOption = FixOption(
        "voiceButtonInside",
        "Button inside the chat box",
        "Shows the microphone inside the chat box, next to the emoji button, instead of to its right.",
        false,
    )
    val hiddenOption = FixOption(
        "voiceButtonHidden",
        "Hide the button",
        "No microphone button: send voice messages with the /$COMMAND command instead.",
        false,
    )

    override val fixOptions get() = listOf(previewOption, holdOption, listenOption, insideOption, hiddenOption)

    private val modernChatBox by lazy { plugin.fixes.firstOrNull { it is ModernChatBoxFix } }

    override fun blockedReason(option: FixOption): String? =
        if (option === insideOption && modernChatBox?.started == true) {
            "Modern chat box is on, so the microphone is always inside the chat box."
        } else {
            null
        }

    val qualityChoice = FixChoice(
        "voiceMessageQuality",
        "Quality",
        "How good voice messages sound. Higher quality makes bigger files, so the longest message gets shorter " +
            "(to stay under Discord's 10 MB upload limit).",
        listOf(
            "Standard (32 kbps, like Discord's apps)" to "32",
            "High (64 kbps)" to "64",
            "Very high (96 kbps)" to "96",
        ),
        VoiceFormat.DEFAULT_KBPS.toString(),
    )

    override val fixChoices get() = listOf(qualityChoice)

    /** The quality applies to the next recording or file, so the fix doesn't need to restart. */
    override fun onChoiceChanged(choice: FixChoice) = applyQuality()

    private fun applyQuality() {
        VoiceFormat.kbps = choiceOf(qualityChoice).toIntOrNull() ?: VoiceFormat.DEFAULT_KBPS
    }

    /** Each chat box's buttons, kept to update them when an option changes and to remove them on stop. */
    private class ChatBox(
        val bar: RelativeLayout,
        val input: View,
        val send: View,
        val outside: View,
        val inside: View,
        val listener: ViewTreeObserver.OnGlobalLayoutListener,
        val edge: RightEdgeButtons,
    )

    private val boxes = ArrayList<WeakReference<ChatBox>>()
    private val hold = HoldToRecord(this)

    /** A recording held on a button that leaves the screen (the chat closed or was rebuilt) is thrown away. */
    private val detach = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(view: View) {}

        override fun onViewDetachedFromWindow(view: View) = hold.abandon()
    }
    private var commandOn = false

    override fun start(context: Context) {
        applyQuality()
        patcher.patch(
            FlexInputFragment::class.java.getDeclaredMethod("onViewCreated", View::class.java, Bundle::class.java),
            Hook { call ->
                try {
                    addButtons(call.args[0] as View)
                } catch (e: Throwable) {
                    logger.error("Couldn't add the voice message button", e)
                }
            },
        )
        // In the same go as Discord shows or hides Send, so the row is laid out once, with everything in place. Only
        // following that layout was too late: Android was then moving the emoji button to where it would be without
        // the microphone's change, and only put it right, with a jump, once that animation was over.
        patcher.patch(
            FlexInputUpdates.configureUI,
            Hook { call ->
                try {
                    val bar = (FlexInputUpdates.fragmentOf(call.thisObject)?.view ?: return@Hook)
                        .findViewById<View>(outsideId)?.parent ?: return@Hook
                    for (ref in boxes) ref.get()?.let { if (it.bar === bar) update(it) }
                } catch (e: Throwable) {
                    logger.error("Couldn't update the voice message button", e)
                }
            },
        )
        updateCommand()
        // The channel and its permissions can change (or arrive after the chat box was laid out) without a layout
        // pass, which is the only other time the buttons are checked.
        val refresh = Runnable { for (ref in boxes) ref.get()?.let { update(it) } }
        val later: Any.() -> Unit = {
            Utils.mainThread.removeCallbacks(refresh)
            Utils.mainThread.post(refresh)
        }
        subscriptions.add(StoreStream.getChannelsSelected().observeSelectedChannel().subscribe(later))
        subscriptions.add(StoreStream.getPermissions().observePermissionsForAllChannels().subscribe(later))
    }

    private val subscriptions = ArrayList<Subscription>()

    override fun stop(context: Context) {
        hold.abandon()
        subscriptions.forEach { it.unsubscribe() }
        subscriptions.clear()
        for (ref in boxes) {
            val box = ref.get() ?: continue
            box.bar.viewTreeObserver.takeIf { it.isAlive }?.removeOnGlobalLayoutListener(box.listener)
            box.edge.stop()
            placeInput(box, false)
            (box.outside.parent as? ViewGroup)?.removeView(box.outside)
            (box.inside.parent as? ViewGroup)?.removeView(box.inside)
        }
        boxes.clear()
        if (commandOn) plugin.commandsApi.unregisterCommand(COMMAND)
        commandOn = false
        micLauncher?.unregister()
        pickLauncher?.unregister()
    }

    /** The options apply at once (from the settings or the sheet), without restarting the fix. */
    override fun onOptionChanged(option: FixOption) {
        updateCommand()
        for (ref in boxes) ref.get()?.let { update(it) }
    }

    fun setChoice(choice: FixChoice, value: String) {
        settings.setString(choice.key, value)
        onChoiceChanged(choice)
    }

    fun setOption(option: FixOption, on: Boolean) {
        settings.setBool(option.key, on)
        onOptionChanged(option)
    }

    // region buttons

    /**
     * Two microphone buttons per chat box, one shown at a time (or none):
     * - outside, right of the chat box where Send goes: a copy of the chat box's gift button (Discord's round
     *   button), in place of Send while there's nothing to send;
     * - inside, next to the emoji button: a copy of that button (no background).
     * Both hide while Send shows (typing, attachments), and where voice messages can't be sent.
     */
    private fun addButtons(root: View) {
        val input = root.findViewById<View>(Utils.getResId("main_input_container", "id")) ?: return
        val bar = input.parent as? RelativeLayout ?: return
        if (bar.findViewById<View>(outsideId) != null) return
        val send = bar.findViewById<View>(Utils.getResId("send_btn_container", "id")) ?: return
        val emoji = input.findViewById<View>(Utils.getResId("expression_btn_container", "id"))
        val template = LayoutInflater.from(root.context).inflate(Utils.getResId("flex_input_widget", "layout"), null)

        val outside = template.findViewById<ImageView>(Utils.getResId("gift_btn", "id")) ?: return
        (outside.parent as ViewGroup).removeView(outside)
        ChatBoxLook.dress(outside)
        val inside = template.findViewById<ImageView>(Utils.getResId("expression_btn", "id")) ?: return
        (inside.parent as ViewGroup).removeView(inside)
        val context = root.context
        for ((button, id) in listOf(outside to outsideId, inside to insideId)) {
            button.id = id
            button.setImageResource(Utils.getResId("ic_mic_grey_24dp", "drawable"))
            button.contentDescription = "Voice Message"
            button.visibility = View.GONE
            button.setOnClickListener { view -> openSheet(view.context, null) }
            // Does nothing until "Hold to record" is on, so the option applies at once.
            button.setOnTouchListener(hold)
            button.addOnAttachStateChangeListener(detach)
        }
        bar.addView(
            outside,
            RelativeLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                addRule(RelativeLayout.ALIGN_PARENT_RIGHT)
                addRule(RelativeLayout.CENTER_VERTICAL)
                setMargins(0, ThemeUi.dp(context, 8), ThemeUi.dp(context, 12), ThemeUi.dp(context, 8))
            },
        )
        // Right of the emoji button, snug: the emoji button's own padding is the gap between them, so this one only
        // keeps padding above and below (for its touch area) and a little on the right before the box's edge.
        val inputRow = input as ViewGroup
        inside.minimumWidth = 0
        inside.minimumHeight = 0
        inside.setPaddingRelative(0, ThemeUi.dp(context, 8), ThemeUi.dp(context, 4), ThemeUi.dp(context, 8))
        ChatBoxScroll.keepRight(inputRow)
        inputRow.addView(
            inside,
            if (emoji != null) inputRow.indexOfChild(emoji) + 1 else inputRow.childCount,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.CENTER_VERTICAL
            },
        )

        lateinit var box: ChatBox
        val listener = ViewTreeObserver.OnGlobalLayoutListener { update(box) }
        val edge = RightEdgeButtons(bar, inputRow)
        edge.start()
        box = ChatBox(bar, input, send, outside, inside, listener, edge)
        bar.viewTreeObserver.addOnGlobalLayoutListener(listener)
        boxes.removeAll { it.get() == null }
        boxes.add(WeakReference(box))
        update(box)
    }

    private fun update(box: ChatBox) {
        val usable = !isOptionOn(hiddenOption) && box.send.visibility != View.VISIBLE &&
            canSendVoice(StoreStream.getChannelsSelected().selectedChannel)
        // Modern chat box has its own place for it.
        val inside = isOptionOn(insideOption) && ChatBoxCard.of(box.bar) == null
        show(box.outside, usable && !inside)
        show(box.inside, usable && inside)
        placeInput(box, usable && !inside)
    }

    private fun show(view: View, visible: Boolean) {
        val wanted = if (visible) View.VISIBLE else View.GONE
        if (view.visibility != wanted) view.visibility = wanted
    }

    /** The chat box ends at the outside button while it shows, else at Send (Discord's own rule). */
    private fun placeInput(box: ChatBox, beforeOutside: Boolean) {
        val params = box.input.layoutParams as? RelativeLayout.LayoutParams ?: return
        val anchor = if (beforeOutside) outsideId else box.send.id
        if (params.rules[RelativeLayout.LEFT_OF] == anchor) return
        params.addRule(RelativeLayout.LEFT_OF, anchor)
        box.input.layoutParams = params
    }

    private fun openSheet(context: Context, channelId: Long?) {
        val id = channelId ?: StoreStream.getChannelsSelected().selectedChannel?.k() ?: return
        val activity = ChannelListParts.activityOf(context) ?: OpenActivities.front() as? FragmentActivity ?: return
        VoiceSheet.show(this, id, activity)
    }

    /** /voice, while the button is hidden. */
    private fun updateCommand() {
        val wanted = isOptionOn(hiddenOption)
        if (wanted == commandOn) return
        commandOn = wanted
        if (!wanted) {
            plugin.commandsApi.unregisterCommand(COMMAND)
            return
        }
        plugin.commandsApi.registerCommand(COMMAND, "Record a voice message or send an audio file as one") { ctx ->
            val channel = StoreStream.getChannels().getChannel(ctx.channelId)
            if (channel == null || !canSendVoice(channel)) {
                CommandsAPI.CommandResult("You can't send voice messages here.", null, false)
            } else {
                val context = ctx.context
                Utils.mainThread.post { openSheet(context, channel.k()) }
                CommandsAPI.CommandResult(null, null, false)
            }
        }
    }

    /** DMs always; in servers, Send Messages (in Threads), Attach Files and Send Voice Messages. */
    private fun canSendVoice(channel: Channel?): Boolean {
        channel ?: return false
        if (channel.i() == 0L) return true
        val permissions = StoreStream.getPermissions().permissionsByChannel
        val own = permissions[channel.k()] ?: permissions[channel.u()] ?: return false
        // Admins and owners get 126.21's "all permissions" value, which predates Send Voice Messages.
        if (own and ADMINISTRATOR != 0L) return true
        val send = if (channel.D() in THREAD_TYPES) SEND_IN_THREADS else SEND_MESSAGES
        val needed = send or ATTACH_FILES or SEND_VOICE_MESSAGES
        return own and needed == needed
    }

    // endregion

    // region permission and picker

    private var micLauncher: ActivityResultLauncher<String>? = null
    private var pickLauncher: ActivityResultLauncher<String>? = null

    /**
     * Runs [then] with whether the microphone can be used, asking for the permission first if needed. Goes through
     * the activity's result registry: it keeps only a key across a recreated screen, never a plugin class.
     */
    fun withMicrophone(activity: FragmentActivity, then: (Boolean) -> Unit) {
        if (ContextCompat.checkSelfPermission(activity, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            then(true)
            return
        }
        micLauncher?.unregister()
        val registry = activity.activityResultRegistry
        registry.unregister(MIC_KEY)
        var self: ActivityResultLauncher<String>? = null
        val launcher = registry.register(MIC_KEY, ActivityResultContracts.RequestPermission()) { granted ->
            self?.unregister()
            then(granted == true)
        }
        self = launcher
        micLauncher = launcher
        launcher.launch(Manifest.permission.RECORD_AUDIO)
    }

    /** Opens the system's file picker for audio; [then] gets the picked file. */
    fun pickAudio(activity: FragmentActivity, then: (Uri) -> Unit) {
        pickLauncher?.unregister()
        val registry = activity.activityResultRegistry
        registry.unregister(PICK_KEY)
        var self: ActivityResultLauncher<String>? = null
        val launcher = registry.register(PICK_KEY, ActivityResultContracts.GetContent()) { uri ->
            self?.unregister()
            if (uri != null) then(uri)
        }
        self = launcher
        pickLauncher = launcher
        try {
            launcher.launch("audio/*")
        } catch (_: ActivityNotFoundException) {
            launcher.unregister()
            Utils.showToast("No files app available")
        }
    }

    // endregion

    private companion object {
        const val COMMAND = "voice"
        const val MIC_KEY = "Fixes.VoiceMessages.Microphone"
        const val PICK_KEY = "Fixes.VoiceMessages.Pick"
        const val ADMINISTRATOR = 1L shl 3
        const val SEND_MESSAGES = 1L shl 11
        const val ATTACH_FILES = 1L shl 15
        const val SEND_IN_THREADS = 1L shl 38
        const val SEND_VOICE_MESSAGES = 1L shl 46
        val THREAD_TYPES = setOf(10, 11, 12)
    }
}
