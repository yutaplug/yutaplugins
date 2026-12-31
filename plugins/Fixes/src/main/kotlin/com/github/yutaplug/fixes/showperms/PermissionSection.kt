package com.github.yutaplug.fixes.showperms

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.cardview.widget.CardView
import com.aliucord.Utils
import com.discord.stores.StoreStream
import com.discord.utilities.permissions.PermissionUtils
import com.discord.widgets.user.usersheet.WidgetUserSheetViewModel
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.newserversettings.roles.StoredWords
import com.github.yutaplug.fixes.profilestyles.SheetLooks
import com.google.android.material.chip.ChipGroup
import java.lang.ref.WeakReference

/**
 * The Permissions section of a profile that's open in a server, under the person's roles: a chip for each permission,
 * made from the ones Discord shows roles in. Only the strongest show until the last chip is tapped.
 *
 * It's never hidden or shown again, only added: Profile board's tabs hide it with the other sections.
 */
internal class PermissionSection private constructor(private val header: TextView, private val chips: ChipGroup) {
    /** What it shows, as profiles are set up again several times while they load. */
    private var shown = -1L
    private var timedOut = false
    private var isOpen = false

    private fun show(given: Long, isTimedOut: Boolean) {
        if (given == shown && isTimedOut == timedOut) return
        shown = given
        timedOut = isTimedOut
        val title = StoredWords.of(header.context, "permissions", "Permissions")
        header.text = if (isTimedOut) "$title (timed out)" else title
        fill()
    }

    private fun fill() {
        val context = chips.context
        val given = PermissionList.strongestFirst(shown)
        // A chip that only hides one or two others isn't worth it.
        val few = if (isOpen || given.size <= FEW + 2) given.size else FEW
        val color = SheetLooks.cardColorAround(chips)
        chips.removeAllViews()
        for (one in given.subList(0, few)) chips.addView(chip(one.nameIn(context, false), color))
        if (given.isEmpty()) chips.addView(chip("None", color))
        if (few == given.size) return
        val more = chip("+${given.size - few}", color)
        more.contentDescription = "Show ${given.size - few} more"
        more.setOnClickListener {
            isOpen = true
            fill()
        }
        chips.addView(more)
    }

    private fun chip(words: String, color: Int?): CardView {
        val made = LayoutInflater.from(chips.context)
            .inflate(ThemeUi.resourceId("guild_role_chip", "layout"), chips, false) as CardView
        made.findViewById<View>(ThemeUi.resourceId("role_chip_dot", "id")).visibility = View.GONE
        made.findViewById<View>(ThemeUi.resourceId("role_chip_icon", "id")).visibility = View.GONE
        made.findViewById<TextView>(ThemeUi.resourceId("role_chip_text", "id")).text = words
        // Profile effects may have colored the profile before this chip was made.
        if (color != null) {
            made.setCardBackgroundColor(color)
            made.cardElevation = 0f
        }
        return made
    }

    companion object {
        /** How many chips show at first. */
        private const val FEW = 8

        /** The ones made, to take them out when the fix stops. Closed profiles mustn't stay in memory. */
        private val made = ArrayList<WeakReference<View>>()

        fun show(sheet: View, state: WidgetUserSheetViewModel.ViewState.Loaded) {
            val guildId = state.guildId ?: return
            val member = state.guildMember ?: return
            val guild = StoreStream.getGuilds().getGuild(guildId) ?: return
            val content = sheet.findViewById<LinearLayout>(ThemeUi.resourceId("user_sheet_content", "id")) ?: return
            val roles = StoreStream.getGuilds().roles[guildId] ?: return
            val given = PermissionList.complete(
                PermissionUtils.computeNonThreadPermissions(state.user.id, guildId, guild.ownerId, member, roles, null),
            )
            // Discord doesn't let owners and admins be timed out.
            val isTimedOut = member.isCommunicationDisabled && given and PermissionList.ADMINISTRATOR == 0L
            val section = sectionIn(content) ?: build(content) ?: return
            section.show(if (isTimedOut) given and PermissionList.TIMED_OUT else given, isTimedOut)
        }

        fun removeAll() {
            for (reference in made) {
                val view = reference.get() ?: continue
                (view.parent as? ViewGroup)?.removeView(view)
            }
            made.clear()
        }

        private fun sectionIn(content: ViewGroup): PermissionSection? {
            var at = 0
            while (at < content.childCount) (content.getChildAt(at++).tag as? PermissionSection)?.let { return it }
            return null
        }

        private fun build(content: LinearLayout): PermissionSection? {
            val context: Context = content.context
            // An activity's section, for its header: the profile's own headers can't be copied.
            val root = LayoutInflater.from(context)
                .inflate(Utils.getResId("widget_user_rich_presence", "layout"), content, false) as? LinearLayout ?: return null
            val header = root.findViewById<TextView>(ThemeUi.resourceId("rich_presence_header", "id")) ?: return null
            root.removeAllViews()
            root.addView(header)

            val chips = ChipGroup(context)
            chips.chipSpacingHorizontal = ThemeUi.dp(context, 4)
            chips.chipSpacingVertical = ThemeUi.dp(context, 4)
            val place = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            val side = ThemeUi.dp(context, 16)
            place.setMargins(side, 0, side, ThemeUi.dp(context, 8))
            root.addView(chips, place)

            val section = PermissionSection(header, chips)
            root.tag = section
            val roles = content.findViewById<View>(ThemeUi.resourceId("user_sheet_guild_container", "id"))
            val at = if (roles != null && roles.parent === content) content.indexOfChild(roles) + 1 else content.childCount
            content.addView(root, at)
            made.removeAll { it.get() == null }
            made.add(WeakReference(root))
            return section
        }
    }
}
