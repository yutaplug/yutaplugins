package com.github.yutaplug.fixes.voice

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.api.SettingsAPI
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.android.billingclient.api.ProxyBillingActivity
import com.discord.stores.StoreStream
import com.discord.stores.StoreVoiceParticipants
import com.discord.utilities.color.ColorCompat
import com.discord.utilities.permissions.VideoPermissionsManager
import com.discord.utilities.voice.VoiceEngineServiceController
import com.discord.views.OverlayMenuView
import com.github.yutaplug.fixes.FixPatcher
import com.github.yutaplug.fixes.ThemeUi

/**
 * Part of [VoiceFix]: more in the menu of the voice overlay, the bubble over other apps during a call. It gets a
 * deafen and a screen share button next to Discord's three, and shows everyone in the call instead of the first three.
 *
 * Android only lets an activity ask to record the screen, and opening Discord for that would leave the game. So Play
 * Billing's see-through screen is borrowed for it ([askToShare]), in a task of its own: closing that leads back to
 * the game.
 */
internal class OverlayMenu(private val patcher: FixPatcher, private val logger: Logger, private val settings: SettingsAPI) {
    private val permissions = VideoPermissionsManager()

    fun start() {
        patchPeople()
        patchShareScreen()
        val setUp = Class.forName("com.discord.views.OverlayMenuView\$b")
        val menuOf = setUp.getDeclaredField("this$0").apply { isAccessible = true }
        patcher.patch(
            setUp.getDeclaredMethod("invoke", Any::class.java),
            Hook { call ->
                val shown = call.args[0] as OverlayMenuView.a? ?: return@Hook
                if (shown.c == null) return@Hook
                try {
                    addButtons(menuOf.get(call.thisObject) as OverlayMenuView, shown)
                } catch (e: Throwable) {
                    logger.error("Couldn't add the voice overlay's buttons", e)
                }
            },
        )
    }

    /** Discord shows three people and counts the rest. The list they're in scrolls sideways, so it can hold them all. */
    private fun patchPeople() {
        patcher.patch(
            Class.forName("com.discord.views.OverlayMenuBubbleDialog\$c").getDeclaredMethod("call", Any::class.java),
            PreHook { call ->
                val people = call.args[0] as List<*>
                call.result = Pair(people.filter { !(it as StoreVoiceParticipants.VoiceUser).isMe }, 0)
            },
        )
    }

    private fun addButtons(menu: OverlayMenuView, shown: OverlayMenuView.a) {
        val mute = menu.findViewById<ImageView>(ThemeUi.resourceId("mute_toggle", "id")) ?: return
        val row = mute.parent as LinearLayout
        val call = shown.c

        val deafen = row.findViewWithTag<ImageView>(DEAFEN) ?: addAfter(mute, DEAFEN).apply {
            setImageResource(ThemeUi.resourceId("ic_deafen_state_dark", "drawable"))
        }
        val deafened = call.isDeafenedByAnySource
        deafen.isActivated = deafened
        deafen.contentDescription = text(menu, if (deafened) "undeafen" else "deafen")
        deafen.setOnClickListener {
            if (call.isServerDeafened) {
                Utils.showToast(text(menu, "server_deafened"))
            } else {
                StoreStream.getMediaSettings().toggleSelfDeafened()
            }
        }

        val share = row.findViewWithTag<ImageView>(SHARE) ?: addAfter(deafen, SHARE)
        val sharing = call.isStreaming
        val allowed = sharing || permissions.hasVideoPermission(call.channel, shown.b?.afkChannelId, shown.a)
        share.visibility = if (allowed) View.VISIBLE else View.GONE
        val icon = if (sharing) "ic_mobile_screenshare_end_24dp" else "ic_mobile_screenshare_24dp"
        share.setImageResource(ThemeUi.resourceId(icon, "drawable"))
        // White while it's on and grey otherwise, like the speaker button.
        val color = if (sharing) -1 else ColorCompat.getColor(menu.context, ThemeUi.resourceId("primary_dark_400", "color"))
        share.imageTintList = ColorStateList.valueOf(color)
        share.contentDescription = text(menu, if (sharing) "mobile_stream_stop_sharing" else "mobile_stream_screen_share")
        share.setOnClickListener {
            if (sharing) {
                controller().stopStream()
            } else {
                // The menu covers the screen, also Android's question.
                menu.`getOnDismissRequested$app_productionGoogleRelease`().invoke()
                askToShare(menu.context.applicationContext)
            }
        }
        OverlayButton.apply(row, settings)
    }

