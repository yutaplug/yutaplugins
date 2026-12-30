package com.github.yutaplug.fixes.deletedstatus

import android.content.Context
import com.aliucord.patcher.PreHook
import com.discord.models.domain.ModelSession
import com.discord.models.domain.ModelUserSettings
import com.discord.stores.StoreUserPresence
import com.github.yutaplug.fixes.Fix

/**
 * A deleted custom status stayed on your own profile and the settings page. 126.21 shows there what the active one of
 * your sessions is doing, and keeps what it had when there's none. But Discord only sends an active session (the
 * overall one, `all`) while a session is doing something, so the last status or activity to end was never taken away.
 *
 * When no session is active or doing anything, Discord's code gets an active one that does nothing.
 */
internal class DeletedStatusFix :
    Fix(
        "DeletedStatus",
        "Deleted status still showing",
        "Your custom status goes away on your profile and in the settings when you delete it, instead of staying until " +
            "you restart.",
    ) {
    /** Never changed after it's made, so one is enough. */
    private val idle by lazy {
        ModelSession().also { session ->
            fun set(name: String, value: Any) =
                ModelSession::class.java.getDeclaredField(name).apply { isAccessible = true }.set(session, value)
            set("active", true)
            set("activities", emptyList<Any>())
        }
    }

    override fun start(context: Context) {
        patcher.patch(
            // Private, but far too big to be inlined, unlike the public ones that call it.
            StoreUserPresence::class.java.getDeclaredMethod(
                "updateSelfPresence",
                ModelUserSettings::class.java,
                List::class.java,
                Boolean::class.javaPrimitiveType,
            ),
            PreHook { call ->
                val sessions = call.args[1] as? List<*> ?: return@PreHook
                if (sessions.isEmpty()) return@PreHook
                for (entry in sessions) {
                    val session = entry as ModelSession
                    if (session.isActive || !session.activities.isNullOrEmpty()) return@PreHook
                }
                call.args[1] = listOf(idle)
            },
        )
    }

    override fun stop(context: Context) {}
}
