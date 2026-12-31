package com.github.yutaplug.fixes.squareavatars

import android.graphics.Outline
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewOutlineProvider
import b.f.g.f.c
import com.facebook.drawee.generic.GenericDraweeHierarchy
import com.facebook.drawee.view.DraweeView
import com.github.yutaplug.fixes.RoundPicture
import java.util.Collections
import java.util.WeakHashMap
import android.widget.ImageView

/**
 * The shape of avatars while Square avatars is on. The view itself is clipped, instead of having Fresco round the
 * picture: that also works for animated ones, fits any background, and the corners follow the view's size by
 * themselves. Everything runs on the main thread.
 */
internal object AvatarShape : ViewOutlineProvider() {
    /** The corners' radius as a part of the avatar's size, or null while avatars are round. */
    var corner: Float? = null
        private set

    /** The avatars this shaped, with what they had before. */
    private val shaped = WeakHashMap<View, Before>()

    /** Circles around or behind avatars that follow the shape. */
    private val circles: MutableSet<AvatarCircle> = Collections.newSetFromMap(WeakHashMap())

    /** Where avatars are square. */
    private var places: Set<AvatarPlace> = emptySet()

    /** Changes what's on screen too. With null, or outside of [places], avatars get their circles back. */
    fun change(corner: Float?, places: Set<AvatarPlace>) {
        this.corner = corner
        this.places = places
        for (avatar in ArrayList(shaped.keys)) {
            val before = shaped[avatar] ?: continue
            if (cornerAt(before.place) == null) {
                undo(avatar)
            } else {
                avatar.invalidateOutline()
                // What's drawn over or around it, like a status ring.
                avatar.invalidate()
                (avatar.parent as? View)?.invalidate()
            }
        }
        for (circle in ArrayList(circles)) circle.reshape()
    }

    /** [corner], or null where avatars are round. */
    fun cornerAt(place: AvatarPlace): Float? = if (places.contains(place)) corner else null

    /** Whether [link] is the picture of a person or a group DM. */
    fun isAvatar(link: String) = link.contains("/avatars/") || link.contains("default_avatar_") ||
        link.contains("/channel-icons/") || link.contains("group_dm_icon_") || link.contains("system_user_avatar")

    /** Whether [avatar] has the square shape now. */
    fun isOn(avatar: View) = corner != null && avatar.outlineProvider === this

    /** Runs each time an avatar is loaded, mostly for one that has the shape already. */
    fun apply(avatar: View) {
        if (corner != null) apply(avatar, AvatarPlace.of(avatar))
    }

    /** For views whose id doesn't say where they are. */
    fun apply(avatar: View, place: AvatarPlace) {
        if (cornerAt(place) == null) return
        val hierarchy = hierarchyOf(avatar) ?: return
        val rounding: c? = hierarchy.c
        if (avatar.outlineProvider !== this) {
            shaped[avatar] = Before(place, rounding, avatar.outlineProvider, avatar.clipToOutline)
            avatar.outlineProvider = this
            avatar.clipToOutline = true
        }
        if (rounding != null) hierarchy.s(null)
    }

    /** For avatars Fixes draws itself, whose view has no shape of its own: round, or square while that's on. */
    fun applyOrRound(avatar: ImageView, place: AvatarPlace = AvatarPlace.ELSEWHERE) =
        if (cornerAt(place) == null) RoundPicture.apply(avatar) else apply(avatar, place)

    /** [view] shows something else now, or avatars are round again. */
    fun undo(view: View) {
        val before = shaped.remove(view) ?: return
        if (view.outlineProvider === this) {
            view.outlineProvider = before.outline
            view.clipToOutline = before.clipped
        }
        hierarchyOf(view)?.s(before.rounding)
        view.invalidate()
        (view.parent as? View)?.invalidate()
    }

    /** [circle], or one that follows the avatars' shape while that's square. */
    fun follow(circle: Drawable, place: AvatarPlace): Drawable {
        if (cornerAt(place) == null || circle !is GradientDrawable) return circle
        return AvatarCircle(circle, place).also { circles.add(it) }
    }

    private fun hierarchyOf(view: View) = (view as? DraweeView<*>)?.hierarchy as? GenericDraweeHierarchy

    override fun getOutline(view: View, outline: Outline) {
        val left = view.paddingLeft
        val top = view.paddingTop
        val right = view.width - view.paddingRight
        val bottom = view.height - view.paddingBottom
        if (right <= left || bottom <= top) {
            outline.setEmpty()
            return
        }
        outline.setRoundRect(left, top, right, bottom, Math.min(right - left, bottom - top) * (corner ?: 0.5f))
    }

    private class Before(val place: AvatarPlace, val rounding: c?, val outline: ViewOutlineProvider?, val clipped: Boolean)
}