    private fun text(view: View, name: String) = view.context.getString(ThemeUi.resourceId(name, "string"))

    /**
     * A button like Discord's own, which move closer together so that five fit. In landscape they're in a column as tall
     * as the menu next to it, about 155dp: with Discord's 16dp above and below each, nothing was left for the icons.
     */
    private fun addAfter(before: ImageView, name: String): ImageView {
        val row = before.parent as LinearLayout
        val column = row.orientation == LinearLayout.VERTICAL
        val side = ThemeUi.dp(row.context, if (column) 16 else 12)
        val end = ThemeUi.dp(row.context, if (column) 3 else 16)
        for (i in 0 until row.childCount) row.getChildAt(i).setPadding(side, end, side, end)
        val button = ImageView(row.context)
        button.tag = name
        button.setPadding(side, end, side, end)
        button.background = before.background?.constantState?.newDrawable(row.resources)?.mutate()
        val size = before.layoutParams as LinearLayout.LayoutParams
        row.addView(button, row.indexOfChild(before) + 1, LinearLayout.LayoutParams(size.width, size.height, size.weight))
        return button
    }

    // region screen share

    private fun askToShare(context: Context) {
        val intent = Intent(context, ProxyBillingActivity::class.java)
            .addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_MULTIPLE_TASK or
                    Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS or
                    Intent.FLAG_ACTIVITY_NO_ANIMATION,
            )
            .putExtra(EXTRA, true)
        try {
            context.startActivity(intent)
        } catch (e: Throwable) {
            logger.error("Couldn't ask to share the screen", e)
            Utils.showToast("Couldn't start sharing your screen")
        }
    }

    private fun isOurs(screen: Activity) = screen.intent?.getBooleanExtra(EXTRA, false) == true

    private fun patchShareScreen() {
        val borrowed = ProxyBillingActivity::class.java
        val create = borrowed.getDeclaredMethod("onCreate", Bundle::class.java)
        patcher.patch(
            create,
            PreHook { call ->
                // Without a saved state it would look for a purchase to start, and crash.
                if (isOurs(call.thisObject as Activity) && call.args[0] == null) {
                    call.args[0] = Bundle().apply { putBoolean(EXTRA, true) }
                }
            },
        )
        patcher.patch(
            create,
            Hook { call ->
                val screen = call.thisObject as Activity
                // Android makes the screen again when some settings change, while its question is still open.
                if (!isOurs(screen) || (call.args[0] as Bundle?)?.getBoolean(EXTRA) != true) return@Hook
                try {
                    val manager = screen.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                    screen.startActivityForResult(manager.createScreenCaptureIntent(), REQUEST)
                } catch (e: Throwable) {
                    logger.error("Couldn't ask to share the screen", e)
                    screen.finish()
                }
            },
        )
        patcher.patch(
            borrowed.getDeclaredMethod(
                "onActivityResult",
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Intent::class.java,
            ),
            PreHook { call ->
                val screen = call.thisObject as Activity
                if (!isOurs(screen)) return@PreHook
                call.result = null
                val answer = call.args[2] as Intent?
                if (call.args[0] == REQUEST && call.args[1] == Activity.RESULT_OK && answer != null) {
                    controller().startStream(answer)
                }
                screen.finish()
                screen.overridePendingTransition(0, 0)
            },
        )
    }

    /** The Java field: Kotlin takes `VoiceEngineServiceController.Companion` for the class of that name. */
    private fun controller(): VoiceEngineServiceController {
        val companion = VoiceEngineServiceController::class.java.getDeclaredField("Companion").get(null)
        return (companion as VoiceEngineServiceController.Companion).instance
    }

    // endregion

    companion object {
        /** The tags of the two buttons made here. */
        const val DEAFEN = "fixesDeafen"
        const val SHARE = "fixesShare"
        private const val EXTRA = "com.github.yutaplug.fixes.SHARE_SCREEN"
        private const val REQUEST = 4200
    }
}
