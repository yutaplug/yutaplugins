package com.github.yutaplug.fixes.profilestyles

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.cardview.widget.CardView
import com.discord.views.segmentedcontrol.SegmentedControlContainer
import com.google.android.material.textfield.TextInputLayout
import com.aliucord.Utils
import com.discord.stores.StoreStream
import com.discord.views.user.UserAvatarPresenceView
import com.github.yutaplug.fixes.fakenitro.ProfilePart
import com.github.yutaplug.fixes.fakenitro.ProfileSources
import com.github.yutaplug.fixes.modernprofile.EditButtons
import java.util.Arrays
import java.util.WeakHashMap

/**
 * Profile colors, frames and effects on the user sheet (Discord's profile screen in 126.21). Each open sheet gets an
 * effect view over its content, as large as it and scrolling with it, and a frame view on the bottom sheet itself,
 * at its top edge; they're filled once the profile's looks are known ([ProfileLooks]).
 */
internal class SheetLooks(private val fix: ProfileStylesFix) {
    /** Open sheets' content, with the user and server they show. The value holds no view. */
    private val sheets = WeakHashMap<ViewGroup, LongArray>()

    private val onLooks: (Long) -> Unit = { userId -> refresh(userId) }

    private val headerId by lazy { Utils.getResId("user_sheet_profile_header_view", "id") }
    private val bottomSheetId by lazy { Utils.getResId("design_bottom_sheet", "id") }

    fun start() {
        ProfileLooks.listeners.add(onLooks)
        ProfileLooks.paintsColors = fix.isOptionOn(fix.profileColors)
    }

    fun stop() {
        ProfileLooks.listeners.remove(onLooks)
        ProfileLooks.paintsColors = false
        for (container in ArrayList(sheets.keys)) {
            container.findViewById<View>(EFFECT_ID)?.let { container.removeView(it) }
            val sheet = bottomSheetOf(container) ?: continue
            sheet.findViewById<View>(FRAME_ID)?.let { sheet.removeView(it) }
            sheet.clipChildren = true
            (sheet.parent as? ViewGroup)?.clipChildren = true
        }
        sheets.clear()
    }

    /** A sheet was made: [root] is its view, [args] its arguments. */
    fun attach(root: View, args: Bundle?) {
        val container = (root as? ViewGroup)?.getChildAt(0) as? FrameLayout ?: return
        val userId = args?.getLong("ARG_USER_ID") ?: return
        if (userId == 0L) return
        val guildId = args.getLong("ARG_GUILD_ID", 0L)
        if (container.findViewById<View>(EFFECT_ID) == null) {
            val match = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            container.addView(EffectView(container.context).apply { id = EFFECT_ID }, match)
        }
        sheets[container] = longArrayOf(userId, guildId)
        apply(container, userId, guildId)
        // The profile is only put in the bottom sheet after this, and the frame goes on the bottom sheet.
        container.post { sheets[container]?.let { apply(container, it[0], it[1]) } }
    }

    private fun refresh(userId: Long) {
        for ((container, key) in ArrayList(sheets.entries)) {
            if (key[0] == userId) apply(container, userId, key[1])
        }
    }

    private fun apply(container: ViewGroup, userId: Long, guildId: Long) {
        val look = ProfileLooks.get(userId, guildId) ?: return
        val colors = if (fix.isOptionOn(fix.profileColors)) {
            ProfileSources.pick(ProfilePart.COLORS, userId, look.themeColors, look.hiddenColors)
        } else {
            null
        }
        // Switched to the other colors, or to none.
        val painted = container.getTag(COLORS_TAG) as? Painted
        if (painted != null && !Arrays.equals(painted.colors, colors)) unpaint(container, painted)
        if (colors != null) paintColors(container, colors)
        val frameSku = if (fix.isOptionOn(fix.profileFrames)) look.frameSku else 0L
        frameOf(container, frameSku != 0L)?.let { showFrameSku(frameSku, it) }
        container.findViewById<EffectView>(EFFECT_ID)
            ?.showSku(if (fix.isOptionOn(fix.profileEffects)) look.effectSku else 0L)
    }

    /** The bottom sheet (Material's `design_bottom_sheet`) the profile is in, once it's in one. */
    private fun bottomSheetOf(container: View): ViewGroup? {
        var at = container.parent as? View
        var depth = 0
        while (at != null && depth++ < 6) {
            if (at.id == bottomSheetId) return at as? ViewGroup
            at = at.parent as? View
        }
        return null
    }

