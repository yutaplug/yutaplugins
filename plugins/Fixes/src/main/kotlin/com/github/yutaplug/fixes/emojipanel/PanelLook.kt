package com.github.yutaplug.fixes.emojipanel

import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.RelativeLayout
import android.widget.TextView
import androidx.cardview.widget.CardView
import androidx.recyclerview.widget.RecyclerView
import com.discord.utilities.view.rounded.RoundedRelativeLayout
import com.discord.widgets.chat.input.expression.WidgetExpressionTray
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.modernlayout.ModernColors
import com.github.yutaplug.fixes.modernlayout.ModernShapes
import com.github.yutaplug.fixes.skintones.SkinTonesFix
import com.google.android.material.appbar.AppBarLayout
import com.lytefast.flexinput.fragment.FlexInputFragment

/**
 * Newer Discord's look for one emoji, GIF and sticker panel, as far as [parts] says: a [PanelHandle] at its top, rounded
 * corners there, rounder tabs, and a search box with a line around it and its icon in front. The views stay Discord's
 * own, where other fixes look for them.
 */
internal class PanelLook private constructor(
    private val fragment: WidgetExpressionTray,
    private val root: ViewGroup,
    private val tray: ViewGroup,
    private val parts: Parts,
    private val normalHeight: () -> Int,
) {
    /**
     * What a panel gets: rounded corners, rounder tabs, the newer search box, a lower search box and tabs, and dragging,
     * by its bar only or also anywhere else.
     */
    class Parts(
        val corners: Boolean,
        val tabs: Boolean,
        val search: Boolean,
        val lowerTop: Boolean,
        val drag: Boolean,
        val dragAnywhere: Boolean,
    ) {
        val any: Boolean get() = corners || tabs || search || lowerTop || drag
    }

    private val context = root.context
    private val undos = ArrayList<() -> Unit>()

    init {
        // The fix only has this weakly: the panel's own view keeps it.
        root.setTag(tagKey, this)
        undos.add { root.setTag(tagKey, null) }
    }

    private fun dp(value: Int) = ThemeUi.dp(context, value)

    private fun <T : View> find(name: String): T? = root.findViewById(ThemeUi.resourceId(name, "id"))

    private fun apply() {
        val landing = find<ViewGroup>("expression_tray_landing_page")
        if (parts.drag) addHandle(landing, find("expression_tray_detail_page"))
        landing?.let { fillHeight(it) }
        if (parts.corners) roundTop()
        if (parts.tabs) restyleTabs()
        if (parts.search) restyleSearch()
        // Last: it counts with the space around the rounder tabs.
        if (parts.lowerTop) lowerTop()
    }

    private fun addHandle(vararg pages: View?) {
        for (page in pages) {
            val params = page?.layoutParams as? ViewGroup.MarginLayoutParams ?: continue
            val before = params.topMargin
            params.topMargin = dp(HANDLE_SPACE)
            page.layoutParams = params
            undos.add {
                params.topMargin = before
                page.layoutParams = params
            }
        }
        val handle = PanelHandle(
            tray,
            normalHeight,
            { taller -> find<ViewGroup>("expression_tray_landing_page")?.let { fit(it, taller) } },
            // Its view model.
            { (fragment.parentFragment as? FlexInputFragment)?.s?.hideExpressionTray() },
        )
        // Reaches into the empty space above the tabs, to be easier to grab.
        val touches = PanelTouches(handle, parts.dragAnywhere)
        moveAll(root, touches)
        touches.addView(handle, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(HANDLE_TOUCH), Gravity.TOP))
        root.addView(touches, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        // Or a tap between the panel's parts would reach the text box it's over.
        val clickable = tray.isClickable
        tray.isClickable = true
        undos.add {
            tray.isClickable = clickable
            handle.reset()
            touches.removeView(handle)
            root.removeView(touches)
            moveAll(touches, root)
        }
    }

    /** With their layout params: both are FrameLayouts. */
    private fun moveAll(from: ViewGroup, to: ViewGroup) {
        while (from.childCount > 0) {
            val view = from.getChildAt(0)
            from.removeViewAt(0)
            to.addView(view)
        }
    }

    /**
     * Discord gives what's below the search box a height of its own, and only works it out again when that box
     * scrolls or changes, not when the panel's height does.
     */
    private fun fillHeight(landing: ViewGroup) {
        val fit = View.OnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom - top == oldBottom - oldTop) return@OnLayoutChangeListener
            // Not in the middle of a layout.
            landing.post { fit(landing) }
        }
        landing.addOnLayoutChangeListener(fit)
        undos.add {
            landing.removeOnLayoutChangeListener(fit)
            landing.post { fit(landing) }
        }
    }

    /** [taller] is how much [landing] is about to grow: set along with the panel's height, so its bottom never lags behind. */
    private fun fit(landing: ViewGroup, taller: Int = 0) {
        if (landing.childCount < 2 || landing.height == 0) return
        val bar = landing.getChildAt(0) as? AppBarLayout ?: return
        val content = landing.getChildAt(1)
        val params = content.layoutParams
        val wanted = landing.height + taller - bar.bottom
        // Still MATCH_PARENT before its first layout, which sets it right.
        if (params.height < 0 || params.height == wanted || wanted <= 0) return
        params.height = wanted
        content.layoutParams = params
    }

    private fun roundTop() {
        val outline = tray.outlineProvider
        val clipped = tray.clipToOutline
        ModernShapes.roundTop(tray, dp(16))
        undos.add {
            tray.outlineProvider = outline
            tray.clipToOutline = clipped
        }
    }

    private fun restyleTabs() {
        val tabs = find<ViewGroup>("expression_tray_segmented_control") ?: return
        val background = tabs.background
        val padding = tabs.paddingTop
        tabs.background = GradientDrawable().apply {
            setColor(ThemeUi.color(context, "colorBackgroundSecondaryAlt", 0))
            cornerRadius = dp(10).toFloat()
        }
        tabs.setPadding(dp(2), dp(2), dp(2), dp(2))
        undos.add {
            tabs.background = background
            tabs.setPadding(padding, padding, padding, padding)
        }
        var i = 0
        while (i < tabs.childCount) {
            val tab = tabs.getChildAt(i++) as? CardView ?: continue
            val radius = tab.radius
            tab.radius = dp(8).toFloat()
            undos.add { tab.radius = radius }
        }
    }

    private fun restyleSearch() {
        val box = find<RoundedRelativeLayout>("expression_tray_search_bar") ?: return
        val background = box.background
        box.background = GradientDrawable().apply {
            setColor(ThemeUi.color(context, "colorBackgroundTertiary", 0))
            cornerRadius = dp(8).toFloat()
            setStroke(dp(1), ModernColors.line(context))
        }
        round(box, dp(8).toFloat())
        undos.add {
            box.background = background
            round(box, dp(4).toFloat())
        }
        val icon = find<View>("expression_tray_search_icon") ?: return
        val text = find<TextView>("expression_tray_search_button") ?: return
        val iconParams = icon.layoutParams as? RelativeLayout.LayoutParams ?: return
        val start = text.paddingStart
        iconParams.removeRule(RelativeLayout.ALIGN_PARENT_END)
        iconParams.addRule(RelativeLayout.ALIGN_PARENT_START)
        icon.layoutParams = iconParams
        text.setPaddingRelative(dp(40), text.paddingTop, text.paddingEnd, text.paddingBottom)
        undos.add {
            iconParams.removeRule(RelativeLayout.ALIGN_PARENT_START)
            iconParams.addRule(RelativeLayout.ALIGN_PARENT_END)
            icon.layoutParams = iconParams
            text.setPaddingRelative(start, text.paddingTop, text.paddingEnd, text.paddingBottom)
        }
    }

    /**
     * The tabs and the search box as low as newer Discord's, instead of about 35 and 40dp. As least heights, so a big
     * font size still fits.
     */
    private fun lowerTop() {
        val tabs = find<ViewGroup>("expression_tray_segmented_control")
        if (tabs != null) {
            val height = dp(TABS_HEIGHT) - tabs.paddingTop - tabs.paddingBottom
            var i = 0
            while (i < tabs.childCount) {
                val name = tabs.getChildAt(i++).findViewById<TextView>(ThemeUi.resourceId("card_segment_text", "id")) ?: continue
                lower(name, 0, height)
            }
        }
        val box = find<ViewGroup>("expression_tray_search_bar") ?: return
        find<TextView>("expression_tray_search_button")?.let { lower(it, dp(4), dp(SEARCH_HEIGHT)) }
        find<View>("expression_tray_search_icon")?.let { lower(it, dp(6)) }
        // Next to the box, and otherwise taller than it.
        val hand = (box.parent as? View)?.findViewWithTag<View>(SkinTonesFix.BUTTON_TAG) ?: return
        val params = hand.layoutParams
        val before = params.height
        params.height = dp(SEARCH_HEIGHT)
        hand.layoutParams = params
        lower(hand, dp(6))
        undos.add {
            params.height = before
            hand.layoutParams = params
        }
    }

    /** Gives [view] [padding] above and below, and a text also [height] at least. */
    private fun lower(view: View, padding: Int, height: Int = 0) {
        val top = view.paddingTop
        val bottom = view.paddingBottom
        val text = view as? TextView
        val least = text?.minHeight ?: 0
        view.setPaddingRelative(view.paddingStart, padding, view.paddingEnd, padding)
        text?.minHeight = height
        undos.add {
            view.setPaddingRelative(view.paddingStart, top, view.paddingEnd, bottom)
            // -1 when it's counted in lines.
            text?.minHeight = Math.max(0, least)
        }
    }

    private fun round(box: RoundedRelativeLayout, radius: Float) {
        box.updateTopLeftRadius(radius)
        box.updateTopRightRadius(radius)
        box.updateBottomLeftRadius(radius)
        box.updateBottomRightRadius(radius)
    }

    fun undo() {
        for (undo in undos) undo()
        undos.clear()
    }

    companion object {
        /** Whether section names are written as they are instead of in capitals, also by Collapsible emoji sections. */
        @Volatile var plainNames = false

        /** In dp: what the handle adds to the panel, and how far down it can be grabbed. */
        const val HANDLE_SPACE = 12
        private const val HANDLE_TOUCH = 24

        /** In dp, measured in a screenshot of Discord 205's Android app. */
        private const val TABS_HEIGHT = 32
        private const val SEARCH_HEIGHT = 36

        /** Null when the panel has it already, or isn't in the chat box. */
        fun make(fragment: WidgetExpressionTray, parts: Parts, normalHeight: () -> Int): PanelLook? {
            val root = fragment.view as? ViewGroup ?: return null
            val tray = root.parent as? ViewGroup ?: return null
            if (root.getTag(tagKey) != null) return null
            return PanelLook(fragment, root, tray, parts, normalHeight).also { it.apply() }
        }

        /** Where a panel's view keeps its look. */
        private val tagKey by lazy { ThemeUi.resourceId("expression_tray_toolbar", "id") }

        /**
         * Makes the row of categories at the bottom of an emoji or sticker picker as low as newer Discord's, 40dp.
         * Discord sets its 48dp again and again, and adds 8dp below it since Android 10, so the panel's picker goes on
         * that much further down instead, out of sight.
         */
        fun lowerBar(picker: View, lower: Boolean) {
            val params = picker.layoutParams as? ViewGroup.MarginLayoutParams ?: return
            val bar = picker.findViewById<View>(ThemeUi.resourceId("emoji_picker_bottom_bar", "id"))
                ?: picker.findViewById(ThemeUi.resourceId("sticker_picker_bottom_bar", "id")) ?: return
            val less = if (lower) ThemeUi.dp(picker.context, 8) else 0
            val extra = if (lower && Build.VERSION.SDK_INT >= 29) ThemeUi.dp(picker.context, 8) else 0
            bar.setPadding(bar.paddingLeft, bar.paddingTop, bar.paddingRight, less)
            params.bottomMargin = -(less + extra)
            picker.layoutParams = params
        }

        /** One category's icon: closer to the next, and on a circle while it's picked, instead of below a line. */
        fun restyleCategory(item: View) {
            val frame = item as? FrameLayout ?: return
            val context = frame.context
            // Discord shows this line for the picked category, so it's what becomes the circle.
            val mark = frame.findViewById<View>(ThemeUi.resourceId("overline", "id")) ?: return
            val width = frame.layoutParams ?: return
            width.width = ThemeUi.dp(context, 40)
            frame.layoutParams = width
            frame.removeView(mark)
            mark.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(ModernColors.pressed(context))
            }
            val size = ThemeUi.dp(context, 32)
            frame.addView(mark, 0, FrameLayout.LayoutParams(size, size, Gravity.CENTER))
            // A sticker pack's picture is as wide as the item.
            val picture = frame.getChildAt(1)?.layoutParams ?: return
            if (picture.width > ThemeUi.dp(context, 24)) {
                picture.width = ThemeUi.dp(context, 28)
                picture.height = ThemeUi.dp(context, 28)
            }
        }

        /** A section's name, bigger and not in capitals. */
        fun restyleHeader(header: View) {
            val name = header as? TextView ?: return
            name.isAllCaps = false
            name.textSize = 14f
        }

        /** Makes the rows of [list] again, for ones made before the look was turned on or off. */
        fun remake(list: RecyclerView) {
            val adapter = list.adapter ?: return
            list.adapter = null
            list.recycledViewPool.clear()
            list.adapter = adapter
        }
    }
}
