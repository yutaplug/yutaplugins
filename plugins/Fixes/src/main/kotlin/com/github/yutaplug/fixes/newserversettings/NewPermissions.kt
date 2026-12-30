package com.github.yutaplug.fixes.newserversettings

import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import com.aliucord.wrappers.GuildRoleWrapper.Companion.permissions
import com.discord.restapi.RestAPIParams
import com.discord.utilities.permissions.PermissionUtils
import com.discord.views.CheckedSetting
import com.discord.widgets.servers.WidgetServerSettingsEditRole
import com.github.yutaplug.fixes.ThemeUi

/**
 * The role page's switches for permissions newer than 126.21, each where newer Discord has it, with its texts. Pin
 * Messages isn't one of them: Aliucord adds that itself.
 */
internal class NewPermissions private constructor(private val rows: List<Row>, private val renamed: List<Renamed>) {
    private class Row(val bit: Long, val view: CheckedSetting)

    /** One of Discord's own rows, with the texts it had. */
    private class Renamed(val view: CheckedSetting, val title: CharSequence?, val text: CharSequence?)

    /** [neighbor] is the Discord row it goes next to. Two after the same one are in the order they're listed. */
    private class Added(
        val bit: Int,
        val title: String,
        val text: String,
        val neighbor: String,
        val above: Boolean = false,
    )

    /** What Discord does for its own rows on each update of the role or your permissions. */
    fun update(screen: WidgetServerSettingsEditRole, model: WidgetServerSettingsEditRole.Model) {
        val given = model.role.permissions
        for (row in rows) {
            val isOn = PermissionUtils.can(row.bit, given)
            row.view.isChecked = isOn
            when (model.manageStatus) {
                WidgetServerSettingsEditRole.Model.ManageStatus.CAN_MANAGE_ADMIN -> letChange(row, screen, model)
                WidgetServerSettingsEditRole.Model.ManageStatus.CAN_MANAGE_CONDITIONAL -> when {
                    !PermissionUtils.can(row.bit, model.myPermissions) ->
                        row.view.b(ThemeUi.resourceId("help_missing_permission", "string"))
                    // Turning it off would take it away from yourself.
                    isOn && model.isSingular(row.bit) ->
                        row.view.b(ThemeUi.resourceId("help_singular_permission", "string"))
                    else -> letChange(row, screen, model)
                }
                else -> row.view.c(WidgetServerSettingsEditRole.`access$getLockMessage`(screen, model, false))
            }
        }
    }

    private fun letChange(row: Row, screen: WidgetServerSettingsEditRole, model: WidgetServerSettingsEditRole.Model) {
        row.view.e {
            screen.view?.findViewById<View>(ThemeUi.resourceId("edit_role_name", "id"))?.clearFocus()
            val changed = RestAPIParams.Role.createWithRole(model.role)
            changed.permissions = model.role.permissions xor row.bit
            WidgetServerSettingsEditRole.`access$patchRole`(screen, model.guildId, changed)
        }
    }

    fun undo() {
        for (row in rows) (row.view.parent as? ViewGroup)?.removeView(row.view)
        for (row in renamed) {
            row.view.setText(row.title)
            row.view.setSubtext(row.text)
        }
    }

