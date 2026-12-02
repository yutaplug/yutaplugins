package com.github.yutaplug.fixes.blockcalls

import android.content.Context
import com.aliucord.patcher.PreHook
import com.discord.models.domain.ModelCall
import com.discord.stores.StoreCallsIncoming
import com.discord.stores.StoreStream
import com.discord.utilities.fcm.NotificationData
import com.discord.utilities.fcm.NotificationRenderer
import com.github.yutaplug.fixes.Fix

/**
 * Calls that ring you are ignored. The ringing screen (and its sound) opens when `StoreCallsIncoming` adds a call
 * that's ringing you, from a call create or update; such updates are skipped. The push notification for a call
 * (type `CALL_RING`) isn't shown either. The call itself stays in the DM, to join it from there.
 */
internal class HideIncomingCallsFix :
    Fix(
        "BlockCalls",
        "Hide incoming calls",
        "Incoming calls don't ring: no ringing screen, sound or notification. You can still join a call from its DM.",
    ) {
    override fun start(context: Context) {
        patcher.patch(
            StoreCallsIncoming::class.java.getDeclaredMethod("handleCallCreateOrUpdate", ModelCall::class.java),
            PreHook { call ->
                val ringing = (call.args[0] as ModelCall).ringing ?: return@PreHook
                val me = try {
                    StoreStream.getUsers().me.id
                } catch (_: Throwable) {
                    return@PreHook
                }
                if (me in ringing) call.result = null
            },
        )
        val skipCallPush = PreHook { call ->
            val data = call.args.firstOrNull { it is NotificationData } as NotificationData? ?: return@PreHook
            if (data.type == NotificationData.TYPE_CALL_RING) call.result = null
        }
        for (method in NotificationRenderer::class.java.declaredMethods) {
            if ((method.name == "display" || method.name == "displayInApp") &&
                method.parameterTypes.any { it == NotificationData::class.java }
            ) {
                patcher.patch(method, skipCallPush)
            }
        }
    }

    override fun stop(context: Context) {}
}
