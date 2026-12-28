package com.github.yutaplug.fixes.serversettings

import android.view.View
import android.view.ViewGroup
import android.widget.RelativeLayout
import com.aliucord.Http
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.patcher.InsteadHook
import com.aliucord.utils.GsonUtils
import com.aliucord.utils.GsonUtils.fromJson
import com.discord.models.domain.ModelGuildIntegration
import com.discord.utilities.images.MGImages
import com.discord.utilities.rest.RestAPI
import com.discord.widgets.servers.WidgetServerSettingsIntegrations
import com.discord.widgets.servers.WidgetServerSettingsIntegrationsListItem
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.FixPatcher
import com.github.yutaplug.fixes.RoundPicture
import com.github.yutaplug.fixes.ThemeUi
import org.json.JSONArray
import org.json.JSONObject
import rx.Observable
import java.util.concurrent.Callable

/** A bot or app added to a server. */
internal class ServerApp(
    val guildId: Long,
    val integrationId: Long,
    /** 0 when Discord didn't say. */
    val applicationId: Long,
    val name: String,
    val iconUrl: String,
    val description: String,
    /** The username of whoever added it, which old integrations don't have. */
    val addedBy: String?,
    val hasBot: Boolean,
)

/**
 * Bots and apps on a server's Integrations page. Discord 126.21 loads them but only lists Twitch and YouTube, so a
 * server with only bots said "No Integrations". Here they get rows of their own, on Discord's row layout, which open
 * [ServerAppPage]. The integrations are loaded here, since Discord's class has no place for an app's icon and
 * description.
 */
internal class ServerIntegrations(private val patcher: FixPatcher, private val logger: Logger) {
    /** The apps of the server loaded last (Discord sends 50 at most), by integration id. */
    @Volatile private var apps: Map<Long, ServerApp> = emptyMap()

    fun start() {
        patcher.patch(
            RestAPI::class.java.getDeclaredMethod("getGuildIntegrations", java.lang.Long.TYPE),
            InsteadHook { call ->
                val guildId = call.args[0] as Long
                Observable.D(Callable { load(guildId) })
            },
        )

        // Makes the page's list out of the loaded integrations, leaving out all but Twitch and YouTube. Null while
        // they're loading, or without the permission to see them.
        val any = Any::class.java
        patcher.patch(
            Class.forName("com.discord.widgets.servers.WidgetServerSettingsIntegrations\$Model\$Companion\$get\$1")
                .getDeclaredMethod("call", any, any, any, any, any),
            Hook { call ->
                val model = call.result as? WidgetServerSettingsIntegrations.Model ?: return@Hook
                val loaded = call.args[0] as? Map<*, *> ?: return@Hook
                val items = ArrayList(model.integrations)
                for (integration in loaded.values) {
                    if (integration is ModelGuildIntegration && integration.type == TYPE_APP) {
                        items.add(WidgetServerSettingsIntegrations.Model.IntegrationItem(integration, model.guildId))
                    }
                }
                if (items.size != model.integrations.size) {
                    call.result = WidgetServerSettingsIntegrations.Model(model.guildId, model.guildName, items)
                }
            },
        )

        patcher.patch(
            WidgetServerSettingsIntegrationsListItem::class.java.getDeclaredMethod(
                "onConfigure",
                Integer.TYPE,
                WidgetServerSettingsIntegrations.Model.IntegrationItem::class.java,
            ),
            Hook { call ->
                try {
                    val row = call.thisObject as WidgetServerSettingsIntegrationsListItem
                    val item = call.args[1] as WidgetServerSettingsIntegrations.Model.IntegrationItem
                    if (item.integration.type == TYPE_APP) showApp(row, item) else showAccount(row)
                } catch (e: Throwable) {
                    logger.error("Couldn't show an integration", e)
                }
            },
        )
    }

    fun stop() {
        apps = emptyMap()
    }

    /** Runs on Discord's network thread. */
    private fun load(guildId: Long): List<ModelGuildIntegration> {
        try {
            val text = Http.Request.newDiscordRNRequest("/guilds/$guildId/integrations").execute().use { response ->
                response.assertOk()
                response.text()
            }
            val all = JSONArray(text)
            // The Twitch Partners integration has a text for its id, which Discord's class can't hold.
            val readable = JSONArray()
            val found = HashMap<Long, ServerApp>()
            var i = 0
            while (i < all.length()) {
                val json = all.optJSONObject(i++) ?: continue
                val id = json.optString("id").toLongOrNull() ?: continue
                readable.put(json)
                if (json.optString("type") == TYPE_APP) found[id] = app(guildId, id, json)
            }
            apps = found
            return GsonUtils.gsonRestApi.fromJson(readable.toString(), Array<ModelGuildIntegration>::class.java).toList()
        } catch (e: Throwable) {
            logger.warn("Could not load the integrations of $guildId", e)
            // Discord shows nothing itself when this request fails.
            Utils.mainThread.post { Utils.showToast("Could not load the integrations.") }
            throw e
        }
    }

