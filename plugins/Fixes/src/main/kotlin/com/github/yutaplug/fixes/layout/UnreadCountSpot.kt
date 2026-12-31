package com.github.yutaplug.fixes.layout

import android.graphics.Rect
import android.view.TouchDelegate
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.github.yutaplug.fixes.ThemeUi
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/**
 * Places the unread count of the bar above a chat once its menu button, which Discord draws it on, is hidden: before
 * the channel's icon, with the title moved to make room, or on the icon's corner like it sat on the button. Tapping it
 * does what the button did.
 */
internal class UnreadCountSpot(private val iconId: Int) {
    /** Each title's placer. The title itself keeps it alive, as its listener: it holds views of the same screen. */
    private val placers = WeakHashMap<ViewGroup, WeakReference<Placer>>()

    /** Puts [count] next to [title]'s icon, now and each time the title is laid out again. Tapping it runs [onTap]. */
    fun show(title: ViewGroup, count: TextView, onIcon: Boolean, onTap: () -> Unit) {
        val placer = placers[title]?.get() ?: Placer(title, iconId).also {
            placers[title] = WeakReference(it)
            title.addOnLayoutChangeListener(it)
        }
        placer.show(count, onIcon)
        count.setOnClickListener { onTap() }
    }

    /** Leaves the count to Discord again, and takes back the room made for it. */
    fun release(title: ViewGroup) {
        placers[title]?.get()?.release()
    }

    fun clear() {
        for (entry in ArrayList(placers.entries)) {
            val title = entry.key ?: continue
            val placer = entry.value.get() ?: continue
            placer.release()
            title.removeOnLayoutChangeListener(placer)
        }
        placers.clear()
    }

    private class Placer(private val title: ViewGroup, private val iconId: Int) : View.OnLayoutChangeListener {
        private val startPadding = title.paddingStart
        private var count: TextView? = null
        private var onIcon = false
        private var width = 0
        private var height = 0

        /** The parts of the title, and of the bar before it, where a tap is one on the count: it's small. */
        private val titleArea = Rect()
        private val barArea = Rect()

        /** The bar whose taps before the title go to the count. */
        private var bar: View? = null

        fun show(count: TextView, onIcon: Boolean) {
            this.count = count
            // With no icon to sit on, it goes where the icon would be.
            this.onIcon = onIcon && title.findViewById<View>(iconId)?.visibility == View.VISIBLE
            // Its new text isn't laid out yet.
            val any = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            count.measure(any, View.MeasureSpec.makeMeasureSpec(count.layoutParams.height, View.MeasureSpec.EXACTLY))
            width = count.measuredWidth
            height = count.measuredHeight
            makeRoom(if (this.onIcon) 0 else width + ThemeUi.dp(title.context, GAP_DP))
            place()
        }

        fun release() {
            val count = count ?: return
            // Taps go through it to the menu button again, which it's drawn on.
            count.setOnClickListener(null)
            count.isClickable = false
            title.touchDelegate = null
            bar?.touchDelegate = null
            bar = null
            titleArea.setEmpty()
            barArea.setEmpty()
            this.count = null
            makeRoom(0)
        }

        /** Gives the count the taps from the start of the bar up to [end], which is in the title, over the bar's height. */
        private fun takeTaps(count: View, end: Int, rtl: Boolean) {
            val parent = title.parent as? View ?: return
            val inTitle = if (rtl) Rect(end, 0, title.width, title.height) else Rect(0, 0, end, title.height)
            if (inTitle != titleArea) {
                titleArea.set(inTitle)
                title.touchDelegate = TouchDelegate(inTitle, count)
            }
            val before = if (rtl) Rect(title.right, 0, parent.width, parent.height) else Rect(0, 0, title.left, parent.height)
            if (before != barArea || bar !== parent) {
                barArea.set(before)
                bar = parent
                parent.touchDelegate = TouchDelegate(before, count)
            }
        }

        private fun makeRoom(room: Int) {
            val start = startPadding + room
            if (title.paddingStart == start) return
            title.setPaddingRelative(start, title.paddingTop, title.paddingEnd, title.paddingBottom)
        }

        override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) = place()

        private fun place() {
            val count = count ?: return
            if (title.width == 0) return
            val rtl = title.layoutDirection == View.LAYOUT_DIRECTION_RTL
            if (!onIcon) {
                val x = if (rtl) title.right - startPadding - width else title.left + startPadding
                count.x = x.toFloat()
                count.y = title.top + (title.height - height) / 2f
                val room = title.paddingStart
                takeTaps(count, if (rtl) title.width - room else room, rtl)
                return
            }
            val icon = title.findViewById<View>(iconId) ?: return
            // As far from the icon's middle as Discord puts it from the menu button's.
            val offset = ThemeUi.dp(title.context, OFFSET_DP)
            val middle = title.left + (icon.left + icon.right) / 2f
            count.x = if (rtl) middle - offset - width else middle + offset
            count.y = title.top + (icon.top + icon.bottom) / 2f + offset
            val end = count.x.toInt() - title.left
            takeTaps(count, if (rtl) end else end + width, rtl)
        }
    }

    private companion object {
        /** The space between the channel's icon and its name. */
        const val GAP_DP = 8
        const val OFFSET_DP = 2
    }
}
