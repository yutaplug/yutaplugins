package com.github.yutaplug.fixes.discovery

import android.net.Uri
import androidx.fragment.app.FragmentActivity
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.fragments.ConfirmDialog
import com.aliucord.fragments.SelectDialog
import com.discord.api.permission.Permission
import com.discord.stores.StoreStream
import com.discord.utilities.uri.UriHandler
import com.github.yutaplug.fixes.CaptchaRequests
import org.json.JSONObject
import java.lang.ref.WeakReference

/**
 * Add App on an app's page, like newer Discord: to your account (its commands then work everywhere) or to a server you
 * manage, whichever the app supports. 126.21's own authorization screen can't pick a server, so the authorization is
 * sent here (`POST /oauth2/authorize`), with Discord's captcha when it asks for one. An app with its own install page
 * opens that page instead.
 */
internal object AppInstall {
    private val logger = Logger("Fixes/ServerDiscovery")

    fun start(activity: FragmentActivity, details: AppDetails) {
        details.customInstallUrl?.let { url ->
            UriHandler.INSTANCE.handle(activity, url, false, false, null)
            return
        }
        val toAccount = details.toAccount
        val toServer = details.toServer
        when {
            toAccount != null && toServer != null -> {
                SelectDialog().apply {
                    title = "Add ${details.app.name}"
                    items = arrayOf(MY_APPS, TO_SERVER)
                    onResultListener = { which ->
                        if (which == 0) confirmAccount(activity, details, toAccount) else pickServer(activity, details, toServer)
                    }
                }.show(activity.supportFragmentManager, "FixesAddAppHow")
            }
            toAccount != null -> confirmAccount(activity, details, toAccount)
            toServer != null -> pickServer(activity, details, toServer)
            else -> Utils.showToast("${details.app.name} can't be added from here")
        }
    }

    /** Whether the page should offer Add App at all. */
    fun canAdd(details: AppDetails) = details.customInstallUrl != null || details.toAccount != null || details.toServer != null

    private fun confirmAccount(activity: FragmentActivity, details: AppDetails, kind: InstallKind) {
        val name = details.app.name
        val dialog = ConfirmDialog()
            .setTitle("Add $name to your apps?")
            .setDescription("Its commands can then be used in every server and DM, and in group DMs.")
        dialog.setOnOkListener {
            dialog.dismiss()
            authorize(activity, details.app.id, kind, null, USER_INSTALL, "Added $name to your apps")
        }
        dialog.show(activity.supportFragmentManager, "FixesAddAppAccount")
    }

    /** The servers where you can add apps: you have Manage Server (or Administrator) there. */
    private fun pickServer(activity: FragmentActivity, details: AppDetails, kind: InstallKind) {
        val permissions = StoreStream.getPermissions().guildPermissions
        val servers = StoreStream.getGuilds().guilds.values
            .filter { guild ->
                val mine = permissions[guild.id] ?: 0L
                mine and Permission.MANAGE_GUILD != 0L || mine and Permission.ADMINISTRATOR != 0L
            }
            .sortedBy { it.name.lowercase() }
        if (servers.isEmpty()) {
            Utils.showToast("You need Manage Server in a server to add apps to it")
            return
        }
        SelectDialog().apply {
            title = "Add ${details.app.name} to a server"
            items = servers.map { it.name }.toTypedArray()
            onResultListener = { which -> confirmServer(activity, details, kind, servers[which].id, servers[which].name) }
        }.show(activity.supportFragmentManager, "FixesAddAppServer")
    }

    private fun confirmServer(activity: FragmentActivity, details: AppDetails, kind: InstallKind, guildId: Long, guildName: String) {
        val name = details.app.name
        val asked = kind.permissions.toLongOrNull() ?: 0L
        var description = "$name can then be used by everyone in $guildName."
        if (kind.scopes.contains("bot")) description += " Its bot joins the server."
        if (asked and Permission.ADMINISTRATOR != 0L) {
            description += "\n\nIt asks for Administrator, which gives it every permission in $guildName."
        }
        val dialog = ConfirmDialog()
            .setTitle("Add $name to $guildName?")
            .setDescription(description)
        dialog.setOnOkListener {
            dialog.dismiss()
            authorize(activity, details.app.id, kind, guildId, SERVER_INSTALL, "Added $name to $guildName")
        }
        dialog.show(activity.supportFragmentManager, "FixesAddAppServerConfirm")
    }

    private fun authorize(activity: FragmentActivity, appId: Long, kind: InstallKind, guildId: Long?, integrationType: Int, done: String) {
        val query = "client_id=$appId&scope=" + Uri.encode(kind.scopes.joinToString(" "))
        val body = JSONObject()
            .put("authorize", true)
            .put("permissions", if (guildId == null) "0" else kind.permissions)
            .put("integration_type", integrationType)
        guildId?.let { body.put("guild_id", it.toString()) }
        val screen = WeakReference(activity)
        CaptchaRequests.send({ screen.get() }, logger, "/oauth2/authorize?$query", "POST", body) { _, error ->
            Utils.showToast(error ?: done)
        }
    }

    private const val MY_APPS = "Add to My Apps"
    private const val TO_SERVER = "Add to Server"
    private const val SERVER_INSTALL = 0
    private const val USER_INSTALL = 1
}
