package com.github.yutaplug.fixes.profilepickers

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.accessibility.AccessibilityManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.discord.utilities.icon.IconUtils
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.onboarding.PickRow

/**
 * Hides badges from a menu on each one, and with Nitro changes their order by dragging. Holding a badge opens its menu
 * and picks it up at once: the menu closes when the finger starts to move.
 */
internal class BadgeSheet : PickerSheet() {
    private var saved: BadgeList? = null
    private var now: BadgeList? = null
    private var menu: PopupWindow? = null
    private var canReorder = false
    private val tiles = Tiles()
    private val drag = ItemTouchHelper(Dragging())

    override fun onDestroyView() {
        menu?.dismiss()
        menu = null
        drag.attachToRecyclerView(null)
        super.onDestroyView()
    }

    override fun build(fix: ProfilePickersFix, worn: Worn) {
        val badges = fix.badges ?: return dismissAllowingStateLoss()
        val context = requireContext()
        saved = badges
        now = badges
        canReorder = StyleNitro.isThere()
        addTitle("Customize your badges", centered = true)
        val hint = PickerViews.note(context)
        hint.setPadding(hint.paddingLeft, 0, hint.paddingRight, hint.paddingBottom)
        hint.text = when {
            badges.all.isEmpty() -> "You don't have any badges yet."
            canReorder -> "Long press and drag to reorder, or long press to hide badges you want to be private."
            else -> "Long press to hide badges you want to be private."
        }
        addView(hint)
        if (!canReorder && badges.all.isNotEmpty()) addView(nitroCard(context))
        val list = RecyclerView(context)
        list.layoutManager = GridLayoutManager(context, 3)
        list.adapter = tiles
        // The sheet scrolls, not the list in it.
        list.isNestedScrollingEnabled = false
        list.overScrollMode = View.OVER_SCROLL_NEVER
        list.layoutParams = LinearLayout.LayoutParams(PickerViews.MATCH, PickerViews.WRAP).apply {
            val side = ThemeUi.dp(context, 12)
            setMargins(side, 0, side, 0)
        }
        if (canReorder) drag.attachToRecyclerView(list)
        addView(list)
        addApply(requireView()) { now?.let { save(it) } }
        show()
    }

    override fun onSaveFailed() = show()

    private fun show() {
        tiles.notifyDataSetChanged()
        showChanged()
    }

    private fun showChanged() = canApply(saved?.let { now?.same(it) } == false)

    private fun change(badges: BadgeList) {
        if (saving) return
        now = badges
        show()
    }

    private class Holder(val place: FrameLayout) : RecyclerView.ViewHolder(place)

    private inner class Tiles : RecyclerView.Adapter<Holder>() {
        override fun getItemCount(): Int = now?.all?.size ?: 0

        override fun onCreateViewHolder(parent: ViewGroup, type: Int): Holder {
            val place = FrameLayout(parent.context)
            val gap = ThemeUi.dp(parent.context, 4)
            place.setPadding(gap, gap, gap, gap)
            place.layoutParams = RecyclerView.LayoutParams(PickerViews.MATCH, ThemeUi.dp(parent.context, 120))
            return Holder(place)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val badge = now?.all?.getOrNull(position) ?: return
            holder.place.removeAllViews()
            holder.place.addView(tile(badge, holder), FrameLayout.LayoutParams(PickerViews.MATCH, PickerViews.MATCH))
        }
    }

