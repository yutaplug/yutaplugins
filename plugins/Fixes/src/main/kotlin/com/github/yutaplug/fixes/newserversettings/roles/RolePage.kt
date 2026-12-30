package com.github.yutaplug.fixes.newserversettings.roles

import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.RelativeLayout
import android.widget.TextView
import androidx.appcompat.widget.Toolbar
import androidx.core.content.ContextCompat
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.fragments.ConfirmDialog
import com.aliucord.wrappers.GuildRoleWrapper.Companion.icon
import com.aliucord.wrappers.GuildRoleWrapper.Companion.managed
import com.aliucord.wrappers.GuildRoleWrapper.Companion.unicodeEmoji
import com.discord.stores.StoreStream
import com.discord.utilities.guilds.RoleIconUtils
import com.discord.views.CheckedSetting
import com.discord.widgets.roles.RoleIconView
import com.discord.widgets.servers.WidgetServerSettingsEditRole
import com.github.yutaplug.fixes.CaptchaRequests
import com.github.yutaplug.fixes.FixOptionsPage
import com.github.yutaplug.fixes.ThemeUi
import com.lytefast.flexinput.R
import org.json.JSONObject
import java.lang.ref.WeakReference
import java.util.Locale

/**
 * Discord's page for a role, looking like newer Discord's: its rows on cards, the permissions on a page of their own (the
 * same page once more, without the rest), and rows for the role's members and for deleting it. Discord's rows only move
 * into the cards, so Discord, other fixes and plugins still find and change them.
 */
