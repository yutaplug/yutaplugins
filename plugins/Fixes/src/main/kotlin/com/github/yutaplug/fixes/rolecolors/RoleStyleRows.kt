package com.github.yutaplug.fixes.rolecolors

import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.RelativeLayout
import android.widget.TextView
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.fragments.SelectDialog
import com.discord.utilities.colors.ColorPickerUtils
import com.discord.widgets.servers.WidgetServerSettingsEditRole
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.channellist.ChannelListParts
import java.lang.ref.WeakReference
import b.k.a.a.f as ColorPicked

/**
 * The Style and Second color rows under 126.21's Role Color row, copied from the role editor's own layout (its Role
 * Icon row, with a title and a line under it, and its Role Color row). Kept as the Style row's tag, so they belong
 * to the editor's views and go with them.
 */
internal class RoleStyleRows private constructor(
    private val logger: Logger,
    private val colorRow: ViewGroup,
    private val styleRow: ViewGroup,
    private val styleValue: TextView,
    private val styleCircle: View,
    private val secondRow: ViewGroup,
    private val secondCircle: View,
) {
    /** The role being edited, from the editor's latest model. */
    private var guildId = 0L
    private var roleId = 0L
    private var roleColor = 0

    /** A save in progress: the rows wait for it instead of starting another. */
    private var saving = false

    fun update(model: WidgetServerSettingsEditRole.Model) {
        guildId = model.guildId
        roleId = model.role.id
        roleColor = model.role.b()
        // The @everyone role has no color, and without Manage Roles nothing can be changed.
        val shown = model.canManage() && !model.isEveryoneRole
        styleRow.visibility = if (shown) View.VISIBLE else View.GONE
        if (!shown) {
            secondRow.visibility = View.GONE
            return
        }
        val known = ServerRoles.colorsOf(guildId, roleId)
        // Read (again) when the server isn't known yet, or when the role's color changed somewhere else since:
        // its first color always matches the role's color.
        if (ServerRoles.of(guildId) == null || (!saving && known != null && known.primary != roleColor)) {
            if (known == null) styleValue.text = "Loading…"
            val rows = WeakReference(this)
            ServerRoles.load(guildId, logger) { rows.get()?.draw() }
            if (known == null) {
                secondRow.visibility = View.GONE
                return
            }
        }
        draw()
    }

    /** The role's current colors: from the server, or 126.21's own one color until it's read. */
    private fun current(): RoleColors = ServerRoles.colorsOf(guildId, roleId) ?: RoleColors(roleColor, null, null)

    private fun draw() {
        if (styleRow.visibility != View.VISIBLE) return
        val server = ServerRoles.of(guildId)
        val colors = current()
        val style = colors.style
        styleValue.text = when {
            saving -> "Saving…"
            server == null -> "Couldn't check this server. Tap to try again"
            !server.enhanced && style == RoleColors.Style.SOLID ->
                "Solid. This server can't use gradient role colors (newer Discord unlocks them with boosts)"
            else -> style.label
        }
        styleCircle.background = circle(colors.drawn())
        styleRow.setOnClickListener { pickStyle(it) }

        secondRow.visibility = if (style == RoleColors.Style.GRADIENT) View.VISIBLE else View.GONE
        if (style == RoleColors.Style.GRADIENT) {
            secondCircle.background = circle(intArrayOf(colors.secondary!! or OPAQUE))
            secondRow.setOnClickListener { pickSecond(it, colors) }
        }

        // Holographic's colors are fixed: the Role Color row would only change the first one, which Discord refuses.
        val overlay = colorRow.findViewById<View>(Utils.getResId("role_settings_color_disabled_overlay", "id"))
        if (overlay != null) {
            if (style == RoleColors.Style.HOLOGRAPHIC) {
                overlay.visibility = View.VISIBLE
                overlay.setOnClickListener {
                    Utils.showToast("Holographic has its own colors. Set Style to Solid or Gradient to pick one")
                }
            } else {
                // The rows are only shown when the role can be changed, where Discord hides it too.
                overlay.visibility = View.GONE
            }
        }
    }

    private fun pickStyle(view: View) {
        if (saving) return
        val server = ServerRoles.of(guildId)
        if (server == null) {
            styleValue.text = "Loading…"
            val rows = WeakReference(this)
            ServerRoles.load(guildId, logger) { rows.get()?.draw() }
            return
        }
        if (!server.enhanced) {
            Utils.showToast("This server can't use gradient or holographic role colors")
            return
        }
        val manager = ChannelListParts.activityOf(view.context)?.supportFragmentManager ?: return
        val styles = RoleColors.Style.values()
        val current = current()
        SelectDialog().apply {
            title = "Role style"
            items = styles.map { if (it == current.style) "${it.label} ✓" else it.label }.toTypedArray()
            onResultListener = { which -> choose(styles[which], current) }
        }.show(manager, "FixesRoleStyle")
    }

    private fun choose(style: RoleColors.Style, current: RoleColors) {
        if (style == current.style) return
        // A role without a color starts from Discord's default role grey, so the gradient shows.
        val first = if (current.style == RoleColors.Style.HOLOGRAPHIC || current.primary == 0) DEFAULT_COLOR else current.primary
        save(
            when (style) {
                RoleColors.Style.SOLID -> RoleColors(current.primary, null, null)
                RoleColors.Style.GRADIENT -> RoleColors(first, RoleColors.shadeOf(first), null)
                RoleColors.Style.HOLOGRAPHIC -> RoleColors.HOLOGRAPHIC
            },
        )
    }

    /** Discord's own color picker, as for the Role Color row, for the gradient's second color. */
    private fun pickSecond(view: View, colors: RoleColors) {
        if (saving) return
        val activity = ChannelListParts.activityOf(view.context) ?: return
        val title = Utils.getResId("role_color", "string")
        val picker = ColorPickerUtils.INSTANCE.buildColorPickerDialog(activity, title, colors.secondary!! or OPAQUE)
        val rows = WeakReference(this)
        picker.k = object : ColorPicked {
            override fun onColorSelected(dialogId: Int, color: Int) {
                rows.get()?.save(RoleColors(colors.primary, color and 0xFFFFFF, null))
            }

            // Reset: a solid role again, in its first color.
            override fun onColorReset(dialogId: Int) {
                rows.get()?.save(RoleColors(colors.primary, null, null))
            }

            override fun onDialogDismissed(dialogId: Int) {}
        }
        picker.show(activity.supportFragmentManager, "FixesRoleSecondColor")
    }

    private fun save(colors: RoleColors) {
        saving = true
        draw()
        val rows = WeakReference(this)
        ServerRoles.save(guildId, roleId, colors, logger) { error ->
            val self = rows.get() ?: return@save
            self.saving = false
            if (error != null) {
                Utils.showToast(error)
            } else {
                // Discord sends the role again with its new color; until then the rows show what was saved.
                self.roleColor = colors.primary
            }
            self.draw()
        }
    }

    private fun circle(colors: IntArray) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        if (colors.size == 1) {
            setColor(colors[0])
        } else {
            orientation = GradientDrawable.Orientation.LEFT_RIGHT
            this.colors = colors
        }
    }

    companion object {
        private const val OPAQUE = -0x1000000

        /** Discord's default role color (`#99aab5`). */
        private const val DEFAULT_COLOR = 0x99AAB5

        /** The rows of an editor whose views are [root], made the first time. */
        fun of(root: View, logger: Logger): RoleStyleRows? {
            val colorRow = root.findViewById<ViewGroup>(Utils.getResId("role_settings_color_selector_container", "id"))
                ?: return null
            val parent = colorRow.parent as? ViewGroup ?: return null
            val at = parent.indexOfChild(colorRow)
            (parent.getChildAt(at + 1)?.tag as? RoleStyleRows)?.let { return it }
            return make(colorRow, parent, at, logger)
        }

        private fun make(colorRow: ViewGroup, parent: ViewGroup, at: Int, logger: Logger): RoleStyleRows? {
            val context = colorRow.context
            val copy = LayoutInflater.from(context).inflate(Utils.getResId("widget_edit_role", "layout"), parent, false)

            // Style: the Role Icon row (a title with a line under it), its icon swapped for a preview circle.
            val styleRow = copy.findViewById<RelativeLayout>(Utils.getResId("role_settings_icon_container", "id"))
                ?: return null
            val texts = styleRow.getChildAt(0) as? LinearLayout ?: return null
            (texts.getChildAt(0) as? TextView)?.text = "Style"
            val styleValue = texts.getChildAt(1) as? TextView ?: return null
            styleRow.findViewById<View>(Utils.getResId("role_settings_role_icon", "id"))?.let { styleRow.removeView(it) }
            val size = ThemeUi.dp(context, 32)
            val styleCircle = View(context)
            styleRow.addView(
                styleCircle,
                RelativeLayout.LayoutParams(size, size).apply {
                    addRule(RelativeLayout.CENTER_VERTICAL)
                    addRule(RelativeLayout.ALIGN_PARENT_END)
                    val margin = ThemeUi.dp(context, 16)
                    setMargins(margin, margin, margin, margin)
                },
            )
            // The Role Icon row isn't tappable in Discord's layout: give it the Role Color row's ripple.
            styleRow.isClickable = true
            styleRow.isFocusable = true
            styleRow.background = colorRow.background?.constantState?.newDrawable()?.mutate()
            // The title and line keep their width away from the circle.
            (texts.layoutParams as? RelativeLayout.LayoutParams)?.let { params ->
                params.addRule(RelativeLayout.START_OF, View.generateViewId().also { styleCircle.id = it })
            }
            styleRow.layoutParams = styleRow.layoutParams.apply { height = ViewGroup.LayoutParams.WRAP_CONTENT }
            styleRow.minimumHeight = ThemeUi.dp(context, 64)

            // Second color: a copy of the Role Color row.
            val secondRow = copy.findViewById<ViewGroup>(Utils.getResId("role_settings_color_selector_container", "id"))
                ?: return null
            (secondRow.getChildAt(0) as? TextView)?.text = "Second color"
            val secondCircle = secondRow.findViewById<View>(Utils.getResId("role_settings_current_color_display", "id"))
                ?: return null
            secondRow.findViewById<View>(Utils.getResId("role_settings_color_disabled_overlay", "id"))?.visibility = View.GONE

            for (row in listOf<View>(styleRow, secondRow)) (row.parent as? ViewGroup)?.removeView(row)
            // The copies' ids are Discord's: the editor's own views come first in the tree, but clear them anyway.
            styleRow.id = View.NO_ID
            secondRow.id = View.NO_ID
            secondCircle.id = View.NO_ID

            val rows = RoleStyleRows(logger, colorRow, styleRow, styleValue, styleCircle, secondRow, secondCircle)
            styleRow.tag = rows
            parent.addView(styleRow, at + 1)
            parent.addView(secondRow, at + 2)
            return rows
        }
    }
}