    /**
     * The sheet's frame view, made when [make] and there's none yet. It's the bottom sheet's last child, over the
     * profile; the bottom sheet and the screen around it stop clipping their children so it can reach above them.
     */
    private fun frameOf(container: View, make: Boolean): FrameView? {
        val sheet = bottomSheetOf(container) ?: return null
        (sheet.findViewById<View>(FRAME_ID) as? FrameView)?.let { return it }
        if (!make) return null
        sheet.clipChildren = false
        (sheet.parent as? ViewGroup)?.clipChildren = false
        val view = FrameView(sheet.context).apply { id = FRAME_ID }
        sheet.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return view
    }

    /**
     * The profile's two colors as the sheet's background, top to bottom, dimmed like Discord's client does so the
     * text stays readable; the sheet's own section backgrounds are cleared or made see-through over them.
     */
    private fun paintColors(container: ViewGroup, colors: IntArray) {
        if (container.getTag(COLORS_TAG) == null) {
            val light = StoreStream.getUserSettingsSystem().theme == "light"
            val veil = if (light) Color.WHITE else Color.BLACK
            val top = NamePainter.mix(colors[0], veil, VEIL)
            val bottom = NamePainter.mix(colors[1], veil, VEIL)
            val painted = Painted(colors, top, if (light) LIGHT_SECTION else DARK_SECTION)
            container.setTag(COLORS_TAG, painted)
            (container.parent as? View)?.let {
                painted.keep(it)
                it.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(top, bottom))
            }
        }
        paintSections(container)
        paintHeader(container)
    }

    /** Gives the sheet the colors back that it had before [paintColors]. */
    private fun unpaint(container: ViewGroup, painted: Painted) {
        container.setTag(COLORS_TAG, null)
        val header = container.findViewById<View>(headerId)
        painted.fillOf(header)?.let { fill ->
            header.findViewById<UserAvatarPresenceView>(Utils.getResId("large_avatar", "id"))?.setAvatarBackgroundColor(fill)
        }
        painted.restore()
        EditButtons.blendOut(container)
    }

    /** The [colors] a sheet is painted in, and how its views were before. Kept as the tag of its content. */
    private class Painted(val colors: IntArray, val top: Int, val section: Int) {
        /** Weak, as Discord makes some views again while the sheet is open. */
        private val before = WeakHashMap<View, Before>()

        /** Called before [view] is changed, also when it already was. */
        fun keep(view: View) {
            if (!before.containsKey(view)) before[view] = Before(view)
        }

        fun fillOf(view: View?): Int? = before[view]?.fill

        fun restore() {
            for (entry in ArrayList(before.entries)) entry.value.restore(entry.key ?: continue)
        }
    }

    /** How a view was before it was painted. Doesn't hold the view. */
    private class Before(view: View) {
        private val background: Drawable? = view.background

        /** Only the color: Android changes that in the drawable itself. */
        val fill: Int? = (background as? ColorDrawable)?.color
        private val elevation = view.elevation
        private val card = (view as? CardView)?.cardBackgroundColor
        private val cardElevation = (view as? CardView)?.cardElevation ?: 0f
        private val boxColor = (view as? TextInputLayout)?.boxBackgroundColor ?: 0
        private val textBackground = (view as? TextInputLayout)?.editText?.background
        private val stroke = (view as? TextInputLayout)?.boxStrokeColor ?: 0
        private val strokeWidth = (view as? TextInputLayout)?.boxStrokeWidth ?: 0
        private val strokeWidthFocused = (view as? TextInputLayout)?.boxStrokeWidthFocused ?: 0

        fun restore(view: View) {
            when {
                view is CardView -> {
                    view.setCardBackgroundColor(card)
                    view.cardElevation = cardElevation
                }
                view is TextInputLayout -> {
                    view.editText?.background = textBackground
                    view.boxBackgroundColor = boxColor
                    view.boxStrokeColor = stroke
                    view.boxStrokeWidth = strokeWidth
                    view.boxStrokeWidthFocused = strokeWidthFocused
                }
                else -> {
                    if (fill != null) view.setBackgroundColor(fill) else view.background = background
                    view.elevation = elevation
                }
            }
        }
    }

    /**
     * Makes the sheet's sections see-through over the profile colors. Discord fills some sections in later (the
     * activity, the server section with its admin actions), so this runs again each time the sheet updates.
     */
    fun paintSections(anywhereInSheet: View) {
        val container = sheetOf(anywhereInSheet) ?: return
        val painted = container.getTag(COLORS_TAG) as? Painted ?: return
        val content = container.findViewById<ViewGroup>(Utils.getResId("user_sheet_content", "id")) ?: return
        clearSections(content, painted, 0)
        EditButtons.blendIn(container, painted.section)
    }

    private fun clearSections(group: ViewGroup, painted: Painted, depth: Int) {
        val section = painted.section
        var index = 0
        while (index < group.childCount) {
            val child = group.getChildAt(index++)
            // The header keeps its banner color; [paintHeader] does it.
            if (child.id == headerId) continue
            // Tabs (Profile board's) color their own segments to show which is picked.
            if (child is SegmentedControlContainer) continue
            when {
                child is CardView -> {
                    if (child.cardBackgroundColor.defaultColor != section) {
                        painted.keep(child)
                        child.setCardBackgroundColor(section)
                        child.cardElevation = 0f
                    }
                    // The note's text field draws its own filled box inside its card.
                    if (depth < MAX_DEPTH) clearSections(child, painted, depth + 1)
                }
                child is TextInputLayout -> {
                    painted.keep(child)
                    // Its box is the text field's background (Discord's style fills it with the screen's color).
                    child.boxBackgroundColor = Color.TRANSPARENT
                    child.editText?.let { if (it.background != null) it.background = null }
                    // Its focused underline showed against the profile colors once the box was see-through.
                    if (child.boxStrokeColor != Color.TRANSPARENT) {
                        child.boxStrokeColor = Color.TRANSPARENT
                        child.boxStrokeWidth = 0
                        child.boxStrokeWidthFocused = 0
                    }
                }
                child.background is ColorDrawable -> {
                    painted.keep(child)
                    child.setBackgroundColor(Color.TRANSPARENT)
                    child.elevation = 0f
                    if (child is ViewGroup && depth < MAX_DEPTH) clearSections(child, painted, depth + 1)
                }
                child is ViewGroup && depth < MAX_DEPTH -> clearSections(child, painted, depth + 1)
            }
        }
    }

    /** The header's own background, the ring around the avatar, and the banner when it has no image. */
    fun paintHeader(anywhereInSheet: View) {
        val container = sheetOf(anywhereInSheet) ?: return
        val painted = container.getTag(COLORS_TAG) as? Painted ?: return
        val header = container.findViewById<View>(headerId) ?: return
        painted.keep(header)
        header.setBackgroundColor(Color.TRANSPARENT)
        header.findViewById<UserAvatarPresenceView>(Utils.getResId("large_avatar", "id"))?.setAvatarBackgroundColor(painted.top)
        header.findViewById<View>(Utils.getResId("banner", "id"))?.let {
            painted.keep(it)
            it.setBackgroundColor(painted.colors[0])
        }
    }

    /** The open sheet a view is in, if any. */
    private fun sheetOf(view: View): ViewGroup? {
        var at: View? = view
        var depth = 0
        while (at != null && depth++ < 8) {
            if (at is ViewGroup && sheets.containsKey(at)) return at
            at = at.parent as? View
        }
        return null
    }

    companion object {
        private val FRAME_ID = View.generateViewId()
        private val EFFECT_ID = View.generateViewId()
        private val COLORS_TAG get() = TagKeys.sheetColors

        /** The color of the cards on the profile [view] is in, or null when it isn't in its own colors (yet). */
        fun cardColorAround(view: View): Int? {
            var at: View? = view
            var depth = 0
            while (at != null && depth++ < 8) {
                (at.getTag(COLORS_TAG) as? Painted)?.let { return it.section }
                at = at.parent as? View
            }
            return null
        }

        /** How far the colors are dimmed toward the theme's background, as Discord's client does (60%). */
        private const val VEIL = 0.6f

        /** Sections over the profile colors: a light veil in the light theme, a dark one otherwise. */
        private const val LIGHT_SECTION = 0x66FFFFFF
        private const val DARK_SECTION = 0x33000000
        private const val MAX_DEPTH = 4
    }
}
