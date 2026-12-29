package com.github.yutaplug.fixes.threadperms

import com.aliucord.patcher.PreHook
import com.discord.widgets.chat.input.AppFlexInputViewModel
import com.discord.widgets.chat.input.ChatInputViewModel
import com.github.yutaplug.fixes.FixPatcher

/**
 * The chat box while creating a forum post. Creating one needs Send Messages in the forum, and Send Messages in
 * Threads is only for answering in posts. The forum's New Post button asks for the first, but 126.21's chat box asks
 * for the second, as for a thread in a text channel. So in forums that don't allow answers, there was no way to send
 * the post.
 *
 * Both of the chat box's view models look at the same permission, and only while creating a thread, so for a forum
 * they get it with the value of the one that counts.
 */
internal object NewPostPermission {
    private const val FORUM = 15
    private const val SEND_MESSAGES = 1L shl 11
    private const val SEND_IN_THREADS = 1L shl 38

    fun start(patcher: FixPatcher) {
        // What's shown: the text field, or that you can't send messages.
        patcher.patch(
            ChatInputViewModel::class.java.getDeclaredMethod("handleStoreState", ChatInputViewModel.StoreState::class.java),
            PreHook { call ->
                val state = call.args[0] as? ChatInputViewModel.StoreState.Loaded ?: return@PreHook
                if (state.selectedThreadDraft == null || state.channel.D() != FORUM) return@PreHook
                val had = state.channelPermissions ?: return@PreHook
                val counts = forPost(had)
                if (counts == had) return@PreHook
                call.args[0] = state.copy(
                    state.channel,
                    state.me,
                    state.editingMessage,
                    state.relationshipType,
                    counts,
                    state.verificationLevelTriggered,
                    state.isLurking,
                    state.isOnCooldown,
                    state.guild,
                    state.pendingReply,
                    state.selectedThreadDraft,
                    state.meGuildMember,
                    state.guildJoinRequest,
                    state.threadDraftState,
                    state.isForumPostCreateInProgress,
                )
            },
        )
        // Whether the text field and its buttons work.
        patcher.patch(
            AppFlexInputViewModel::class.java.getDeclaredMethod("handleStoreState", AppFlexInputViewModel.StoreState::class.java),
            PreHook { call ->
                val state = call.args[0] as? AppFlexInputViewModel.StoreState ?: return@PreHook
                if (!state.isThreadCreation || state.selectedChannel?.D() != FORUM) return@PreHook
                val had = state.channelPermission ?: return@PreHook
                val counts = forPost(had)
                if (counts == had) return@PreHook
                call.args[0] = state.copy(
                    state.leftPanelState,
                    state.rightPanelState,
                    state.selectedChannel,
                    counts,
                    state.notice,
                    state.stickerSuggestionsEnabled,
                    state.isThreadCreation,
                )
            },
        )
    }

    /** A forum's [permissions], with Send Messages in Threads the same as Send Messages. */
    fun forPost(permissions: Long): Long = if (permissions and SEND_MESSAGES != 0L) {
        permissions or SEND_IN_THREADS
    } else {
        permissions and SEND_IN_THREADS.inv()
    }
}