internal class RolePage private constructor(
    private val screen: WidgetServerSettingsEditRole,
    private val root: View,
    private val list: LinearLayout,
    private val logger: Logger,
) {
    /** How the top of the screen was before Discord gave it the role's color. */
    private class Top(val color: Int?, val background: Drawable?, val status: Int?, val flags: Int?)

    private val context = root.context
    private val permissionsOnly = screen.activity?.intent?.getBooleanExtra(RoleCards.PERMISSIONS_ONLY, false) == true
    private val bar: Toolbar? = root.findViewById(id("action_bar_toolbar"))
    private val top: Top

    private val colorRow: ViewGroup = root.findViewById(id("role_settings_color_selector_container"))
    private val colorText = colorRow.getChildAt(0) as? TextView
    private val oldColorText: CharSequence? = colorText?.text
    private val iconRow: ViewGroup = root.findViewById(id("role_settings_icon_container"))
    private val icon: RoleIconView? = root.findViewById(id("role_settings_role_icon"))
    private val iconText = (iconRow.getChildAt(0) as? ViewGroup)?.getChildAt(1) as? TextView
    private val oldIconText: CharSequence? = iconText?.text
    private val oldIconHeight = iconRow.layoutParams.height
    private val hoist: CheckedSetting = root.findViewById(id("role_settings_hoist_checkedsetting"))
    private val oldHoistText: CharSequence? = hoist.l.a().text
    private val mention: View = root.findViewById(id("role_settings_mentionable_checkedsetting"))

    /** Discord's lines and headers that the cards make unneeded. It shows some of them again on each update. */
    private val unneeded = ArrayList<View>()
    private val cards = ArrayList<LinearLayout>()
    private val sections = ArrayList<LinearLayout>()

    /** Rows that aren't Discord's. */
    private val added = ArrayList<View>()
    private val looks: LinearLayout
    private val membersRow: View
    private val membersCount: TextView
    private val deleteCard: LinearLayout

    private var guildId = 0L
    private var roleId = 0L
    private var roleName = ""

    init {
        val window = screen.activity?.window
        val old = bar?.background
        top = Top((old as? ColorDrawable)?.color, old, window?.statusBarColor, window?.peekDecorView()?.systemUiVisibility)

        val all = ArrayList<View>()
        var i = 0
        while (i < list.childCount) all.add(list.getChildAt(i++))
        val lastBefore = all.indexOf(mention)
        val overview = section(permissionsOnly.not())
        val permissions = section(permissionsOnly)
        list.removeAllViews()

        // What a role is: its name, its looks and how it's shown.
        looks = card()
        val shown = card()
        var at = 0
        while (at <= lastBefore) {
            val view = all[at++]
            when {
                view === colorRow -> {
                    overview.addView(looks)
                    looks.addView(view)
                }
                view === hoist -> {
                    overview.addView(shown)
                    shown.addView(view)
                }
                view === mention -> shown.addView(view)
                view === iconRow -> looks.addView(view)
                // Rows that a plugin or fix added under the color's.
                view is ViewGroup && looks.parent != null && shown.parent == null -> looks.addView(view)
                else -> {
                    overview.addView(view)
                    // All but the name's header.
                    if (at > 1 && (view is TextView || view.javaClass == View::class.java)) unneeded.add(view)
                }
            }
        }
        (looks.layoutParams as LinearLayout.LayoutParams).topMargin = ThemeUi.dp(context, RoleCards.SIDE)

        val more = card()
        val (permissionsRow, _) = FixOptionsPage.makeValueRow(context, StoredWords.of(context, "permissions", "Permissions")) {
            RoleCards.open(it.context, guildId, roleId, permissionsOnly = true)
        }
        val (members, count) = FixOptionsPage.makeValueRow(context, StoredWords.of(context, "members", "Members")) {
            Utils.openPageWithProxy(it.context, RoleMembersPage(guildId, roleId))
        }
        membersRow = members
        membersCount = count
        more.addView(permissionsRow, LinearLayout.LayoutParams(-1, -2))
        more.addView(members, LinearLayout.LayoutParams(-1, -2))
        overview.addView(more)

        deleteCard = card()
        val delete = TextView(context, null, 0, R.i.UiKit_TextView)
        val side = ThemeUi.dp(context, RoleCards.SIDE)
        delete.setPadding(side, side, side, side)
        delete.text = StoredWords.of(context, "delete_role_mobile", "Delete Role")
        delete.setTextColor(ContextCompat.getColor(context, ThemeUi.resourceId("status_red", "color")))
        RoleCards.highlight(delete)
        delete.setOnClickListener { askToDelete() }
        deleteCard.addView(delete, LinearLayout.LayoutParams(-1, -2))
        overview.addView(deleteCard)
        added.addAll(listOf(permissionsRow, members, delete))

        // The permissions: a card for each of Discord's sections, under its header.
        var card: LinearLayout? = null
        while (at < all.size) {
            val view = all[at++]
            if (view is ViewGroup) {
                val into = card ?: card().also {
                    card = it
                    permissions.addView(it)
                }
                into.addView(view)
            } else {
                card = null
                permissions.addView(view)
                if (view !is TextView) unneeded.add(view)
            }
        }

        hoist.setText("Display separately")
        hoist.setSubtext(oldHoistText)
        // Its two lines don't fit in a row as high as Discord's.
        iconRow.minimumHeight = ThemeUi.dp(context, 64)
        iconRow.layoutParams = iconRow.layoutParams.apply { height = ViewGroup.LayoutParams.WRAP_CONTENT }
        hideUnneeded()
    }

    private fun section(shown: Boolean) = LinearLayout(context).also {
        it.orientation = LinearLayout.VERTICAL
        it.visibility = if (shown) View.VISIBLE else View.GONE
        sections.add(it)
        it.layoutParams = LinearLayout.LayoutParams(-1, -2)
    }

    private fun card() = RoleCards.card(context).also { cards.add(it) }

    private fun hideUnneeded() {
        for (section in sections) if (section.parent == null) list.addView(section)
        for (view in unneeded) view.visibility = View.GONE
    }

    fun update(model: WidgetServerSettingsEditRole.Model) {
        val role = model.role
        guildId = model.guildId
        roleId = role.id
        roleName = role.g()
        hideUnneeded()
        dressTop()
        if (permissionsOnly) return

        val color = if (role.b() == 0) RoleCards.NO_COLOR else role.b() and 0xFFFFFF
        showColor(String.format(Locale.ROOT, "#%06x", color))
        showIcon(model)
        val isEveryone = model.isEveryoneRole
        membersRow.visibility = if (isEveryone) View.GONE else View.VISIBLE
        deleteCard.visibility = if (model.canManage() && !isEveryone && !role.managed) View.VISIBLE else View.GONE
        addArrows()
        // Enhanced role colors may only add its rows after this.
        looks.post { addArrows() }
        if (isEveryone) return
        showCount()
        val page = WeakReference(root)
        RoleCounts.load(guildId, logger) { page.get()?.let { madeFor(it)?.showCount() } }
    }

    private fun showCount() {
        membersCount.text = RoleCounts.of(guildId, roleId)?.toString() ?: ""
    }

    /** Takes back the role's color, and gives the screen the role's name as its title. */
    private fun dressTop() {
        if (permissionsOnly) {
            screen.setActionBarTitle(StoredWords.of(context, "permissions", "Permissions"))
            screen.setActionBarSubtitle(roleName)
        } else {
            screen.setActionBarTitle(roleName)
            screen.setActionBarSubtitle(StoredWords.of(context, "role", "Role"))
        }
        val bar = bar ?: return
        // Deleting has a row now.
        bar.menu.clear()
        if (top.color != null) bar.setBackgroundColor(top.color) else bar.background = top.background
        bar.navigationIcon?.clearColorFilter()
        val window = screen.activity?.window ?: return
        top.status?.let { window.statusBarColor = it }
        top.flags?.let { window.peekDecorView()?.systemUiVisibility = it }
    }

    private fun showColor(hex: String) {
        val text = colorText ?: return
        val words = SpannableStringBuilder(oldColorText ?: "").append('\n')
        val start = words.length
        words.append(hex)
        val grey = ThemeUi.color(context, "primary_300", text.currentTextColor)
        words.setSpan(ForegroundColorSpan(grey), start, words.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        words.setSpan(RelativeSizeSpan(0.875f), start, words.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        text.text = words
        setMargins(text, 0)
    }

    /** The row keeps its height, which has no room for two lines and the space around one. */
    private fun setMargins(text: View, vertical: Int) {
        val place = text.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        if (place.topMargin == vertical && place.bottomMargin == vertical) return
        place.topMargin = vertical
        place.bottomMargin = vertical
        text.layoutParams = place
    }

    private fun showIcon(model: WidgetServerSettingsEditRole.Model) {
        val role = model.role
        val hasIcon = !role.icon.isNullOrEmpty() || !role.unicodeEmoji.isNullOrEmpty()
        val canChange = model.canManage() && !model.isEveryoneRole
        iconRow.visibility = if (hasIcon || canChange) View.VISIBLE else View.GONE
        // Discord only does this for pictures, not for emojis.
        icon?.setRole(role, guildId)
        if (!canChange) {
            iconText?.visibility = View.GONE
            stopTaps(iconRow)
            return
        }
        // It has a tap of its own, which only shows the role's name.
        icon?.setOnClickListener(null)
        icon?.isClickable = false
        val guild = StoreStream.getGuilds().getGuild(guildId)
        val allowed = guild != null && RoleIconUtils.INSTANCE.canUseRoleIcons(guild, role)
        iconText?.visibility = View.VISIBLE
        iconText?.text = if (allowed) "Upload an image or pick an emoji" else NEEDS_BOOSTS
        if (!iconRow.hasOnClickListeners()) RoleCards.highlight(iconRow)
        iconRow.setOnClickListener {
            if (allowed) {
                RoleIconSheet.show(screen.parentFragmentManager, guildId, roleId, hasIcon)
            } else {
                Utils.showToast(NEEDS_BOOSTS)
            }
        }
    }

    private fun stopTaps(row: View) {
        row.setOnClickListener(null)
        row.isClickable = false
        row.background = null
    }

    /** An arrow at the end of each row about the role's looks, with what was there moved next to it. */
    private fun addArrows() {
        var i = 0
        while (i < looks.childCount) {
            val row = looks.getChildAt(i++) as? RelativeLayout ?: continue
            if (row.findViewWithTag<View>(ARROW) != null) continue
            moveEnd(row, ThemeUi.dp(context, 48))
            val arrow = RoleCards.arrow(context)
            arrow.tag = ARROW
            val size = ThemeUi.dp(context, 24)
            val place = RelativeLayout.LayoutParams(size, size)
            place.addRule(RelativeLayout.ALIGN_PARENT_END)
            place.addRule(RelativeLayout.CENTER_VERTICAL)
            place.marginEnd = ThemeUi.dp(context, 12)
            row.addView(arrow, place)
        }
    }

    private fun moveEnd(row: RelativeLayout, space: Int) {
        // Android turns "end" into the side it is once the row has been laid out.
        val rtl = row.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val side = if (rtl) RelativeLayout.ALIGN_PARENT_LEFT else RelativeLayout.ALIGN_PARENT_RIGHT
        var i = 0
        while (i < row.childCount) {
            val view = row.getChildAt(i++)
            val place = view.layoutParams as? RelativeLayout.LayoutParams ?: continue
            val rules = place.rules
            if ((rules[RelativeLayout.ALIGN_PARENT_END] == 0 && rules[side] == 0) || view.tag == ARROW) continue
            place.marginEnd = space
            view.layoutParams = place
        }
    }

    private fun askToDelete() {
        val path = "/guilds/$guildId/roles/$roleId"
        val dialog = ConfirmDialog()
        dialog.setTitle(StoredWords.of(context, "delete_role_mobile", "Delete Role"))
            .setDescription("Delete the role $roleName? This can't be undone.")
            .setIsDangerous(true)
            .setOnOkListener {
                dialog.dismiss()
                val activity = WeakReference(screen.activity)
                // The page closes by itself once Discord says that the role is gone.
                CaptchaRequests.send({ activity.get() }, logger, path, "DELETE", JSONObject()) { response, problem ->
                    if (response == null) Utils.showToast(problem ?: "Something went wrong", true)
                }
            }
            .show(screen.parentFragmentManager, "RoleDelete")
    }

    /** Puts Discord's rows back in one list, in their old order, with what others added next to them. */
    private fun undo() {
        val all = ArrayList<View>()
        for (section in sections) collect(section, all)
        // The only one that was moved past others.
        if (all.remove(iconRow)) {
            val header = all.indexOfFirst { it.id == id("role_settings_role_icon_header") }
            all.add(if (header < 0) all.indexOf(colorRow) + 1 else header + 1, iconRow)
        }
        list.removeAllViews()
        for (view in all) list.addView(view)
        for (view in unneeded) view.visibility = View.VISIBLE

        var i = 0
        while (i < all.size) {
            val row = all[i++] as? RelativeLayout ?: continue
            val arrow = row.findViewWithTag<View>(ARROW) ?: continue
            row.removeView(arrow)
            moveEnd(row, ThemeUi.dp(context, 16))
        }
        colorText?.text = oldColorText
        colorText?.let { setMargins(it, ThemeUi.dp(context, 16)) }
        iconText?.text = oldIconText
        iconText?.visibility = View.VISIBLE
        stopTaps(iconRow)
        iconRow.layoutParams = iconRow.layoutParams.apply { height = oldIconHeight }
        hoist.setText(oldHoistText)
        hoist.setSubtext(null)
    }

    private fun collect(from: ViewGroup, into: ArrayList<View>) {
        val views = ArrayList<View>()
        var i = 0
        while (i < from.childCount) views.add(from.getChildAt(i++))
        from.removeAllViews()
        for (view in views) {
            when {
                view in added -> {}
                view is LinearLayout && view in cards -> collect(view, into)
                else -> into.add(view)
            }
        }
    }

    companion object {
        private const val NEEDS_BOOSTS = "Role icons need server boost level 2"
        private const val ARROW = "FixesRoleArrow"

        private fun id(name: String) = ThemeUi.resourceId(name, "id")

        private fun key() = id("role_settings_overview_scroll")

        private fun madeFor(root: View) = root.getTag(key()) as? RolePage

        /** Has the look on [screen], made the first time. */
        fun of(screen: WidgetServerSettingsEditRole, logger: Logger): RolePage? {
            val root = screen.view ?: return null
            return madeFor(root) ?: make(screen, root, logger)
        }

        /** Before Discord has shown the role, so the page never shows in its old look. */
        fun make(screen: WidgetServerSettingsEditRole, root: View, logger: Logger): RolePage? {
            val list = root.findViewById<View>(id("role_settings_color_selector_container"))?.parent as? LinearLayout ?: return null
            return RolePage(screen, root, list, logger).also { root.setTag(key(), it) }
        }

        fun remove(root: View) {
            madeFor(root)?.undo()
            root.setTag(key(), null)
        }
    }
}
