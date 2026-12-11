package com.github.yutaplug.fixes.discovery

import android.net.Uri
import com.aliucord.Http
import com.aliucord.Logger
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** One of the app directory's categories (Games, Entertainment, ...). */
internal class AppCategory(val id: Int, val name: String)

/** An app in the directory's lists: its card shows the icon, name, short description and first category. */
internal class ListedApp(
    val id: Long,
    val name: String,
    val iconUrl: String?,
    val description: String,
    val category: String?,
)

/** A page of apps, and whether there's another after it. */
internal class AppListPage(val apps: List<ListedApp>, val more: Boolean)

/** How an app can be added: to your account (user install) and to a server, each with what it asks for. */
internal class InstallKind(val scopes: List<String>, val permissions: String)

/** An app's directory page. */
internal class AppDetails(
    val app: ListedApp,
    val verified: Boolean,
    /** The directory's long description, in Markdown; the short one when there's none. */
    val about: String,
    /** Its own page to add it from, instead of Discord's authorization. */
    val customInstallUrl: String?,
    val toAccount: InstallKind?,
    val toServer: InstallKind?,
)

/**
 * The application directory (docs.discord.food, Application Directory): its categories, its search (which with no
 * text and no category is the Featured list) and an app's page. Blocking: call off the main thread.
 */
internal object AppDirectory {
    private val logger = Logger("Fixes/ServerDiscovery")

    const val PAGE_SIZE = 20

    fun categories(): List<AppCategory> {
        val array = JSONArray(get("/application-directory-static/categories?locale=${locale()}"))
        val out = ArrayList<AppCategory>()
        var i = 0
        while (i < array.length()) {
            val item = array.optJSONObject(i++) ?: continue
            val name = item.optString("name")
            if (name.isNotEmpty()) out.add(AppCategory(item.optInt("id"), name))
        }
        return out
    }

    /** Apps matching [query] (all when empty) in [categoryId] (all when null); [page] counts from 1. */
    fun search(query: String, categoryId: Int?, page: Int): AppListPage {
        var route = "/application-directory-static/search?page=$page&page_size=$PAGE_SIZE&locale=${locale()}"
        if (query.isNotEmpty()) route += "&query=" + Uri.encode(query.take(MAX_QUERY))
        if (categoryId != null) route += "&category_id=$categoryId"
        val json = JSONObject(get(route))
        val results = json.optJSONArray("results")
        val apps = ArrayList<ListedApp>()
        var i = 0
        while (results != null && i < results.length()) {
            val result = results.optJSONObject(i++) ?: continue
            if (result.optInt("type") != APPLICATION) continue
            listed(result.optJSONObject("data"))?.let { apps.add(it) }
        }
        // Discord stops at page 1000.
        val pages = Math.min(json.optInt("num_pages", page), MAX_PAGE)
        return AppListPage(apps, apps.isNotEmpty() && page < pages)
    }

    fun details(id: Long): AppDetails {
        val json = JSONObject(get("/application-directory-static/applications/$id?locale=${locale()}"))
        val app = listed(json) ?: throw IllegalStateException("Discord sent no app")
        val entry = json.optJSONObject("directory_entry")
        val about = entry?.let { text(it, "detailed_description") }.orEmpty().ifEmpty { app.description }
        val config = json.optJSONObject("integration_types_config")
        return AppDetails(
            app,
            json.optBoolean("is_verified"),
            about,
            text(json, "custom_install_url").takeIf { it.isNotEmpty() },
            installOf(config?.optJSONObject(USER_INSTALL)),
            installOf(config?.optJSONObject(SERVER_INSTALL)) ?: if (config == null) installOf(json) else null,
        )
    }

    /** The OAuth2 install parameters in [holder] (an integration type's config, or the app's own `install_params`). */
    private fun installOf(holder: JSONObject?): InstallKind? {
        val params = holder?.optJSONObject("oauth2_install_params") ?: holder?.optJSONObject("install_params") ?: return null
        val scopes = ArrayList<String>()
        val array = params.optJSONArray("scopes") ?: return null
        var i = 0
        while (i < array.length()) array.optString(i++).takeIf { it.isNotEmpty() }?.let { scopes.add(it) }
        if (scopes.isEmpty()) return null
        return InstallKind(scopes, params.optString("permissions", "0").ifEmpty { "0" })
    }

    private fun listed(app: JSONObject?): ListedApp? {
        app ?: return null
        val id = app.optString("id").toLongOrNull() ?: return null
        val entry = app.optJSONObject("directory_entry")
        val description = entry?.let { text(it, "short_description") }.orEmpty().ifEmpty { text(app, "description") }
        val category = app.optJSONArray("categories")?.optJSONObject(0)?.optString("name")?.takeIf { it.isNotEmpty() }
        return ListedApp(id, app.optString("name", "App"), iconOf(id, app), description, category)
    }

    /** The app's icon, or its bot's avatar when it has none. */
    private fun iconOf(id: Long, app: JSONObject): String? {
        text(app, "icon").takeIf { it.isNotEmpty() }?.let { return "$CDN/app-icons/$id/$it.png?size=$ICON_SIZE" }
        val bot = app.optJSONObject("bot") ?: return null
        val avatar = text(bot, "avatar").takeIf { it.isNotEmpty() } ?: return null
        return "$CDN/avatars/${bot.optString("id")}/$avatar.png?size=$ICON_SIZE"
    }

    private fun text(json: JSONObject, key: String): String = if (json.isNull(key)) "" else json.optString(key)

    private fun locale(): String = Locale.getDefault().toLanguageTag()

    private fun get(route: String): String =
        Http.Request.newDiscordRNRequest(route, "GET").use { request ->
            request.setRequestTimeout(TIMEOUT_MS)
            val response = request.execute()
            val body = response.text()
            if (!response.ok()) {
                logger.warn("GET $route: HTTP ${response.statusCode} $body")
                throw IllegalStateException("Discord answered ${response.statusCode}")
            }
            body
        }

    private const val CDN = "https://cdn.discordapp.com"
    private const val ICON_SIZE = 160
    private const val APPLICATION = 1
    private const val SERVER_INSTALL = "0"
    private const val USER_INSTALL = "1"
    private const val MAX_QUERY = 100
    private const val MAX_PAGE = 1000
    private const val TIMEOUT_MS = 20_000
}
