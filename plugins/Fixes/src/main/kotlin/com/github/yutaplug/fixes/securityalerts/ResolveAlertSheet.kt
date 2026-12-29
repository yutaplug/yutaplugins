package com.github.yutaplug.fixes.securityalerts

import android.os.Bundle
import android.view.View
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.widgets.BottomSheet
import com.discord.views.CheckedSetting
import com.github.yutaplug.fixes.CaptchaRequests
import com.github.yutaplug.fixes.FixOptionsPage
import com.github.yutaplug.fixes.OpenActivities
import com.github.yutaplug.fixes.voice.SheetRows
import com.google.android.material.bottomsheet.BottomSheetBehavior
import org.json.JSONObject

/**
 * Newer Discord's "What happened?", which marks a raid alert as resolved for the other moderators. Discord takes one
 * reason: newer Discord lets you tick several and sends the first.
 */
internal class ResolveAlertSheet : BottomSheet() {
    private var picked: String? = null

    override fun onViewCreated(view: View, bundle: Bundle?) {
        super.onViewCreated(view, bundle)
        setBottomSheetCollapsedStateDisabled()
        setBottomSheetState(BottomSheetBehavior.STATE_EXPANDED)
        val context = requireContext()
        picked = bundle?.getString(PICKED)
        addView(SheetRows.header(context, "What happened?"))
        addView(
            FixOptionsPage.makeSubtext(
                context,
                "Let your mods know how this alert was resolved. Discord will use your response to improve our alerts and tools.",
            ),
        )
        val rows = ArrayList<CheckedSetting>()
        for ((reason, text) in REASONS) {
            val row = SheetRows.radio(context, text, null, null, null)
            row.isChecked = reason == picked
            row.e {
                picked = reason
                for (other in rows) other.isChecked = other === row
            }
            rows.add(row)
            addView(row)
        }
        addView(
            SheetRows.button(context, "Mark as resolved") {
                val reason = picked
                if (reason == null) Utils.showToast("Pick what happened first") else send(reason)
            },
        )
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(PICKED, picked)
    }

    private fun send(reason: String) {
        val guildId = requireArguments().getLong(GUILD)
        val body = JSONObject()
            .put("alert_message_id", requireArguments().getLong(MESSAGE).toString())
            .put("reason", reason)
        dismissAllowingStateLoss()
        val path = "/guilds/$guildId/auto-moderation/false-alarm"
        CaptchaRequests.send({ OpenActivities.front() }, logger, path, "POST", body) { response, problem ->
            Utils.showToast(if (response != null) "Marked as resolved" else problem ?: "Couldn't mark it as resolved", response == null)
        }
    }

    companion object {
        const val TAG = "FixesResolveAlert"
        private const val GUILD = "guild_id"
        private const val MESSAGE = "message_id"
        private const val PICKED = "reason"
        private val logger = Logger("Fixes/SecurityAlerts")

        private val REASONS = listOf(
            "LEGITIMATE_ACTIVITY" to "Increased activity from normal members. No action needed.",
            "DM_SPAM" to "DM spam. Spammers were removed.",
            "JOIN_RAID" to "Join raid. Raiders were removed.",
            "OTHER" to "Other",
        )

        fun of(guildId: Long, messageId: Long) = ResolveAlertSheet().apply {
            arguments = Bundle().apply {
                putLong(GUILD, guildId)
                putLong(MESSAGE, messageId)
            }
        }
    }
}
