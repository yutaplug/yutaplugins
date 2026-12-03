package com.github.yutaplug.fixes.appresponses

import android.content.Context
import com.aliucord.patcher.Hook
import com.discord.models.message.Message
import com.discord.models.user.MeUser
import com.discord.utilities.permissions.ManageMessageContext
import com.discord.utilities.permissions.PermissionsContextsKt
import com.github.yutaplug.fixes.Fix

/**
 * Deleting an app's reply to your own command: newer Discord lets whoever used a slash command, message app or user
 * app delete the app's response, in servers and DMs, without Manage Messages. 126.21 only lets you delete your own
 * messages, so its message menu (and everything else asking `ManageMessageContext`) is told you can delete a message
 * whose interaction you started.
 */
internal class DeleteAppResponsesFix :
    Fix(
        "deleteAppResponses",
        "Delete app replies",
        "Delete an app's reply to a command or app you used, like in newer Discord, in servers and DMs.",
    ) {
    override fun start(context: Context) {
        patcher.patch(
            ManageMessageContext.Companion::class.java.getDeclaredMethod(
                "from",
                Message::class.java,
                java.lang.Long::class.java,
                MeUser::class.java,
                java.lang.Integer::class.java,
                Boolean::class.javaPrimitiveType,
                Boolean::class.javaPrimitiveType,
                Boolean::class.javaPrimitiveType,
            ),
            Hook { call ->
                val result = call.result as? ManageMessageContext ?: return@Hook
                if (result.canDelete) return@Hook
                val message = call.args[0] as? Message ?: return@Hook
                val me = call.args[2] as? MeUser ?: return@Hook
                // The last flag is "archived thread": nothing can be deleted there.
                if (call.args[6] as Boolean) return@Hook
                val user = message.interaction?.c() ?: return@Hook
                if (user.id != me.id || !PermissionsContextsKt.isDeleteable(message)) return@Hook
                call.result = result.copy(
                    result.canManageMessages,
                    result.canEdit,
                    true,
                    result.canAddReactions,
                    result.canTogglePinned,
                    result.canMarkUnread,
                )
            },
        )
    }

    override fun stop(context: Context) {}
}
