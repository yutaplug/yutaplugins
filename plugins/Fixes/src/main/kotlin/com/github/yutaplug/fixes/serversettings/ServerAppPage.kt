package com.github.yutaplug.fixes.serversettings

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.aliucord.Http
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.fragments.ConfirmDialog
import com.aliucord.fragments.SettingsPage
import com.discord.utilities.images.MGImages
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.RoundPicture
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.channellist.ChannelListParts
import com.github.yutaplug.fixes.discovery.AppAbout
import com.github.yutaplug.fixes.onboarding.PickRow
import com.github.yutaplug.fixes.updater.UpdaterUi
import com.lytefast.flexinput.R
import org.json.JSONObject

/**
 * A bot or app from a server's Integrations page: who added it, its description, who can use its commands
 * ([AppCommandsPage]), and Remove, which asks first.
 *
 * Run by Aliucord's page proxy: never checks isAdded or view, and shows dialogs on the activity (see CLAUDE.md).
 */
internal class ServerAppPage(private val app: ServerApp) : SettingsPage() {
    private val logger = Logger("Fixes/ServerSettingsFix")

    /** False once the page is closed. */
    private var open = false

    override fun onViewBound(view: View) {
        super.onViewBound(view)
        open = true
        setActionBarTitle(app.name)
        val context = linearLayout.context
        linearLayout.setBackgroundColor(ThemeUi.color(context, "colorBackgroundPrimary", Color.DKGRAY))
        val side = ThemeUi.dp(context, 16)
        linearLayout.setPadding(side, ThemeUi.dp(context, 24), side, side)

        val icon = SimpleDraweeView(context)
        RoundPicture.apply(icon)
        MGImages.setImage(icon, app.iconUrl)
        val size = ThemeUi.dp(context, ICON_DP)
        linearLayout.addView(icon, LinearLayout.LayoutParams(size, size).apply { gravity = Gravity.CENTER_HORIZONTAL })

        addLine(TextView(context, null, 0, R.i.UiKit_TextView_H1_Bold), app.name, 12)
        if (app.addedBy != null) addLine(TextView(context, null, 0, R.i.UiKit_TextView_Subtext), "Added by ${app.addedBy}", 4)

        if (app.description.isNotEmpty()) {
            AppAbout.addTo(linearLayout, logger)?.let { AppAbout.show(it, app.description, logger) }
        }

        if (app.applicationId != 0L && CommandTargets.canManage(app.guildId)) addCommandsRow()

        val remove = UpdaterUi.button(context, "Remove", UpdaterUi.Kind.RED) { confirm(it) }
        linearLayout.addView(
            remove,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ThemeUi.dp(context, 44))
                .apply { topMargin = ThemeUi.dp(context, 24) },
        )
    }

    override fun onDestroyView() {
        open = false
        super.onDestroyView()
    }

    /** Like newer Discord, only for those who can manage roles, which changing command permissions needs. */
    private fun addCommandsRow() {
        val context = linearLayout.context
        val row = PickRow(context, "Command permissions", "Who can use this app's commands, and in which channels")
        row.check.visibility = View.GONE
        row.icon.setImageDrawable(
            PickRow.discordIcon(context, "ic_slash_command_24dp", ThemeUi.color(context, "colorInteractiveNormal", Color.LTGRAY)),
        )
        row.view.setOnClickListener { Utils.openPageWithProxy(it.context, AppCommandsPage(app)) }
        val card = PickRow.card(context)
        card.addView(row.view)
        linearLayout.addView(
            card,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = ThemeUi.dp(context, 24) },
        )
    }

    private fun addLine(view: TextView, text: String, top: Int) {
        view.text = text
        view.gravity = Gravity.CENTER
        linearLayout.addView(
            view,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = ThemeUi.dp(view.context, top) },
        )
    }

    private fun confirm(button: View) {
        val activity = ChannelListParts.activityOf(button.context) ?: return
        val dialog = ConfirmDialog()
        dialog.setTitle("Remove ${app.name}?")
            .setDescription(
                if (app.hasBot) {
                    "Its bot is kicked from the server, and the webhooks it made are deleted. To get it back, it has to be added again."
                } else {
                    "The webhooks it made are deleted too. To get it back, it has to be added again."
                },
            )
            .setIsDangerous(true)
            .setOnOkListener {
                dialog.dismiss()
                button.isEnabled = false
                Utils.threadPool.execute { remove(button) }
            }
            .show(activity.supportFragmentManager, "FixesRemoveIntegration")
    }

    private fun remove(button: View) {
        val problem = try {
            Http.Request.newDiscordRNRequest("/guilds/${app.guildId}/integrations/${app.integrationId}", "DELETE").use { request ->
                val response = request.execute()
                if (response.ok()) null else refusal(response.text(), response.statusCode)
            }
        } catch (e: Throwable) {
            logger.warn("Couldn't remove ${app.name}", e)
            e.message ?: "no connection"
        }
        Utils.mainThread.post {
            if (problem == null) {
                Utils.showToast("Removed ${app.name}")
                // The list loads again when it's back in front.
                if (open) ChannelListParts.activityOf(button.context)?.finish()
            } else {
                Utils.showToast("Couldn't remove ${app.name}: $problem", true)
                button.isEnabled = true
            }
        }
    }

    /** Discord's reason for refusing. */
    private fun refusal(body: String, status: Int): String {
        logger.warn("Removing ${app.name}: HTTP $status $body")
        val message = try {
            JSONObject(body).optString("message")
        } catch (_: Throwable) {
            ""
        }
        return if (message.isEmpty()) "HTTP $status" else message
    }

    private companion object {
        const val ICON_DP = 96
    }
}
