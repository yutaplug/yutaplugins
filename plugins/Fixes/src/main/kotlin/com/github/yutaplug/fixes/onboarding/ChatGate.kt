package com.github.yutaplug.fixes.onboarding

import android.view.View
import android.widget.ImageView
import android.widget.TextView
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.stores.StoreStream
import com.discord.utilities.error.Error
import com.discord.utilities.rest.SendUtils
import com.discord.widgets.chat.input.ChatInputViewModel
import com.discord.widgets.chat.input.WidgetChatInput
import com.github.yutaplug.fixes.FixPatcher
import com.github.yutaplug.fixes.OpenActivities
import java.lang.ref.WeakReference
import java.util.Collections

/**
 * Leads to a server's questions when you try to talk in it before answering them, as Discord refuses your messages
 * until then (126.21 explains it with a message about DMs).
 *
 * - In a server you just joined ([block]), the chat box is replaced by the bar 126.21 shows for a server's rules, which
 *   opens the questions.
 * - Anywhere else, a refused message looks up whether the server's onboarding is completed, and opens the questions
 *   when it isn't. The chat box stays, since the message may have been refused for another reason.
 */
internal class ChatGate(private val logger: Logger) {
    /** The servers with the bar, and their questions. Only touched on the main thread. */
    private val blocked = HashMap<Long, ServerOnboarding>()

    /** Servers known to be completed, whose refused messages aren't looked up. */
    private val completed: MutableSet<Long> = Collections.synchronizedSet(HashSet())

    /** The chat box on screen and what it last showed, to draw it again when a server is blocked or completed. */
    private var chatBox: WeakReference<WidgetChatInput>? = null
    private var lastState: WeakReference<ChatInputViewModel.ViewState>? = null

    private val configure = WidgetChatInput::class.java.getDeclaredMethod("configureUI", ChatInputViewModel.ViewState::class.java)
        .apply { isAccessible = true }
    private val showError = SendUtils::class.java.declaredMethods.first { it.name == "handleSendError" }

    /** Set while Discord's own error is shown after all. */
    private var showingError = false

    @Volatile private var running = false

    fun start(patcher: FixPatcher) {
        running = true
        patcher.patch(
            configure,
            Hook { call ->
                val box = call.thisObject as WidgetChatInput
                val state = call.args[0] as ChatInputViewModel.ViewState
                if (chatBox?.get() !== box) chatBox = WeakReference(box)
                lastState = WeakReference(state)
                if (blocked.isEmpty() || state !is ChatInputViewModel.ViewState.Loaded) return@Hook
                val guildId = state.channel.i()
                if (blocked.containsKey(guildId)) showBar(box, guildId)
            },
        )
        patcher.patch(
            showError,
            PreHook { call ->
                if (showingError) return@PreHook
                val error = call.args[0] as Error
                if (error.type !in REFUSALS) return@PreHook
                val guildId = StoreStream.getGuildSelected().selectedGuildId
                val guild = StoreStream.getGuilds().getGuild(guildId) ?: return@PreHook
                if (!ServerChannels.hasOnboarding(guild) || guildId in completed) return@PreHook
                // Discord's own error waits for the answer, and is shown when the onboarding isn't the reason.
                call.result = null
                error.setShowErrorToasts(false)
                lookUp(guildId, error.response.code) { showDiscordsError(call.thisObject as SendUtils, call.args) }
            },
        )
    }

    fun stop() {
        running = false
        blocked.clear()
        completed.clear()
        redraw()
    }

    /** Replaces the chat box of [guildId] with the bar, until [unblock]. */
    fun block(guildId: Long, onboarding: ServerOnboarding) {
        blocked[guildId] = onboarding
        redraw()
    }

    /** [guildId]'s onboarding is completed. */
    fun unblock(guildId: Long) {
        completed.add(guildId)
        if (blocked.remove(guildId) != null) redraw()
    }

    private fun redraw() {
        Utils.mainThread.post {
            val box = chatBox?.get() ?: return@post
            val state = lastState?.get() ?: return@post
            if (!box.isAdded || box.view == null) return@post
            try {
                configure.invoke(box, state)
            } catch (e: Throwable) {
                logger.error("Couldn't draw the chat box again", e)
            }
        }
    }

    private fun showBar(box: WidgetChatInput, guildId: Long) {
        val root = box.view ?: return
        fun <T : View> part(name: String): T? = root.findViewById(Utils.getResId(name, "id"))
        val input = part<View>("chat_input_wrap") ?: return
        val bar = part<View>("guard_member_verification") ?: return
        // Another bar is there already: the server's rules, a timeout, a preview...
        if (input.visibility != View.VISIBLE) return
        input.visibility = View.GONE
        bar.visibility = View.VISIBLE
        part<TextView>("chat_input_member_verification_guard_text")?.text = "Answer this server's questions to start chatting."
        part<ImageView>("chat_input_member_verification_guard_icon")
            ?.setImageResource(Utils.getResId("img_member_verification_started", "drawable"))
        part<View>("chat_input_member_verification_guard_button")?.visibility = View.GONE
        part<ImageView>("chat_input_member_verification_guard_action")?.let {
            it.visibility = View.VISIBLE
            it.setImageResource(Utils.getResId("ic_arrow_right_24dp", "drawable"))
        }
        part<View>("chat_input_member_verification_guard")?.setOnClickListener { card ->
            blocked[guildId]?.let { Utils.openPageWithProxy(card.context, JoinQuestionsPage(guildId, it)) }
        }
    }

    /** Opens [guildId]'s questions if its onboarding isn't completed; otherwise [otherReason] runs on the main thread. */
    private fun lookUp(guildId: Long, code: Int, otherReason: () -> Unit) {
        Utils.threadPool.execute {
            val onboarding = try {
                if (OnboardingApi.isCompleted(guildId)) {
                    completed.add(guildId)
                    null
                } else {
                    OnboardingApi.load(guildId)
                }
            } catch (e: Throwable) {
                logger.error("Couldn't check the onboarding of server $guildId", e)
                null
            }
            Utils.mainThread.post {
                val front = OpenActivities.front()
                if (!running || onboarding == null || front == null) {
                    otherReason()
                    return@post
                }
                logger.info("A message in server $guildId was refused (code $code) with its onboarding not completed")
                Utils.showToast("Answer this server's questions to start chatting, then send your message again")
                Utils.openPageWithProxy(front, JoinQuestionsPage(guildId, onboarding))
            }
        }
    }

    private fun showDiscordsError(utils: SendUtils, args: Array<Any?>) {
        showingError = true
        try {
            (args[0] as Error).setShowErrorToasts(true)
            showError.invoke(utils, *args)
        } catch (e: Throwable) {
            logger.error("Couldn't show why the message wasn't sent", e)
        } finally {
            showingError = false
        }
    }

    private companion object {
        /** Discord said no; the others are the connection's, rate limits or files that are too large. */
        val REFUSALS = setOf(
            Error.Type.FORBIDDEN_DISCORD,
            Error.Type.DISCORD_BAD_REQUEST,
            Error.Type.DISCORD_REQUEST_ERROR,
            Error.Type.DISCORD_REQUEST_ERROR_UNKNOWN,
        )
    }
}
