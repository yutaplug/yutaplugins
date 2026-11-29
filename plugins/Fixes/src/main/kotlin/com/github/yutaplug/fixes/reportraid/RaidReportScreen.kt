package com.github.yutaplug.fixes.reportraid

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.aliucord.Http
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.utils.IOUtils
import com.discord.app.AppFragment
import com.discord.stores.StoreStream
import com.discord.views.CheckedSetting
import com.discord.views.LoadingButton
import org.json.JSONArray
import org.json.JSONObject

/**
 * Newer Discord's "Report a Raid" screen, built from 126.21's own report screen (`widget_mobile_reports`, with one
 * `view_reports_menu_node`), so it looks like Discord's other reports.
 *
 * Sending does what newer Discord does: it records the behaviors picked (the `guild_raid_reported` event, only when
 * some were), then calls `/guilds/{id}/auto-moderation/report-raid`, which posts the raid alert in the server.
 */
class RaidReportScreen : AppFragment(Utils.getResId("widget_mobile_reports", "layout")) {
    private val picked = LinkedHashSet<String>()
    private val checks = ArrayList<CheckedSetting>()
    private var sendButton: LoadingButton? = null
    private var errorText: TextView? = null
    private var sending = false

    private val guildId: Long get() = arguments?.getLong(GUILD) ?: 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        savedInstanceState?.getStringArrayList(PICKED)?.let { picked.addAll(it) }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putStringArrayList(PICKED, ArrayList(picked))
    }

    override fun onViewBound(view: View) {
        super.onViewBound(view)
        setActionBarDisplayHomeAsUpEnabled(true)
        view.byName<View>("mobile_reports_progress_bar").visibility = View.GONE
        val holder = view.byName<ViewGroup>("menu_reports_node_view_holder")
        val inflater = LayoutInflater.from(holder.context)
        val page = inflater.inflate(Utils.getResId("view_reports_menu_node", "layout"), holder, false)
        holder.addView(page)
        for (name in HIDDEN_PARTS) page.byName<View>(name).visibility = View.GONE

        page.byName<TextView>("mobile_reports_node_header").text = "Report a Raid"
        val question = page.byName<TextView>("mobile_reports_node_subheader")
        question.text = question()
        question.movementMethod = LinkMovementMethod.getInstance()
        question.visibility = View.VISIBLE

        val choices = page.byName<ViewGroup>("mobile_reports_multiselect")
        choices.visibility = View.VISIBLE
        checks.clear()
        for ((value, label) in RAID_KINDS) {
            val check = inflater.inflate(Utils.getResId("view_mobile_reports_multicheck_item", "layout"), choices, false) as CheckedSetting
            check.setText(label)
            check.isChecked = value in picked
            check.setOnCheckedListener { on -> if (on) picked.add(value) else picked.remove(value) }
            choices.addView(check)
            checks.add(check)
        }

        errorText = page.byName("report_node_bottom_button_error_text")
        val cancel = page.byName<TextView>("report_node_bottom_button_cancel")
        cancel.visibility = View.VISIBLE
        cancel.setOnClickListener { activity?.finish() }
        val send = page.byName<LoadingButton>("report_node_bottom_button")
        send.visibility = View.VISIBLE
        send.setText("Submit")
        send.setOnClickListener { send() }
        sendButton = send
        showSending(sending)
    }

    override fun onDestroyView() {
        checks.clear()
        sendButton = null
        errorText = null
        super.onDestroyView()
    }

    private fun question(): CharSequence {
        val text = SpannableStringBuilder("Which behavior best describes how this raid is currently disrupting your server? ")
        val start = text.length
        text.append("Learn more about raids")
        val link = object : ClickableSpan() {
            override fun onClick(widget: View) {
                try {
                    widget.context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(HELP)))
                } catch (_: Exception) {
                    Utils.showToast("Could not open the link")
                }
            }
        }
        text.setSpan(link, start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return text
    }

    private fun send() {
        if (sending) return
        val id = guildId
        if (!RaidReportRow.canReport(id)) {
            showError("You can no longer report a raid in this server.")
            return
        }
        sending = true
        errorText?.visibility = View.GONE
        showSending(true)
        // In the screen's order, whatever order they were ticked in.
        val kinds = RAID_KINDS.keys.filter { it in picked }
        Utils.threadPool.execute {
            val problem = try {
                submit(id, kinds)
                null
            } catch (e: Throwable) {
                logger.error("Could not report a raid in $id", e)
                e.message ?: "Something went wrong. Try again."
            }
            Utils.mainThread.post {
                sending = false
                if (problem == null) {
                    Utils.showToast("Raid report submitted")
                    activity?.finish()
                } else {
                    showSending(false)
                    showError(problem)
                }
            }
        }
    }

    private fun showSending(on: Boolean) {
        sendButton?.setIsLoading(on)
        sendButton?.isEnabled = !on
        for (check in checks) check.isEnabled = !on
    }

    private fun showError(message: String) {
        val view = errorText ?: return
        view.text = message
        view.visibility = View.VISIBLE
    }

    private fun <T : View> View.byName(name: String): T = findViewById(Utils.getResId(name, "id"))

    companion object {
        private const val GUILD = "guild_id"
        private const val PICKED = "raid_types"
        private const val HELP = "https://support.discord.com/hc/articles/10989121220631"
        private val logger = Logger("Fixes/ReportRaid")

        /** Parts of Discord's report page this screen doesn't use (some show unless hidden). */
        private val HIDDEN_PARTS = arrayOf(
            "mobile_reports_node_success_shield", "mobile_reports_node_info_box", "mobile_reports_node_block_user",
            "mobile_reports_node_message_preview", "mobile_reports_node_channel_preview",
            "mobile_reports_node_directory_channel_preview_title", "mobile_reports_node_directory_channel_preview",
            "mobile_reports_node_breadcrumbs", "mobile_reports_node_child_list", "report_node_bottom_button_description",
        )

        /** Newer Discord's raid kinds and their labels, in its order. */
        private val RAID_KINDS = linkedMapOf(
            "MESSAGE_SPAM" to "Spamming channels",
            "DM_SPAM" to "Spamming DMs",
            "MENTION_SPAM" to "Spamming mentions",
            "SUSPICIOUS_USERS" to "Nothing yet, but suspicious new members",
            "SETTINGS_SPAM" to "Changing server and channel settings",
        )

        fun of(guildId: Long) = RaidReportScreen().apply { arguments = Bundle().apply { putLong(GUILD, guildId) } }

        /** Runs on a background thread; throws with a message to show when Discord refuses. */
        private fun submit(guildId: Long, kinds: List<String>) {
            if (kinds.isNotEmpty()) {
                // Newer Discord still sends the alert when this fails.
                try {
                    recordKinds(guildId, kinds)
                } catch (e: Throwable) {
                    logger.error("Could not record the raid's behaviors", e)
                }
            }
            // The alert goes to the server's safety alerts or community updates channel; without one there's
            // nowhere to post it, and newer Discord doesn't call this.
            if (StoreStream.getGuilds().guilds[guildId]?.publicUpdatesChannelId == null) return
            post("/guilds/$guildId/auto-moderation/report-raid", null)
        }

        private fun recordKinds(guildId: Long, kinds: List<String>) {
            val event = JSONObject().put("type", "guild_raid_reported").put(
                "properties",
                JSONObject()
                    .put("client_track_timestamp", System.currentTimeMillis())
                    .put("guild_id", guildId.toString())
                    .put("raid_types", JSONArray(kinds)),
            )
            val body = JSONObject().put("events", JSONArray().put(event))
            trackingToken()?.let { body.put("token", it) }
            post("/science", body)
        }

        /** The token READY gave for this, which Discord's analytics store keeps even while Aliucord blocks tracking. */
        private fun trackingToken(): String? = try {
            val store = StoreStream.getAnalytics()
            val field = store.javaClass.getDeclaredField("analyticsToken")
            field.isAccessible = true
            (field.get(store) as? String)?.takeIf { it.isNotEmpty() }
        } catch (_: Throwable) {
            null
        }

        private fun post(route: String, body: JSONObject?) {
            val request = Http.Request.newDiscordRNRequest(route, "POST")
            try {
                request.setRequestTimeout(15_000)
                request.setHeader("Content-Type", "application/json")
                request.executeWithBody(body?.toString() ?: "{}")
                val status = request.conn.responseCode
                if (status / 100 == 2) return
                if (status == 429) throw IllegalStateException("You are being rate limited. Try again later.")
                val said = try {
                    JSONObject(request.conn.errorStream?.let { IOUtils.readAsText(it) } ?: "").optString("message")
                } catch (_: Exception) {
                    ""
                }
                throw IllegalStateException(if (said.isNotEmpty()) said else "Discord couldn't take the report ($status).")
            } finally {
                request.close()
            }
        }
    }
}
