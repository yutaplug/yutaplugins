package com.github.yutaplug.fixes.profileactivities

import android.content.Context
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.api.activity.Activity
import com.discord.api.activity.ActivityType
import com.discord.api.application.Application
import com.discord.models.presence.Presence
import com.discord.stores.StoreApplication
import com.discord.stores.StoreStream
import com.discord.utilities.streams.StreamContext
import com.discord.widgets.user.presence.ModelRichPresence
import com.discord.widgets.user.presence.ViewHolderUserRichPresence
import com.discord.widgets.user.usersheet.WidgetUserSheet
import com.discord.widgets.user.usersheet.WidgetUserSheetViewModel
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.ThemeUi
import java.lang.reflect.Method

/**
 * Every activity on the user sheet, like newer Discord: 126.21 draws only the first one (game, Spotify, stage, ...)
 * in the sheet's rich presence slot. The others get the same cards (126.21's own, made the way the sheet makes its
 * own, `ViewHolderUserRichPresence.Companion.setRichPresence`), in a column right under that slot. Each card is drawn
 * from a copy of the presence that holds only its activity, so it shows that one.
 *
 * Like newer Discord, only one game (Playing activity) is shown, and copies of one activity are shown once; see
 * [onePlaying].
 *
 * With "Show all activities" off, the column starts closed behind a "Show N more activities" row.
 */