    private fun app(guildId: Long, integrationId: Long, json: JSONObject): ServerApp {
        val application = json.optJSONObject("application")
        val bot = application?.optJSONObject("bot")
        return ServerApp(
            guildId,
            integrationId,
            text(application, "id")?.toLongOrNull() ?: 0L,
            text(application, "name") ?: text(json, "name") ?: "Unknown app",
            iconUrl(application, bot) ?: "$CDN/embed/avatars/${(integrationId shr 22) % DEFAULT_AVATARS}.png",
            text(application, "description").orEmpty(),
            text(json.optJSONObject("user"), "username"),
            bot != null,
        )
    }

    /** The app's icon, or its bot's avatar when it has none. */
    private fun iconUrl(application: JSONObject?, bot: JSONObject?): String? {
        val icon = text(application, "icon")
        if (icon != null) return "$CDN/app-icons/${text(application, "id")}/$icon.png?size=$ICON_PIXELS"
        val avatar = text(bot, "avatar") ?: return null
        return "$CDN/avatars/${text(bot, "id")}/$avatar.png?size=$ICON_PIXELS"
    }

    /** A text field, or null when it's missing, null or empty. */
    private fun text(json: JSONObject?, key: String): String? =
        if (json == null || json.isNull(key)) null else json.optString(key).takeIf { it.isNotEmpty() }

    private fun showApp(row: WidgetServerSettingsIntegrationsListItem, item: WidgetServerSettingsIntegrations.Model.IntegrationItem) {
        val views = WidgetServerSettingsIntegrationsListItem.`access$getBinding$p`(row)
        val app = apps[item.integration.id]
        val addedBy = app?.addedBy ?: item.integration.user?.username
        views.f.text = app?.name ?: item.integration.name
        views.e.text = if (addedBy == null) "" else "Added by $addedBy"
        views.e.visibility = if (addedBy == null) View.GONE else View.VISIBLE
        // Only accounts sync, and only theirs can be turned off.
        views.h.visibility = View.GONE
        views.c.visibility = View.GONE

        // Discord's icon view can't load pictures from the web: it keeps the space, and one that can sits on it.
        val header = views.b
        val icon = header.findViewWithTag<SimpleDraweeView>(ICON_TAG) ?: addIcon(header, views.d.id)
        resize(views.d, icon.layoutParams.width)
        views.d.visibility = View.INVISIBLE
        icon.visibility = View.VISIBLE
        MGImages.setImage(icon, app?.iconUrl)
        header.setOnClickListener(
            if (app == null) null else View.OnClickListener { Utils.openPageWithProxy(it.context, ServerAppPage(app)) },
        )
    }

    /** A Twitch or YouTube row, as Discord made it: puts back what [showApp] changed if the row was an app's before. */
    private fun showAccount(row: WidgetServerSettingsIntegrationsListItem) {
        val views = WidgetServerSettingsIntegrationsListItem.`access$getBinding$p`(row)
        val icon = views.b.findViewWithTag<View>(ICON_TAG) ?: return
        icon.visibility = View.GONE
        resize(views.d, ViewGroup.LayoutParams.WRAP_CONTENT)
        views.d.visibility = View.VISIBLE
        views.e.visibility = View.VISIBLE
        views.h.visibility = View.VISIBLE
    }

    private fun addIcon(header: RelativeLayout, over: Int): SimpleDraweeView {
        val context = header.context
        val icon = SimpleDraweeView(context)
        icon.tag = ICON_TAG
        RoundPicture.apply(icon)
        val size = ThemeUi.dp(context, ICON_DP)
        val params = RelativeLayout.LayoutParams(size, size)
        params.addRule(RelativeLayout.ALIGN_START, over)
        params.addRule(RelativeLayout.ALIGN_TOP, over)
        header.addView(icon, params)
        return icon
    }

    private fun resize(view: View, size: Int) {
        val params = view.layoutParams
        if (params.width == size && params.height == size) return
        params.width = size
        params.height = size
        view.layoutParams = params
    }

    private companion object {
        /** The integration type of bots and apps. */
        const val TYPE_APP = "discord"
        const val CDN = "https://cdn.discordapp.com"
        const val ICON_PIXELS = 256
        const val ICON_DP = 40
        const val DEFAULT_AVATARS = 6
        const val ICON_TAG = "FixesServerAppIcon"
    }
}
