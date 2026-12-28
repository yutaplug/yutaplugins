package com.github.yutaplug.fixes.voiceself

import android.view.View
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.utils.RxUtils.subscribe
import com.discord.api.voice.state.VoiceState
import com.discord.models.domain.ModelApplicationStream
import com.discord.stores.StoreApplicationStreamPreviews
import com.discord.stores.StoreStream
import com.discord.stores.updates.ObservationDeck
import com.discord.stores.updates.ObservationDeckProvider
import com.discord.utilities.streams.StreamContext
import com.discord.views.StreamPreviewView
import com.github.yutaplug.fixes.ThemeUi
import rx.Emitter
import rx.Subscription
import java.lang.ref.WeakReference

/**
 * What your row in the voice sheet says while you're in the channel on another device: muted, deafened, camera, LIVE
 * and the stream's preview. Discord leaves all of it out of a row without a voice state, which is what your row has
 * (see [VoiceSelfFix]), and draws the sheet again only when its people change, so the row is also followed here.
 */
internal class SelfRow(private val logger: Logger, private val stateIn: (Long) -> VoiceState?) {
    private var row: WeakReference<View>? = null
    private var channelId = 0L
    private var changes: Subscription? = null

    /** The stream whose preview was asked for last, and when: Discord only asks for those of the others. */
    private var askedKey: String? = null
    private var askedAt = 0L

    private val again = Runnable { row?.get()?.let { draw(it) } }

    fun start() {
        val live = arrayOf<ObservationDeck.UpdateSource>(
            StoreStream.getVoiceStates(),
            StoreStream.getApplicationStreaming(),
            StoreStream.getApplicationStreamPreviews(),
        )
        // LATEST, by its name in Discord's app.
        changes = ObservationDeckProvider.get().connectRx(live, false, Emitter.BackpressureMode.n, "FixesSelfRow").subscribe {
            if (row?.get() == null) return@subscribe
            Utils.mainThread.removeCallbacks(again)
            Utils.mainThread.postDelayed(again, WAIT_MS)
        }
    }

    fun stop() {
        changes?.unsubscribe()
        changes = null
        Utils.mainThread.removeCallbacks(again)
        row = null
    }

    /** Your row in [channelId]'s sheet, just set up by Discord. */
    fun show(view: View, channelId: Long) {
        row = WeakReference(view)
        this.channelId = channelId
        draw(view)
    }

    /** [view] shows someone else now. */
    fun leave(view: View) {
        if (row?.get() === view) row = null
    }

    private fun draw(view: View) {
        try {
            val state = stateIn(channelId)
            visible(view, "voice_user_list_item_deafen_indicator", state != null && (state.b() || state.g()))
            visible(view, "voice_user_list_item_mute_indicator", state != null && (state.e() || state.h() || state.l()))
            visible(view, "voice_user_list_item_video_indicator", state != null && state.j())
            val stream = if (state == null) null else myStream()
            visible(view, "voice_user_list_item_live_indicator", stream != null)
            drawPreview(view, stream)
        } catch (e: Throwable) {
            logger.error("Couldn't show how you're connected on the other device", e)
        }
    }

    private fun drawPreview(view: View, stream: ModelApplicationStream?) {
        val picture = find(view, "voice_user_list_item_user_stream_preview") as? StreamPreviewView ?: return
        val key = stream?.encodedStreamKey
        val preview = if (key == null) null else StoreStream.getApplicationStreamPreviews().streamKeyToPreviewMap[key]
        if (key != null) ask(key)
        if (preview == null) {
            picture.visibility = View.GONE
            return
        }
        picture.a(preview, StreamContext.Joinability.CAN_CONNECT, false)
        // It's your own stream: there's nothing to join.
        find(picture, "stream_preview_overlay_text")?.visibility = View.GONE
        picture.setOnClickListener(null)
        picture.visibility = View.VISIBLE
    }

    private fun ask(key: String) {
        val now = System.currentTimeMillis()
        if (key == askedKey && now - askedAt < ASK_AGAIN_MS) return
        askedKey = key
        askedAt = now
        val previews = StoreStream.getApplicationStreamPreviews()
        StoreStream.getDispatcherYesThisIsIntentional().schedule {
            StoreApplicationStreamPreviews.`access$fetchStreamPreviewIfNotFetching`(previews, key)
        }
    }

    private fun myStream(): ModelApplicationStream? {
        val me = StoreStream.getUsers().me?.id ?: return null
        return StoreStream.getApplicationStreaming().streamsByUser[me]?.takeIf { it.channelId == channelId }
    }

    private fun visible(view: View, name: String, shown: Boolean) {
        find(view, name)?.visibility = if (shown) View.VISIBLE else View.GONE
    }

    private fun find(view: View, name: String): View? = view.findViewById(ThemeUi.resourceId(name, "id"))

    private companion object {
        const val WAIT_MS = 100L

        /** After this long, the sheet asks for a newer preview. */
        const val ASK_AGAIN_MS = 60_000L
    }
}