internal class ProfileActivitiesFix :
    Fix(
        "ProfileActivities",
        "All activities on profiles",
        "Shows every activity someone has on their profile (games, Spotify, ...), like newer Discord, instead of " +
            "only the first one.",
    ) {
    val showAllOption = FixOption(
        "profileActivitiesShowAll",
        "Show all activities",
        "Shows every activity right away. When off, the ones after the first stay behind a \"Show more\" row.",
        true,
    )

    override val fixOptions
        get() = listOf(showAllOption)

    private val containerId by lazy { Utils.getResId("rich_presence_container", "id") }

    private val companion: Any by lazy { ViewHolderUserRichPresence::class.java.getField("Companion").get(null)!! }
    private val setRichPresence: Method by lazy {
        companion.javaClass.getMethod(
            "setRichPresence",
            ViewGroup::class.java,
            Activity::class.java,
            StreamContext::class.java,
            ViewHolderUserRichPresence::class.java,
        )
    }

    override fun start(context: Context) {
        val showAll = isOptionOn(showAllOption)
        patcher.patch(
            WidgetUserSheet::class.java.getDeclaredMethod("configureUI", WidgetUserSheetViewModel.ViewState::class.java),
            Hook { call ->
                val state = call.args[0] as? WidgetUserSheetViewModel.ViewState.Loaded ?: return@Hook
                val sheet = call.thisObject as WidgetUserSheet
                try {
                    draw(sheet, state, showAll)
                } catch (e: Throwable) {
                    logger.error("Couldn't show the other activities", e)
                }
            },
        )
    }

    private fun draw(sheet: WidgetUserSheet, state: WidgetUserSheetViewModel.ViewState.Loaded, showAll: Boolean) {
        val root = sheet.view ?: return
        val slot = root.findViewById<View>(containerId) ?: return
        val parent = slot.parent as? ViewGroup ?: return
        val presence = state.presence
        val activities = presence?.activities.orEmpty().filter { it.p() != ActivityType.CUSTOM_STATUS }
        // The first is already in the sheet's own slot.
        val others = if (activities.size > 1) onePlaying(activities) else emptyList()

        var column = parent.findViewWithTag<LinearLayout>(TAG)
        if (others.isEmpty()) {
            column?.visibility = View.GONE
            return
        }
        if (column == null) {
            column = LinearLayout(parent.context).apply {
                orientation = LinearLayout.VERTICAL
                tag = TAG
            }
            val params = (slot.layoutParams as? LinearLayout.LayoutParams)?.let { LinearLayout.LayoutParams(it) }
                ?: LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            parent.addView(column, parent.indexOfChild(slot) + 1, params)
        }
        column.visibility = View.VISIBLE
        val column1 = column

        // The cards' frames, then the "Show more" row as the last child; made once, reused for each update.
        val toggle = moreRow(column1)
        while (column1.childCount - 1 < others.size) {
            column1.addView(FrameLayout(column1.context), column1.childCount - 1, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ))
        }
        val opened = showAll || toggle.isSelected
        val applications = applications()
        var i = 0
        while (i < column1.childCount - 1) {
            val frame = column1.getChildAt(i) as FrameLayout
            val activity = others.getOrNull(i)
            if (activity == null || !opened) {
                frame.visibility = View.GONE
                i++
                continue
            }
            frame.visibility = View.VISIBLE
            card(sheet, frame, state, presence!!, activity, applications)
            i++
        }
        if (showAll || toggle.isSelected) {
            toggle.visibility = View.GONE
        } else {
            toggle.visibility = View.VISIBLE
            val count = others.size
            toggle.text = if (count == 1) "Show 1 more activity" else "Show $count more activities"
            toggle.setOnClickListener {
                toggle.isSelected = true
                draw(sheet, state, false)
            }
        }
    }

    /**
     * The activities after the first (which the sheet's own slot shows), with only one game among them, like newer
     * Discord: it shows every activity but a single Playing one, the one with details if any has them, then the
     * newest. When the slot already shows a game, no other game is added.
     */
    private fun onePlaying(activities: List<Activity>): List<Activity> {
        val first = activities[0]
        val game = if (first.p() == ActivityType.PLAYING) {
            first
        } else {
            activities.filter { it.p() == ActivityType.PLAYING }.sortedWith(
                compareByDescending<Activity> { rich(it) }.thenByDescending { it.d() },
            ).firstOrNull()
        }
        // Copies of one activity (an RPC app connected twice sends the same one again) are shown once.
        val seen = HashSet<String>()
        seen.add(sameKey(first))
        return activities.subList(1, activities.size).filter {
            (it.p() != ActivityType.PLAYING || it === game) && seen.add(sameKey(it))
        }
    }

    /** What makes two activities the same one to the eye: their app, kind and every line of text. */
    private fun sameKey(activity: Activity): String =
        listOf(activity.p(), activity.a(), activity.h(), activity.e(), activity.l()).joinToString("\u0000")

    /** Whether newer Discord counts an activity as having details: text, a picture's details, or a party. */
    private fun rich(activity: Activity): Boolean {
        val assets = activity.b()
        return activity.e() != null || activity.l() != null || activity.i() != null ||
            (assets != null && (assets.a() != null || assets.d() != null))
    }

    private fun card(
        sheet: WidgetUserSheet,
        frame: FrameLayout,
        state: WidgetUserSheetViewModel.ViewState.Loaded,
        presence: Presence,
        activity: Activity,
        applications: Map<Long, Application>,
    ) {
        val previous = frame.tag as? ViewHolderUserRichPresence
        val holder = setRichPresence.invoke(companion, frame, activity, null, previous) as ViewHolderUserRichPresence
        frame.tag = holder
        val appId = activity.a()
        val application = appId?.let { applications[it] }
        if (appId != null && application == null) StoreStream.getApplication().fetchIfNonexisting(appId)
        val alone = Presence(presence.status, presence.clientStatuses, listOf(activity))
        holder.configureUi(
            sheet.parentFragmentManager,
            null,
            state.isMe,
            state.user,
            sheet.requireContext().applicationContext,
            ModelRichPresence(alone, application),
            state.userInSameVoiceChannel,
        )
        holder.configureUiTimestamp(activity, sheet)
    }

    /** The apps 126.21 has loaded, for the cards' pictures; an app it hasn't is fetched for the next update. */
    @Suppress("UNCHECKED_CAST")
    private fun applications(): Map<Long, Application> = try {
        StoreApplication.`access$getApplicationsSnapshot$p`(StoreStream.getApplication()) as Map<Long, Application>
    } catch (_: Throwable) {
        emptyMap()
    }

    /** The "Show N more activities" row, the column's last child. */
    private fun moreRow(column: LinearLayout): TextView {
        (column.getChildAt(column.childCount - 1) as? TextView)?.let { return it }
        val context = column.context
        val row = TextView(context, null, 0, com.lytefast.flexinput.R.i.UiKit_TextView_Semibold).apply {
            setTextColor(ThemeUi.color(context, "colorTextLink", Color.rgb(0x00, 0xA8, 0xFC)))
            val pad = ThemeUi.dp(context, 8)
            setPadding(0, pad, 0, pad)
            visibility = View.GONE
        }
        column.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        return row
    }

    override fun stop(context: Context) {}

    private companion object {
        const val TAG = "FixesMoreActivities"
    }
}
