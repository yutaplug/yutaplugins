package com.github.yutaplug.fixes.devicestatus

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.view.View
import android.view.ViewGroup
import com.aliucord.Utils
import com.discord.models.presence.Presence
import com.discord.stores.StoreStream
import com.discord.stores.StoreUserPresence
import com.discord.utilities.presence.PresenceUtils
import com.discord.views.StatusView
import com.discord.views.sticker.StickerView
import com.discord.views.user.UserAvatarPresenceView
import com.facebook.drawee.view.DraweeView
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.squareavatars.AvatarShape
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/**
 * Rings around avatars in their person's status color, drawn over the avatar's edge in its overlay, so its layout,
 * decoration and status dot stay as they are. With [outside] they're drawn around the picture instead ([OuterRing]).
 * Offline people have none. Everything runs on the main thread.
 */
internal class StatusRings {
    /** The avatars that were given a ring. Weak both ways: a ring knows its view. */
    private val rings = WeakHashMap<View, WeakReference<Ring>>()

    /** The chat's avatars and their authors, since its rows aren't filled again when someone's status changes. */
    private val inChat = WeakHashMap<View, Long>()

    @Volatile
    private var waiting = false

    /** Whether rings go around the picture instead of over its edge. Set before any is shown. */
    var outside = false

    /** How thick the rings are, compared to normal. */
    var thickness = 1f
        set(value) {
            if (field == value) return
            field = value
            for (ring in ArrayList(rings.values)) ring.get()?.redraw()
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
        if (outside) ring.placeOutside()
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
            ring.removeOutside()
        }
        rings.clear()
    }

    private abstract class Drawn : Drawable() {
        override fun setAlpha(alpha: Int) {}

        override fun setColorFilter(filter: ColorFilter?) {}

        @Deprecated("Deprecated in Java")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    private inner class Ring(val avatar: View) : Drawn(), View.OnLayoutChangeListener {
        /** On small avatars, at normal thickness. */
        private val thinnest = ThemeUi.dp(avatar.context, 2).toFloat()
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private var outer: OuterRing? = null

        var color = 0
            private set

        /** The avatar's corners as a part of its size, or null while it's round. */
        val corner get() = if (AvatarShape.isOn(avatar)) AvatarShape.corner else null

        fun show(wanted: Int) {
            if (wanted == color) return
            color = wanted
            redraw()
        }

        fun redraw() {
            invalidateSelf()
            outer?.redraw()
        }

        fun widthFor(size: Float) = Math.max(thinnest, size * 0.05f) * thickness

        /** Draws around the picture from now on, also when the avatar was moved to another place. */
        fun placeOutside() {
            val host = avatar.parent as? ViewGroup ?: return
            // Each time, since what changes the bottom bar puts these back when it's turned off.
            if (host.parent?.parent is UserAvatarPresenceView) makeRoomAround(host)
            if (outer?.host === host) return
            removeOutside()
            outer = OuterRing(this, host).also { it.add() }
        }

        fun removeOutside() {
            outer?.remove()
            outer = null
        }

        /** Around the picture: Aliucord makes room for decorations with padding on the avatar in chat. */
        fun fit() = setBounds(
            avatar.paddingLeft,
            avatar.paddingTop,
            Math.max(avatar.paddingLeft, avatar.width - avatar.paddingRight),
            Math.max(avatar.paddingTop, avatar.height - avatar.paddingBottom),
        )

        override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) {
            fit()
            if (l != ol || t != ot || r != or || b != ob) outer?.redraw()
        }

        override fun draw(canvas: Canvas) {
            if (color == 0 || outer?.decorated == false) return
            val size = Math.min(bounds.width(), bounds.height()).toFloat()
            if (size <= 0) return
            paint.color = color
            paint.strokeWidth = widthFor(size)
            val half = (size - paint.strokeWidth) / 2
            val x = bounds.exactCenterX()
            val y = bounds.exactCenterY()
            val corner = corner
            if (corner == null) {
                canvas.drawCircle(x, y, half, paint)
            } else {
                // Its outer edge has the avatar's corners.
                val radius = Math.max(0f, size * corner - paint.strokeWidth / 2)
                canvas.drawRoundRect(x - half, y - half, x + half, y + half, radius, radius, paint)
            }
        }
    }

    /**
     * A ring around the picture, in the overlay of what the avatar is in ([host]), since the avatar's own is cut off at
     * its edge. That's over the status dot in lists, so the dot's shape is left out of it. While the person's decoration
     * shows, which has the same place, [ring] draws it over the picture's edge as usual.
     */
    private class OuterRing(private val ring: Ring, val host: ViewGroup) : Drawn(), View.OnLayoutChangeListener {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val path = Path()
        private val hole = Path()
        private val area = RectF()

        private var dot: StatusView? = null
        private var decoration: View? = null

        /** How many views [host] had when those two were looked up. */
        private var views = -1

        var decorated = false
            private set

        fun add() {
            findViews()
            host.overlay.add(this)
            redraw()
        }

        fun remove() {
            dot?.removeOnLayoutChangeListener(this)
            host.overlay.remove(this)
            host.invalidate()
        }

        fun redraw() = host.invalidate()

        private fun findViews() {
            if (views == host.childCount) return
            views = host.childCount
            dot?.removeOnLayoutChangeListener(this)
            dot = null
            decoration = null
            var i = 0
            while (i < views) {
                val view = host.getChildAt(i++)
                if (view is StatusView) dot = view else if (decoration == null && isDecoration(view)) decoration = view
            }
            dot?.addOnLayoutChangeListener(this)
        }

        /** Aliucord and Fixes make those in code: they have no id from a layout, and an exact, square size. */
        private fun isDecoration(view: View): Boolean {
            if (view === ring.avatar || (view !is DraweeView<*> && view !is StickerView)) return false
            if (view.id != View.NO_ID && view.id ushr 24 != 0) return false
            val params = view.layoutParams ?: return false
            return params.width > 0 && params.width == params.height
        }

        /** The dot moved or got another size, like a phone's. */
        override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) {
            if (l != ol || t != ot || r != or || b != ob) redraw()
        }

        override fun draw(canvas: Canvas) {
            findViews()
            val avatar = ring.avatar
            // Where it is now, as Compact messages moves it.
            val left = avatar.x + avatar.paddingLeft
            val top = avatar.y + avatar.paddingTop
            val width = avatar.width - avatar.paddingLeft - avatar.paddingRight
            val height = avatar.height - avatar.paddingTop - avatar.paddingBottom
            val size = Math.min(width, height).toFloat()
            val x = left + width / 2f
            val y = top + height / 2f

            val isDecorated = decoration.let {
                it != null && it.visibility == View.VISIBLE &&
                    Math.abs(it.x + it.width / 2f - x) < size / 4 && Math.abs(it.y + it.height / 2f - y) < size / 4
            }
            if (isDecorated != decorated) {
                decorated = isDecorated
                // Not while drawing. The avatar draws the ring from the next frame on, or no longer.
                avatar.post { avatar.invalidate() }
            }
            if (isDecorated || ring.color == 0 || size <= 0 || avatar.parent !== host || avatar.visibility != View.VISIBLE) return

            // It starts a little inside, or what's behind would show between the two smooth edges.
            val inner = size / 2 - 0.5f
            val outer = size / 2 + ring.widthFor(size)
            val corner = ring.corner
            path.rewind()
            addShape(path, x, y, outer, if (corner == null) outer else size * corner + outer - size / 2)
            hole.rewind()
            addShape(hole, x, y, inner, if (corner == null) inner else size * corner)
            path.op(hole, Path.Op.DIFFERENCE)
            val dot = dot
            if (dot != null && dot.visibility == View.VISIBLE && dot.width > 0) {
                hole.rewind()
                // The shape Discord fills behind its icon.
                area.set(dot.x, dot.y, dot.x + dot.width, dot.y + dot.height)
                if (dot.m) {
                    hole.addCircle(area.centerX(), area.centerY(), area.width() / 2, Path.Direction.CW)
                } else {
                    hole.addRoundRect(area, dot.j, dot.j, Path.Direction.CW)
                }
                path.op(hole, Path.Op.DIFFERENCE)
            }
            paint.color = ring.color
            canvas.drawPath(path, paint)
        }

        private fun addShape(to: Path, x: Float, y: Float, half: Float, radius: Float) {
            area.set(x - half, y - half, x + half, y + half)
            to.addRoundRect(area, radius, radius, Path.Direction.CW)
        }
    }

    companion object {
        private val presences by lazy {
            StoreUserPresence::class.java.methods.first { it.name == "getPresences" && it.returnType == Map::class.java }
        }

        /** What Discord knows of [user]'s status. It isn't sent everyone's in big servers. */
        fun presenceOf(user: Long): Presence? =
            (presences.invoke(StoreStream.getPresences()) as? Map<*, *>)?.get(user) as? Presence

        private fun colorOf(presence: Presence?): Int {
            val status = Devices.codeOf(presence?.status)
            if (presence == null || status == Devices.NONE) return 0
            val streams = PresenceUtils.INSTANCE.getStreamingActivity(presence) != null
            return if (streams) StatusColors.streaming else StatusColors.of(status)
        }

        /**
         * Discord's avatar with a status is as big as its picture in the bottom bar, and everything around it cuts off
         * what's outside. [container] holds the picture. Never put back, as other fixes want the same there and it
         * changes nothing without a ring.
         */
        private fun makeRoomAround(container: ViewGroup) {
            val inner = container.parent as? ViewGroup ?: return
            val whole = inner.parent as? ViewGroup ?: return
            if (inner.clipChildren) inner.clipChildren = false
            if (whole.clipChildren) whole.clipChildren = false
            val around = whole.parent as? ViewGroup ?: return
            if (around.clipChildren) around.clipChildren = false
            if (around.clipToPadding) around.clipToPadding = false
        }
    }
}
