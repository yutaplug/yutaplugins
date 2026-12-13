package com.github.yutaplug.fixes.customstatus

import android.content.Context
import com.aliucord.patcher.PreHook
import com.discord.models.domain.ModelCustomStatusSetting
import com.discord.models.domain.ModelUserSettings
import com.discord.models.domain.emoji.ModelEmojiCustom
import com.discord.stores.StoreUserSettings
import com.discord.utilities.time.TimeUtils
import com.discord.widgets.user.WidgetUserSetCustomStatusViewModel
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.PreloadedSettings
import com.github.yutaplug.fixes.ProtoMessage
import rx.Observable
import java.util.concurrent.Callable

/**
 * A custom status with a server's emoji (Nitro) didn't stick: 126.21 saves it through the old settings endpoint with
 * only the emoji's id, which Discord now turns into the settings protobuf itself, and the status came out empty.
 * Newer Discord saves it in the protobuf (`status` → `custom_status`) with the emoji's id and its name, so that's how
 * it's saved here. Statuses without a server's emoji, and clearing one, still go Discord's own way.
 */
internal class StatusEmojiFix :
    Fix(
        "StatusEmoji",
        "Custom emojis in your status",
        "Setting a custom status with a server's emoji (Nitro) saves it, instead of leaving your status empty.",
    ) {
    /** The server emoji picked on the status screen being saved: its id and name. Set and read on the main thread. */
    private var picked: Pair<Long, String>? = null

    override fun start(context: Context) {
        patcher.patch(
            WidgetUserSetCustomStatusViewModel::class.java.getDeclaredMethod("saveStatus"),
            PreHook { call ->
                val model = call.thisObject as WidgetUserSetCustomStatusViewModel
                val state = model.viewState as? WidgetUserSetCustomStatusViewModel.ViewState.Loaded
                val emoji = state?.formState?.emoji as? ModelEmojiCustom
                picked = if (emoji != null && emoji.name != null) emoji.id to emoji.name else null
            },
        )
        patcher.patch(
            StoreUserSettings::class.java.getDeclaredMethod("updateCustomStatus", ModelCustomStatusSetting::class.java),
            PreHook { call ->
                val setting = call.args[0] as? ModelCustomStatusSetting ?: return@PreHook
                val chosen = picked ?: return@PreHook
                picked = null
                if (setting.emojiId != chosen.first) return@PreHook
                call.result = Observable.D(Callable { save(setting, chosen.second) })
            },
        )
    }

    override fun stop(context: Context) {
        picked = null
    }

    /** Saves the status in the settings protobuf. Runs when Discord subscribes, on its network thread. */
    private fun save(setting: ModelCustomStatusSetting, emojiName: String): ModelUserSettings {
        val now = System.currentTimeMillis()
        val expires = setting.expiresAt?.let { TimeUtils.parseUTCDate(it) } ?: 0L
        val text = setting.text ?: ""
        var custom = ByteArray(0)
        if (text.isNotEmpty()) custom += ProtoMessage.text(TEXT, text)
        custom += ProtoMessage.fixed64(EMOJI_ID, setting.emojiId ?: 0L)
        custom += ProtoMessage.text(EMOJI_NAME, emojiName)
        if (expires > 0L) custom += ProtoMessage.fixed64(EXPIRES_AT, expires)
        custom += ProtoMessage.fixed64(CREATED_AT, now)
        PreloadedSettings.update { settings ->
            // The whole status section is sent, so its other settings (online status, its expiry) are kept.
            val status = settings.child(STATUS) ?: ProtoMessage.read(ByteArray(0))
            val kept = status.replacing(CUSTOM_STATUS, ProtoMessage.nested(CUSTOM_STATUS, custom))
            ProtoMessage.nested(STATUS, kept.toBytes())
        }
        // Discord's screen only waits for an answer to close; the status itself comes back through the gateway.
        return ModelUserSettings()
    }

    private companion object {
        /** `PreloadedUserSettings.status` and `StatusSettings.custom_status`. */
        const val STATUS = 11
        const val CUSTOM_STATUS = 2

        /** `CustomStatus` fields. */
        const val TEXT = 1
        const val EMOJI_ID = 2
        const val EMOJI_NAME = 3
        const val EXPIRES_AT = 4
        const val CREATED_AT = 5
    }
}
