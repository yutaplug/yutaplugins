package com.github.yutaplug.fixes.newserversettings.roles

import android.content.Context
import android.content.res.Resources
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.Toolbar
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Logger
import com.aliucord.wrappers.GuildRoleWrapper.Companion.icon
import com.aliucord.wrappers.GuildRoleWrapper.Companion.unicodeEmoji
import com.discord.widgets.roles.RoleIconView
import com.discord.widgets.servers.WidgetServerSettingsRoles
import com.discord.widgets.servers.WidgetServerSettingsRolesAdapter
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.modernlayout.CardPiece
import com.github.yutaplug.fixes.modernlayout.ModernColors
import com.github.yutaplug.fixes.modernlayout.ModernShapes
import com.github.yutaplug.fixes.onboarding.PickRow
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.lytefast.flexinput.R
import rx.functions.Func0
import java.lang.ref.WeakReference

/**
 * A server's roles as in newer Discord: on a card, with how many members each has. Discord's own list stays under it,
 * and is what Reorder shows, since it can already move roles and save their order.
 */
internal class RoleList private constructor(
    private val screen: WidgetServerSettingsRoles,
    root: CoordinatorLayout,
    private val own: RecyclerView,
    private val add: FloatingActionButton,
    private val bar: Toolbar,
    private val resources: Resources?,
    private val logger: Logger,
) {
    private val context: Context = root.context
    private val shown = RecyclerView(context)
    private val rows = Rows()
    private var roles: List<WidgetServerSettingsRolesAdapter.RoleItem> = emptyList()
    private var everyone: WidgetServerSettingsRolesAdapter.RoleItem? = null
    private var guildId = 0L
    private var canReorder = false
    private var reordering = false
    private var gone = false

    init {
        shown.layoutManager = LinearLayoutManager(context)
        shown.adapter = rows
        shown.clipToPadding = false
        shown.setPadding(0, 0, 0, ThemeUi.dp(context, RoleCards.SIDE))
        val place = CoordinatorLayout.LayoutParams(-1, -1)
        place.behavior = AppBarLayout.ScrollingViewBehavior()
        root.addView(shown, root.indexOfChild(own), place)
        own.visibility = View.GONE
        screen.setOnBackPressed(
            Func0 {
                val inUse = reordering && !gone
                if (inUse) showReordering(false)
                inUse
            },
        )
    }

    fun update(model: WidgetServerSettingsRoles.Model) {
        val all = ArrayList<WidgetServerSettingsRolesAdapter.RoleItem>()
        for (item in model.roleItems) if (item is WidgetServerSettingsRolesAdapter.RoleItem) all.add(item)
        guildId = model.guildId
        everyone = all.firstOrNull { it.everyoneRole }
        roles = all.filter { !it.everyoneRole }
        canReorder = roles.any { it.canReorder() }
        rows.notifyDataSetChanged()
        dressBar()
        val list = WeakReference(rows)
        RoleCounts.load(guildId, logger) { list.get()?.notifyDataSetChanged() }
    }

    private fun showReordering(on: Boolean) {
        reordering = on
        own.visibility = if (on) View.VISIBLE else View.GONE
        shown.visibility = if (on) View.GONE else View.VISIBLE
        dressBar()
    }

    /** Discord sets its own title and round button again on each update. */
    private fun dressBar() {
        val title = if (reordering) "reorder" to "Reorder" else "role_overview_header" to "Server Roles"
        screen.setActionBarTitle(StoredWords.of(context, title.first, title.second))
        screen.setActionBarSubtitle(if (reordering) "Hold and drag a role to move it" else null as CharSequence?)

        // The button is only hidden: it still knows whether you can add a role, and how.
        val canAdd = add.hasOnClickListeners()
        add.hide()
        val menu = bar.menu
        val plus = menu.findItem(ADD_ITEM) ?: menu.add(
            Menu.NONE,
            ADD_ITEM,
            Menu.NONE,
            StoredWords.of(context, "role_create_cta", "Create Role"),
        ).also { made ->
            made.icon = PickRow.discordIcon(context, "ic_add_24dp", RoleCards.iconColor(context))
            made.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
            made.setOnMenuItemClickListener {
                add.performClick()
                true
            }
        }
        plus.isVisible = canAdd && !reordering
        val done = menu.findItem(DONE_ITEM)
            ?: menu.add(Menu.NONE, DONE_ITEM, Menu.NONE, StoredWords.of(context, "done", "Done")).also { made ->
                made.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
                made.setOnMenuItemClickListener {
                    showReordering(false)
                    true
                }
            }
        done.isVisible = reordering
    }

    private fun undo() {
        gone = true
        (shown.parent as? ViewGroup)?.removeView(shown)
        own.visibility = View.VISIBLE
        bar.menu.removeItem(ADD_ITEM)
        bar.menu.removeItem(DONE_ITEM)
        if (add.hasOnClickListeners()) add.show()
    }

    private class Holder(view: View) : RecyclerView.ViewHolder(view)

    /** The views of a row on a card. */
    private class RoleRow(context: Context) {
        val view = LinearLayout(context)
        val circle = ImageView(context)
        val picture = pictureFrom(context)
        val name = TextView(context, null, 0, R.i.UiKit_TextView_Semibold)
        val text = TextView(context, null, 0, R.i.UiKit_TextView_Subtext)
        val lock = ImageView(context)

        init {
            val side = ThemeUi.dp(context, RoleCards.SIDE)
            view.gravity = Gravity.CENTER_VERTICAL
            view.minimumHeight = ThemeUi.dp(context, 64)
            view.setPadding(side, ThemeUi.dp(context, 10), side, ThemeUi.dp(context, 10))
            view.layoutParams = RecyclerView.LayoutParams(-1, -2).apply { setMargins(side, 0, side, 0) }

            val start = FrameLayout(context)
            start.addView(circle, FrameLayout.LayoutParams(-1, -1))
            val pictureSize = ThemeUi.dp(context, 28)
            start.addView(picture, FrameLayout.LayoutParams(pictureSize, pictureSize, Gravity.CENTER))
            val size = ThemeUi.dp(context, CIRCLE)
            view.addView(start, LinearLayout.LayoutParams(size, size))
            circle.scaleType = ImageView.ScaleType.FIT_CENTER
            val space = ThemeUi.dp(context, 9)
            circle.setPadding(space, space, space, space)

            val texts = LinearLayout(context)
            texts.orientation = LinearLayout.VERTICAL
            for (part in listOf(name, text)) {
                part.maxLines = 1
                part.ellipsize = android.text.TextUtils.TruncateAt.END
                texts.addView(part, LinearLayout.LayoutParams(-1, -2))
            }
            view.addView(texts, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(side, 0, ThemeUi.dp(context, 8), 0) })
            lock.setImageDrawable(RoleCards.themed(context, "ic_lock"))
            lock.contentDescription = StoredWords.of(context, "help_role_locked", "Locked")
            val lockSize = ThemeUi.dp(context, 18)
            view.addView(lock, LinearLayout.LayoutParams(lockSize, lockSize).apply { marginEnd = ThemeUi.dp(context, 4) })
            val arrowSize = ThemeUi.dp(context, 24)
            view.addView(RoleCards.arrow(context), LinearLayout.LayoutParams(arrowSize, arrowSize))
            view.tag = this
        }

        /** Out of Discord's own row: made in code, without a layout's attributes, this view throws. */
        private fun pictureFrom(context: Context): RoleIconView {
            val row = LayoutInflater.from(context)
                .inflate(ThemeUi.resourceId("widget_server_settings_role_item", "layout"), FrameLayout(context), false)
            val picture = row.findViewById<RoleIconView>(ThemeUi.resourceId("server_settings_role_item_role_icon", "id"))
            (picture.parent as ViewGroup).removeView(picture)
            return picture
        }
    }

    /** The intro, @everyone, the header over the roles, then the roles. */
    private inner class Rows : RecyclerView.Adapter<Holder>() {
        override fun getItemCount() = if (everyone == null && roles.isEmpty()) 0 else FIRST_ROLE + roles.size

        override fun getItemViewType(position: Int) = when (position) {
            0 -> INTRO
            2 -> HEADER
            else -> ROLE
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(
            when (viewType) {
                INTRO -> intro()
                HEADER -> header()
                else -> RoleRow(context).view
            },
        )

        override fun onBindViewHolder(holder: Holder, position: Int) {
            when (position) {
                0 -> {}
                1 -> bindEveryone(holder.itemView.tag as RoleRow)
                2 -> bindHeader(holder.itemView as LinearLayout)
                else -> bindRole(holder.itemView.tag as RoleRow, position - FIRST_ROLE)
            }
        }
    }

    private fun intro() = TextView(context, null, 0, R.i.UiKit_TextView_Subtext).apply {
        text = "Use roles to group your server members and assign permissions."
        gravity = Gravity.CENTER
        val side = ThemeUi.dp(context, RoleCards.SIDE)
        setPadding(side * 2, side, side * 2, side)
        layoutParams = RecyclerView.LayoutParams(-1, -2)
    }

    private fun header(): View {
        val side = ThemeUi.dp(context, RoleCards.SIDE)
        val line = LinearLayout(context)
        line.gravity = Gravity.CENTER_VERTICAL
        line.layoutParams = RecyclerView.LayoutParams(-1, -2)
        line.setPadding(side, ThemeUi.dp(context, 12), side / 2, 0)
        line.addView(TextView(context, null, 0, R.i.UiKit_TextView_Semibold), LinearLayout.LayoutParams(0, -2, 1f))
        val reorder = TextView(context, null, 0, R.i.UiKit_TextView_Semibold)
        val link = ThemeUi.color(context, "colorTextLink", Color.CYAN)
        reorder.setTextColor(link)
        reorder.text = StoredWords.of(context, "reorder", "Reorder")
        reorder.gravity = Gravity.CENTER_VERTICAL
        val icon = PickRow.ownIcon(resources, "new_icon_arrowsupdown", link)
        val size = ThemeUi.dp(context, 20)
        icon?.setBounds(0, 0, size, size)
        reorder.setCompoundDrawablesRelative(icon, null, null, null)
        reorder.compoundDrawablePadding = ThemeUi.dp(context, 6)
        reorder.setPadding(side / 2, side / 2, side / 2, side / 2)
        RoleCards.highlight(reorder)
        reorder.setOnClickListener { showReordering(true) }
        line.addView(reorder, LinearLayout.LayoutParams(-2, -2))
        return line
    }

    private fun bindHeader(line: LinearLayout) {
        val words = StoredWords.of(context, "role_list_header", "Roles – {numRoles}")
        (line.getChildAt(0) as TextView).text = words.replace("{numRoles}", roles.size.toString())
        line.getChildAt(1).visibility = if (canReorder) View.VISIBLE else View.INVISIBLE
    }

    private fun bindEveryone(row: RoleRow) {
        val item = everyone
        row.view.visibility = if (item == null) View.INVISIBLE else View.VISIBLE
        row.name.text = "@everyone"
        row.text.visibility = View.VISIBLE
        row.text.text = "Default permissions for all server members"
        row.lock.visibility = View.GONE
        row.picture.visibility = View.GONE
        row.circle.visibility = View.VISIBLE
        row.circle.background = null
        row.circle.setImageDrawable(PickRow.ownIcon(resources, "new_icon_group", RoleCards.iconColor(context)))
        dress(row.view, first = true, last = true)
        // It has nothing but permissions.
        row.view.setOnClickListener { if (item != null) RoleCards.open(context, guildId, item.role.id, permissionsOnly = true) }
    }

    private fun bindRole(row: RoleRow, at: Int) {
        val item = roles[at]
        val role = item.role
        row.view.visibility = View.VISIBLE
        row.name.text = role.g()
        val count = RoleCounts.of(guildId, role.id)
        row.text.visibility = if (count == null) View.GONE else View.VISIBLE
        if (count != null) row.text.text = RoleCounts.text(context, count)
        row.lock.visibility = if (item.locked) View.VISIBLE else View.GONE

        // Hides itself when the server can't have role icons (anymore).
        if (role.icon.isNullOrEmpty() && role.unicodeEmoji.isNullOrEmpty()) {
            row.picture.visibility = View.GONE
        } else {
            row.picture.setRole(role, guildId)
            row.picture.setOnClickListener(null)
            row.picture.isClickable = false
        }
        val hasPicture = row.picture.visibility == View.VISIBLE
        row.circle.visibility = if (hasPicture) View.GONE else View.VISIBLE
        if (!hasPicture) {
            val color = if (role.b() == 0) RoleCards.NO_COLOR else role.b() and 0xFFFFFF
            row.circle.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(color or OPAQUE)
            }
            row.circle.setImageDrawable(PickRow.ownIcon(resources, "new_icon_shielduser", if (isBright(color)) DARK else Color.WHITE))
        }
        dress(row.view, at == 0, at == roles.size - 1)
        row.view.setOnClickListener { RoleCards.open(context, guildId, role.id) }
    }

    /** White on yellow or white can't be seen. */
    private fun isBright(color: Int) = Color.red(color) * 299 + Color.green(color) * 587 + Color.blue(color) * 114 > 200_000

    private fun dress(row: View, first: Boolean, last: Boolean) {
        val part = (if (first) 1 else 0) + (if (last) 2 else 0)
        val key = ThemeUi.resourceId("server_settings_role_item_bottom_divider", "id")
        // Rows are used again, mostly for the same part of the card.
        if (row.getTag(key) == part) return
        row.setTag(key, part)
        val radius = ThemeUi.dp(context, RoleCards.RADIUS).toFloat()
        row.background = ModernShapes.pressable(
            context,
            CardPiece(
                ModernColors.card(context),
                radius,
                first,
                last,
                ModernColors.line(context),
                ThemeUi.dp(context, RoleCards.SIDE + CIRCLE + RoleCards.SIDE),
                Math.max(1, ThemeUi.dp(context, 1) / 2),
            ),
            CardPiece(Color.WHITE, radius, first, last),
        )
    }

    companion object {
        private const val INTRO = 0
        private const val HEADER = 1
        private const val ROLE = 2
        private const val FIRST_ROLE = 3
        private const val CIRCLE = 40
        private const val OPAQUE = -0x1000000
        private const val DARK = 0xFF2B2D31.toInt()
        private const val ADD_ITEM = 0x46520001
        private const val DONE_ITEM = 0x46520002

        private fun key() = ThemeUi.resourceId("server_settings_roles_recycler", "id")

        /** Has the list on [screen], made the first time. */
        fun of(screen: WidgetServerSettingsRoles, resources: Resources?, logger: Logger): RoleList? {
            val root = screen.view as? CoordinatorLayout ?: return null
            (root.getTag(key()) as? RoleList)?.let { return it }
            val own = root.findViewById<RecyclerView>(key()) ?: return null
            val add = root.findViewById<FloatingActionButton>(ThemeUi.resourceId("roles_list_add_role_fab", "id")) ?: return null
            val bar = root.findViewById<Toolbar>(ThemeUi.resourceId("action_bar_toolbar", "id")) ?: return null
            return RoleList(screen, root, own, add, bar, resources, logger).also { root.setTag(key(), it) }
        }

        fun remove(root: View) {
            (root.getTag(key()) as? RoleList)?.undo()
            root.setTag(key(), null)
        }
    }
}