    private inner class Dragging : ItemTouchHelper.Callback() {
        override fun getMovementFlags(list: RecyclerView, holder: RecyclerView.ViewHolder): Int = makeMovementFlags(
            ItemTouchHelper.UP or ItemTouchHelper.DOWN or ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT,
            0,
        )

        /** The tiles start it themselves, together with their menu. */
        override fun isLongPressDragEnabled(): Boolean = false

        /** Not onto the staff badge or the hidden ones, which keep their places. */
        override fun canDropOver(list: RecyclerView, holder: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder): Boolean {
            val badges = now ?: return false
            val badge = badges.all.getOrNull(holder.adapterPosition) ?: return false
            return target.adapterPosition >= 0 && badges.canMove(badge, target.adapterPosition - holder.adapterPosition)
        }

        override fun onMove(list: RecyclerView, holder: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder): Boolean {
            if (!canDropOver(list, holder, target)) return false
            val badges = now ?: return false
            val from = holder.adapterPosition
            val to = target.adapterPosition
            now = badges.move(badges.all[from], to - from)
            tiles.notifyItemMoved(from, to)
            showChanged()
            return true
        }

        override fun onChildDraw(
            canvas: Canvas,
            list: RecyclerView,
            holder: RecyclerView.ViewHolder,
            x: Float,
            y: Float,
            state: Int,
            held: Boolean,
        ) {
            super.onChildDraw(canvas, list, holder, x, y, state, held)
            if (!held || menu == null) return
            val slop = ViewConfiguration.get(list.context).scaledTouchSlop
            if (Math.abs(x) > slop || Math.abs(y) > slop) {
                menu?.dismiss()
                menu = null
            }
        }

        override fun onSelectedChanged(holder: RecyclerView.ViewHolder?, state: Int) {
            super.onSelectedChanged(holder, state)
            if (state == ItemTouchHelper.ACTION_STATE_DRAG) scale(holder, 1.06f)
        }

        /** The badge was let go, and is back in the grid. */
        override fun clearView(list: RecyclerView, holder: RecyclerView.ViewHolder) {
            super.clearView(list, holder)
            scale(holder, 1f)
        }

        private fun scale(holder: RecyclerView.ViewHolder?, size: Float) {
            holder?.itemView?.scaleX = size
            holder?.itemView?.scaleY = size
        }

        override fun onSwiped(holder: RecyclerView.ViewHolder, direction: Int) {}
    }

