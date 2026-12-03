package com.github.yutaplug.fixes.pluginbrowser

import com.aliucord.Http
import org.json.JSONArray
import org.json.JSONObject

/** One plugin listed in Aliucord's plugin repository. */
internal class RepoPlugin(
    val name: String,
    val description: String,
    val version: String,
    /** Who made it, as the listing names them (some still with an old `#1234` tag). */
    val developers: List<Developer>,
    /** Where its zip is downloaded from. */
    val zipUrl: String,
    /** Its GitHub repository. */
    val sourceUrl: String,
    val changelog: String,
) {
    class Developer(val id: Long, val name: String) {
        /** The name without an old Discord tag, for grouping and showing. */
        val shownName: String = name.substringBefore('#').trim().let { if (it.isEmpty()) name else it }
    }

    /** `owner/repo`, from [sourceUrl]. */
    val repository: String = sourceUrl.removePrefix("https://github.com/").removeSuffix("/")

    /** Lowercase text searched by the browser's search box. */
    val searchText: String = buildString {
        append(name).append('\n').append(description).append('\n').append(repository)
        for (developer in developers) append('\n').append(developer.name)
    }.lowercase()
}

/**
 * Aliucord's plugin repository (github.com/Aliucord/plugins-repo): its CI reads every listed repository's `builds`
 * branch and publishes all their plugins' manifests as one list, `manifest.json` on its own `builds` branch.
 * Loaded once per app run, or again when asked.
 */
internal object RepoCatalog {
    private const val LIST_URL = "https://raw.githubusercontent.com/Aliucord/plugins-repo/builds/manifest.json"

    @Volatile var loaded: List<RepoPlugin>? = null
        private set

    /** Downloads and reads the list. Blocking; throws when it can't be loaded. */
    fun fetch(): List<RepoPlugin> {
        val entries = JSONArray(Http.simpleGet(LIST_URL))
        val plugins = ArrayList<RepoPlugin>(entries.length())
        val seen = HashSet<String>()
        var i = 0
        while (i < entries.length()) {
            val entry = entries.optJSONObject(i++) ?: continue
            val plugin = read(entry) ?: continue
            // Aliucord loads plugins by name, so only the first listing of a name can be installed side by side.
            if (seen.add(plugin.name.lowercase())) plugins.add(plugin)
        }
        loaded = plugins
        return plugins
    }

    private fun read(entry: JSONObject): RepoPlugin? {
        val name = text(entry, "name")
        val zipUrl = text(entry, "url")
        if (name.isEmpty() || zipUrl.isEmpty()) return null
        val developers = ArrayList<RepoPlugin.Developer>()
        val authors = entry.optJSONArray("authors")
        if (authors != null) {
            val names = HashSet<String>()
            var i = 0
            while (i < authors.length()) {
                val author = authors.optJSONObject(i++) ?: continue
                val authorName = text(author, "name")
                // Some manifests list the same person twice.
                if (authorName.isNotEmpty() && names.add(authorName)) {
                    developers.add(RepoPlugin.Developer(author.optLong("id"), authorName))
                }
            }
        }
        return RepoPlugin(
            name,
            text(entry, "description"),
            text(entry, "version"),
            developers,
            zipUrl,
            text(entry, "repoUrl"),
            text(entry, "changelog"),
        )
    }

    private fun text(item: JSONObject, key: String): String = if (item.isNull(key)) "" else item.optString(key).trim()
}
