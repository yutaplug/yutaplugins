package com.github.yutaplug.fixes.devicestatus

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.view.View
import com.aliucord.Utils
import com.discord.models.presence.Presence
import com.discord.stores.StoreStream
import com.discord.stores.StoreUserPresence
import com.discord.utilities.presence.PresenceUtils
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.squareavatars.AvatarShape
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/**
 * Rings around avatars in their person's status color, drawn over the avatar's edge in its overlay, so its layout,
 * decoration and status dot stay as they are. Offline people have none. Everything runs on the main thread.
 */
internal class StatusRings {
    /** The avatars that were given a ring. Weak both ways: a ring knows its view. */
    private val rings = WeakHashMap<View, WeakReference<Ring>>()

    /** The chat's avatars and their authors, since its rows aren't filled again when someone's status changes. */
    private val inChat = WeakHashMap<View, Long>()

    @Volatile
    private var waiting = false

    /** How thick the rings are, compared to normal. */
    var thickness = 1f
        set(value) {
            if (field == value) return
            field = value
            for (ring in ArrayList(rings.values)) ring.get()?.invalidateSelf()
        }

    fun show(avatar: View, presence: Presence?) {
        val color = colorOf(presence)
        var ring = rings[avatar]?.get()
        if (ring == null) {
            if (color == 0) return
            ring = Ring(avatar)
            rings[avatar] = WeakReference(ring)
            avatar.overlay.add(ring)
            avatar.addOnLayoutChangeListener(ring)
            ring.fit()
        }
        ring.show(color)
    }

    fun showInChat(avatar: View, author: Long) {
        inChat[avatar] = author
        show(avatar, presenceOf(author))
    }

    /** Statuses changed, from any thread: the chat's rings follow, twice a second at most. */
    fun statusesChanged() {
        if (waiting) return
        waiting = true
        Utils.mainThread.postDelayed(
            {
                waiting = false
                for ((avatar, author) in ArrayList(inChat.entries)) if (avatar.isAttachedToWindow) show(avatar, presenceOf(author))
            },
            500,
        )
    }

    fun clear() {
        inChat.clear()
        for (avatar in ArrayList(rings.keys)) {
            val ring = rings[avatar]?.get() ?: continue
            avatar.overlay.remove(ring)
            avatar.removeOnLayoutChangeListener(ring)
        }
        rings.clear()
    }

    private inner class Ring(private val avatar: View) : Drawable(), View.OnLayoutChangeListener {
        /** On small avatars, at normal thickness. */
        private val thinnest = ThemeUi.dp(avatar.context, 2).toFloat()
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private var color = 0

        fun show(wanted: Int) {
            if (wanted == color) return
            color = wanted
            invalidateSelf()
        }

        /** Around the picture: Aliucord makes room for decorations with padding on the avatar in chat. */
        fun fit() = setBounds(
            avatar.paddingLeft,
            avatar.paddingTop,
            Math.max(avatar.paddingLeft, avatar.width - avatar.paddingRight),
            Math.max(avatar.paddingTop, avatar.height - avatar.paddingBottom),
        )

        override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) = fit()

        override fun draw(canvas: Canvas) {
            if (color == 0) return
            val size = Math.min(bounds.width(), bounds.height()).toFloat()
            if (size <= 0) return
            paint.color = color
            paint.strokeWidth = Math.max(thinnest, size * 0.05f) * thickness
            val half = (size - paint.strokeWidth) / 2
            val x = bounds.exactCenterX()
            val y = bounds.exactCenterY()
            val corner = if (AvatarShape.isOn(avatar)) AvatarShape.corner else null
            if (corner == null) {
                canvas.drawCircle(x, y, half, paint)
            } else {
                // Its outer edge has the avatar's corners.
                val radius = Math.max(0f, size * corner - paint.strokeWidth / 2)
                canvas.drawRoundRect(x - half, y - half, x + half, y + half, radius, radius, paint)
            }
        }

        override fun setAlpha(alpha: Int) {}

        override fun setColorFilter(filter: ColorFilter?) {}

        @Deprecated("Deprecated in Java")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    companion object {
        // The colors of 126.21's own status icons.
        private const val ONLINE = 0xFF3BA55C.toInt()
        private const val IDLE = 0xFFFAA61A.toInt()
        private const val DND = 0xFFED4245.toInt()
        private const val STREAMING = 0xFF593695.toInt()

        private val presences by lazy {
            StoreUserPresence::class.java.methods.first { it.name == "getPresences" && it.returnType == Map::class.java }
        }

        /** What Discord knows of [user]'s status. It isn't sent everyone's in big servers. */
        fun presenceOf(user: Long): Presence? =
            (presences.invoke(StoreStream.getPresences()) as? Map<*, *>)?.get(user) as? Presence

        private fun colorOf(presence: Presence?): Int {
            val status = Devices.codeOf(presence?.status)
            if (presence == null || status == Devices.NONE) return 0
            if (PresenceUtils.INSTANCE.getStreamingActivity(presence) != null) return STREAMING
            return when (status) {
                Devices.IDLE -> IDLE
                Devices.DND -> DND
                else -> ONLINE
            }
        }
    }
}