    private fun tile(badge: ProfileBadge, holder: Holder): View {
        val context = requireContext()
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            alpha = if (badge.hidden) 0.4f else 1f
            val side = ThemeUi.dp(context, 8)
            setPadding(side, side, side, side)
        }
        val size = ThemeUi.dp(context, 44)
        val picture = SimpleDraweeView(context)
        badge.picture?.let { IconUtils.setIcon(picture, it) }
        content.addView(picture, LinearLayout.LayoutParams(size, size).apply { bottomMargin = ThemeUi.dp(context, 12) })
        content.addView(PickerViews.line(context, badge.name).apply { setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f) })

        val tile = PickerViews.Tile(context, content, PickerViews.Tile.filled())
        val mark = if (badge.hidden) "eyeslash" else if (badge.alwaysShown) "circleinformation" else null
        if (mark != null) {
            val icon = ImageView(context).apply { setImageDrawable(PickerViews.ownIcon(context, mark)) }
            val place = FrameLayout.LayoutParams(ThemeUi.dp(context, 20), ThemeUi.dp(context, 20), Gravity.TOP or Gravity.END)
            val edge = ThemeUi.dp(context, 8)
            place.setMargins(edge, edge, edge, edge)
            tile.addView(icon, place)
        }
        tile.contentDescription = if (badge.hidden) "${badge.name}, hidden" else badge.name
        tile.setOnClickListener { openMenu(it, badge) }
        tile.setOnLongClickListener {
            openMenu(it, badge)
            // Only for a finger that's down: a screen reader's long press never lets go of what it picks up.
            if (canReorder && !saving && !badge.fixed && !badge.hidden && it.isPressed && it.isInTouchMode) drag.startDrag(holder)
            true
        }
        return tile
    }

    /** Discord's floating menu card (the server long-press menu's) over the badge. */
    private fun openMenu(anchor: View, badge: ProfileBadge) {
        val badges = now ?: return
        if (saving) return
        menu?.dismiss()
        val context = anchor.context
        val card = LayoutInflater.from(context).inflate(Utils.getResId("widget_guild_context_menu", "layout"), null) as ViewGroup
        card.visibility = View.VISIBLE
        val column = card.getChildAt(0) as? ViewGroup ?: return
        column.removeAllViews()
        val popup = PopupWindow(card, PickerViews.WRAP, PickerViews.WRAP, true)
        popup.elevation = ThemeUi.dp(context, 4).toFloat()

        fun option(text: String, icon: String, then: () -> BadgeList) = column.addView(
            menuRow(context, text, icon).apply {
                setOnClickListener {
                    popup.dismiss()
                    change(then())
                }
            },
            LinearLayout.LayoutParams(PickerViews.MATCH, ThemeUi.dp(context, 48)),
        )
        // Dragging doesn't work with a screen reader.
        val reader = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
        if (canReorder && reader?.isTouchExplorationEnabled == true) {
            if (badges.canMove(badge, -1)) option("Move Left", "arrowlargeleft") { badges.move(badge, -1) }
            if (badges.canMove(badge, 1)) option("Move Right", "arrowlargeright") { badges.move(badge, 1) }
        }
        when {
            badge.hidden -> option("Unhide Badge", "eye") { badges.hide(badge, false) }
            badge.alwaysShown -> column.addView(PickerViews.note(context).apply { text = "This badge is always visible" })
            else -> option("Hide Badge", "eyeslash") { badges.hide(badge, true) }
        }
        menu = popup
        card.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        popup.showAsDropDown(anchor, 0, -anchor.height - card.measuredHeight)
    }

    private fun menuRow(context: Context, text: String, icon: String) = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        background = PickerViews.ripple(context)
        val side = ThemeUi.dp(context, 16)
        setPadding(side, 0, side, 0)
        addView(PickerViews.line(context, text), LinearLayout.LayoutParams(0, PickerViews.WRAP, 1f))
        val size = ThemeUi.dp(context, 24)
        addView(ImageView(context).apply { setImageDrawable(PickerViews.ownIcon(context, icon)) }, LinearLayout.LayoutParams(size, size))
    }

    /** What Nitro would add, as in newer Discord. */
    private fun nitroCard(context: Context): View {
        fun gradient(corners: Int) = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, NITRO_COLORS).apply {
            cornerRadius = ThemeUi.dp(context, corners).toFloat()
        }
        val button = LinearLayout(context).apply {
            gravity = Gravity.CENTER
            background = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), gradient(8), null)
            contentDescription = "Get Nitro"
            setOnClickListener { StyleNitro.offer(parentFragmentManager, "Wanna reorder your badges?", "Put your badges in any order you like, with ") }
        }
        val wheel = ImageView(context).apply {
            setImageDrawable(PickRow.discordIcon(context, "ic_nitro_wheel_18dp", Color.WHITE))
        }
        val size = ThemeUi.dp(context, 18)
        button.addView(wheel, LinearLayout.LayoutParams(size, size).apply { marginEnd = ThemeUi.dp(context, 8) })
        button.addView(PickerViews.line(context, "Get Nitro").apply { setTextColor(Color.WHITE) })

        val inside = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val side = ThemeUi.dp(context, 16)
            setPadding(side, side, side, side)
            background = GradientDrawable().apply {
                cornerRadius = ThemeUi.dp(context, 11).toFloat()
                setColor(ThemeUi.color(context, "colorBackgroundSecondary", Color.DKGRAY))
            }
        }
        val text: TextView = PickerViews.line(context, "Reorder badges with Nitro").apply { gravity = Gravity.CENTER }
        inside.addView(text, LinearLayout.LayoutParams(PickerViews.MATCH, PickerViews.WRAP))
        inside.addView(
            button,
            LinearLayout.LayoutParams(PickerViews.MATCH, ThemeUi.dp(context, 44)).apply { topMargin = ThemeUi.dp(context, 12) },
        )
        return FrameLayout(context).apply {
            background = gradient(12)
            val line = Math.max(1, ThemeUi.dp(context, 1))
            setPadding(line, line, line, line)
            addView(inside, FrameLayout.LayoutParams(PickerViews.MATCH, PickerViews.WRAP))
            layoutParams = LinearLayout.LayoutParams(PickerViews.MATCH, PickerViews.WRAP).apply {
                val side = ThemeUi.dp(context, 16)
                setMargins(side, ThemeUi.dp(context, 4), side, ThemeUi.dp(context, 12))
            }
        }
    }

    private companion object {
        /** Newer Discord's Nitro colors: 126.21's own are too light for white text. */
        val NITRO_COLORS = intArrayOf(0xFF8547C6.toInt(), 0xFFB845C1.toInt(), 0xFFAB5D8A.toInt())
    }
}
