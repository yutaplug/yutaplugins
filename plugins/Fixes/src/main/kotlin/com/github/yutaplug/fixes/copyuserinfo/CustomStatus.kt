package com.github.yutaplug.fixes.copyuserinfo

import com.discord.models.presence.Presence
import com.discord.stores.StoreStream
import com.discord.utilities.presence.PresenceUtils

/** Someone's custom status as text, from 126.21's presence store: its emoji (a custom one as `:name:`), then its text. */
internal object CustomStatus {
    fun of(userId: Long): String? {
        val presence = presenceOf(userId) ?: return null
        val status = PresenceUtils.INSTANCE.getCustomStatusActivity(presence) ?: return null
        val emoji = status.f()?.let { emoji ->
            val name = emoji.c() ?: return@let null
            // A server emoji has an id and a name; a standard one's name is the emoji itself.
            if (emoji.b() != null) ":$name:" else name
        }
        val text = status.l()?.trim()?.takeIf { it.isNotEmpty() }
        val parts = listOfNotNull(emoji, text)
        return if (parts.isEmpty()) null else parts.joinToString(" ")
    }

    private fun presenceOf(userId: Long): Presence? = try {
        val store = StoreStream.getPresences()
        if (userId == StoreStream.getUsers().me.id) {
            store.localPresence
        } else {
            // The store's snapshot map (jadx shows it as m14getPresences; both overloads are named getPresences).
            val snapshot = store.javaClass.methods.firstOrNull { it.name == "getPresences" && it.returnType == Map::class.java }
            (snapshot?.invoke(store) as? Map<*, *>)?.get(userId) as? Presence
        }
    } catch (_: Throwable) {
        null
    }
}
