package com.github.yutaplug.fixes.voice

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.MediaMetadataRetriever
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.utils.DimenUtils
import com.discord.stores.StoreVoiceParticipants
import com.discord.views.VoiceUserView
import com.github.yutaplug.fixes.FixPatcher
import com.github.yutaplug.fixes.squareavatars.AvatarPlace
import com.github.yutaplug.fixes.squareavatars.AvatarShape
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap

/**
 * Newer Discord's blue ring for soundboard sounds: while someone's sound plays in your call, their avatar in the call
 * has a blue ring instead of the green speaking one, and that sound's tile in the soundboard picker is highlighted.
 *
 * A sound counts as playing from VOICE_CHANNEL_EFFECT_SEND until its file's length has passed, whether or not you hear
 * it (deafened or with Mute Soundboard on, like newer Discord). The avatars are Discord's VoiceUserView (the call
 * grid's tiles and the participants list), whose background is the speaking ring.
 */
internal class SoundHighlights(private val patcher: FixPatcher, private val logger: Logger) {
    /** Until when (elapsedRealtime) each user's and each sound's highlight lasts. */
    private val users = ConcurrentHashMap<Long, Long>()
    private val sounds = ConcurrentHashMap<Long, Long>()

    private val avatars = Collections.newSetFromMap(WeakHashMap<VoiceUserView, Boolean>())

    /** Avatars showing the blue ring now, to give back Discord's own when the sound ends. */
    private val ringed = Collections.newSetFromMap(WeakHashMap<VoiceUserView, Boolean>())
    private val handler = Handler(Looper.getMainLooper())

    /** Called whenever highlights change, so the picker can redraw its tiles. */
    var onChange: (() -> Unit)? = null

    private val voiceUserField by lazy { VoiceUserView::class.java.getDeclaredField("o").apply { isAccessible = true } }
    private val stateField by lazy { VoiceUserView::class.java.getDeclaredField("m").apply { isAccessible = true } }
    private val applyState by lazy {
        VoiceUserView::class.java.getDeclaredMethod("setVoiceState", StoreVoiceParticipants.VoiceUser::class.java)
            .apply { isAccessible = true }
    }

    fun start() {
        // Discord sets the tile's user (and with it the green ring) here each time the user's state changes.
        patcher.patch(
            VoiceUserView::class.java.getDeclaredMethod("a", StoreVoiceParticipants.VoiceUser::class.java, Integer.TYPE),
            Hook { call ->
                val view = call.thisObject as VoiceUserView
                synchronized(avatars) { avatars.add(view) }
                try {
                    paint(view)
                } catch (e: Throwable) {
                    logger.error("Could not draw a soundboard ring", e)
                }
            },
        )
    }

    fun stop() {
        handler.removeCallbacksAndMessages(null)
        users.clear()
        sounds.clear()
        repaintAll()
        synchronized(avatars) { avatars.clear() }
    }

    fun isPlaying(soundId: Long) = (sounds[soundId] ?: 0L) > SystemClock.elapsedRealtime()

    private fun isPlaying(userId: Long, map: Map<Long, Long>) = (map[userId] ?: 0L) > SystemClock.elapsedRealtime()

    /** [userId] started playing [soundId] (its file is [file]); off the main thread is fine. */
    fun played(userId: Long, soundId: Long, file: java.io.File) {
        val length = lengthOf(file)
        Utils.mainThread.post {
            val until = SystemClock.elapsedRealtime() + length
            users[userId] = Math.max(users[userId] ?: 0L, until)
            sounds[soundId] = Math.max(sounds[soundId] ?: 0L, until)
            changed()
            // A little after it ends, so that check finds it over.
            handler.postDelayed({ expire() }, length + 50)
        }
    }

    private fun expire() {
        val now = SystemClock.elapsedRealtime()
        users.entries.removeAll { it.value <= now }
        sounds.entries.removeAll { it.value <= now }
        changed()
    }

    private fun changed() {
        repaintAll()
        onChange?.invoke()
    }

    private fun repaintAll() {
        val views = synchronized(avatars) { ArrayList(avatars) }
        for (view in views) {
            try {
                paint(view)
            } catch (e: Throwable) {
                logger.error("Could not draw a soundboard ring", e)
            }
        }
    }

    /** The blue ring while the tile's user plays a sound; otherwise Discord's own state (green ring or none). */
    private fun paint(view: VoiceUserView) {
        val voiceUser = voiceUserField.get(view) as StoreVoiceParticipants.VoiceUser? ?: return
        if (isPlaying(voiceUser.user.id, users)) {
            view.background = AvatarShape.follow(ring(), AvatarPlace.CALLS)
            synchronized(ringed) { ringed.add(view) }
        } else if (synchronized(ringed) { ringed.remove(view) }) {
            // Forget the state Discord last applied, so it applies the current one again.
            stateField.set(view, null)
            applyState.invoke(view, voiceUser)
        }
    }

    /** Discord's speaking ring (drawable_voice_user_background_speaking), in Discord's blue. */
    private fun ring() = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setStroke(DimenUtils.dpToPx(2), BLUE)
    }

    /** The sound's length in milliseconds, or a usual one when the file doesn't say. */
    private fun lengthOf(file: java.io.File): Long {
        val reader = MediaMetadataRetriever()
        return try {
            reader.setDataSource(file.absolutePath)
            reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                ?.takeIf { it > 0 } ?: DEFAULT_LENGTH_MS
        } catch (_: Throwable) {
            DEFAULT_LENGTH_MS
        } finally {
            try {
                reader.release()
            } catch (_: Throwable) {
            }
        }
    }

    companion object {
        /** Discord's blue (brand_500). */
        val BLUE = Color.rgb(0x58, 0x65, 0xF2)

        private const val DEFAULT_LENGTH_MS = 3000L
    }
}
