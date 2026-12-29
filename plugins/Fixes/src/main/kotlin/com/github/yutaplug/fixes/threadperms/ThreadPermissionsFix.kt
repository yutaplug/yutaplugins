package com.github.yutaplug.fixes.threadperms

import android.content.Context
import com.aliucord.patcher.PreHook
import com.discord.widgets.chat.list.CreateThreadsFeatureFlag
import com.discord.widgets.chat.list.NewThreadsPermissionsFeatureFlag
import com.discord.widgets.chat.list.ViewThreadsFeatureFlag
import com.github.yutaplug.fixes.Fix

/**
 * Threads with today's permissions. 126.21 gates threads behind 2020-2021 rollouts: experiments
 * (`2021-02_view_threads`, `2020-09_threads`, `2021-06_threads_rollout`, `2021-08_threads_permissions`) and server
 * features (`THREADS_ENABLED`, `NEW_THREAD_PERMISSIONS`) that Discord retired once threads reached everyone. Without
 * them it falls back to the old rules: creating a thread needed Send Messages in the channel, so read-only channels
 * had no Create button even with Create Threads, and sending in a thread used the channel's Send Messages instead of
 * Send Messages in Threads. Every one of those checks is answered "on", as Discord now treats every server. New forum
 * posts are in [NewPostPermission].
 */
internal class ThreadPermissionsFix :
    Fix(
        "threadPermissions",
        "Creating threads",
        "Create threads whenever you have the permission, also in read-only channels, and send messages in threads " +
            "with the Send Messages in Threads permission, as Discord works today.",
        requiresRestart = true,
    ) {
    override fun start(context: Context) {
        val on = PreHook { call -> call.result = true }
        // Kept as an observable for the screens that watch the flags (the chat's thread button, permission editors).
        val watchedOn = PreHook { call -> call.result = j0.l.e.k(true) }

        patcher.patch(NewThreadsPermissionsFeatureFlag::class.java.getDeclaredMethod("isEnabled", Long::class.javaPrimitiveType), on)
        patcher.patch(NewThreadsPermissionsFeatureFlag::class.java.getDeclaredMethod("observeEnabled", Long::class.javaPrimitiveType), watchedOn)
        patcher.patch(CreateThreadsFeatureFlag::class.java.getDeclaredMethod("isEnabled", Long::class.javaPrimitiveType), on)
        patcher.patch(CreateThreadsFeatureFlag::class.java.getDeclaredMethod("observeEnabled", Long::class.javaPrimitiveType), watchedOn)
        patcher.patch(ViewThreadsFeatureFlag::class.java.getDeclaredMethod("isEnabled"), on)
        NewPostPermission.start(patcher)
    }

    override fun stop(context: Context) {}
}