    companion object {
        private const val EXPRESSIONS = "role_settings_manage_emojis_and_stickers"
        private const val EVENTS = "role_settings_manage_events"
        private const val VIDEO = "role_settings_voice_video"
        private const val TTS = "role_settings_send_tts_messages"
        private const val COMMANDS = "role_settings_use_application_commands"

        private val ADDED = listOf(
            Added(
                43,
                "Create Expressions",
                "Allows members to add custom emojis, stickers and sounds in this server.",
                EXPRESSIONS,
                above = true,
            ),
            Added(
                52,
                "Bypass Slowmode",
                "Allows members to send messages without being affected by slowmode.",
                "role_settings_manage_threads",
                above = true,
            ),
            Added(46, "Send Voice Messages", "Allows members to send voice messages.", TTS),
            Added(49, "Create Polls", "Allows members to create polls.", TTS),
            Added(39, "Use Activities", "Allows members to use Activities.", COMMANDS),
            Added(
                50,
                "Use External Apps",
                "Allows apps that members have added to their account to post messages. When disabled, the messages will " +
                    "be private.",
                COMMANDS,
            ),
            Added(42, "Use Soundboard", "Allows members to send sounds from server soundboard.", VIDEO),
            Added(
                45,
                "Use External Sounds",
                "Allows members to use sounds from other servers if they’re a Discord Nitro member.",
                VIDEO,
            ),
            Added(
                48,
                "Set Voice Channel Status",
                "Allows members to create and edit voice channel status.",
                "role_settings_voice_move_members",
            ),
            Added(44, "Create Events", "Allows members to create events.", EVENTS, above = true),
        )

        /** Has the switches on the role page whose views are [root], adding them the first time. */
        fun of(root: View): NewPermissions? {
            // On one of Discord's rows: the lists they're in change.
            val row = root.findViewById<View>(ThemeUi.resourceId(EXPRESSIONS, "id")) ?: return null
            return row.tag as? NewPermissions ?: addTo(root).also { row.tag = it }
        }

        /** Takes the switches off [root], if they were added. */
        fun remove(root: View) {
            val row = root.findViewById<View>(ThemeUi.resourceId(EXPRESSIONS, "id")) ?: return
            (row.tag as? NewPermissions)?.undo()
            row.tag = null
        }

        private fun addTo(root: View): NewPermissions {
            val rows = ArrayList<Row>()
            val lastBelow = HashMap<String, View>()
            for (added in ADDED) {
                val neighbor = root.findViewById<CheckedSetting>(ThemeUi.resourceId(added.neighbor, "id")) ?: continue
                val list = neighbor.parent as? LinearLayout ?: continue
                val view = lookingLike(neighbor)
                view.setText(added.title)
                view.setSubtext(added.text)
                val at = if (added.above) {
                    list.indexOfChild(neighbor)
                } else {
                    list.indexOfChild(lastBelow[added.neighbor] ?: neighbor) + 1
                }
                list.addView(view, at)
                if (!added.above) lastBelow[added.neighbor] = view
                rows.add(Row(1L shl added.bit, view))
            }
            // The two that were split only change other people's now.
            val renamed = listOfNotNull(
                rename(
                    root,
                    EXPRESSIONS,
                    "Manage Expressions",
                    "Allows members to edit or remove custom emojis, stickers and sounds in this server.",
                ),
                rename(root, EVENTS, "Manage Events", "Allows members to edit and cancel events."),
            )
            return NewPermissions(rows, renamed)
        }

        private fun rename(list: View, id: String, title: String, text: String): Renamed? {
            val view = list.findViewById<CheckedSetting>(ThemeUi.resourceId(id, "id")) ?: return null
            val before = Renamed(view, view.l.a().text, view.l.f().text)
            view.setText(title)
            view.setSubtext(text)
            return before
        }

        /** A row made in code has none of the style Discord's get from their layout, so it's copied from one of them. */
        private fun lookingLike(row: CheckedSetting): CheckedSetting {
            val made = CheckedSetting(row.context, null)
            made.layoutParams = LinearLayout.LayoutParams(row.layoutParams as LinearLayout.LayoutParams)
            // Without a picture its view is still there, and moves the texts away from the edge.
            made.findViewById<View>(ThemeUi.resourceId("setting_drawable_left", "id"))?.visibility = View.GONE
            for ((from, to) in listOf(row.l.a() to made.l.a(), row.l.f() to made.l.f())) {
                to.setTextColor(from.textColors)
                to.setTextSize(TypedValue.COMPLEX_UNIT_PX, from.textSize)
                to.typeface = from.typeface
            }
            return made
        }
    }
}
