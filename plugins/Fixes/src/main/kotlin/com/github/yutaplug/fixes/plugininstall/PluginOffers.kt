package com.github.yutaplug.fixes.plugininstall

import com.discord.api.message.attachment.MessageAttachment
import java.util.regex.Pattern

/**
 * A plugin a message offers: a zip linked in its text or attached to it. [name] is the zip's name without `.zip`,
 * which is also the file it's installed as; [download] is where it's fetched from; [source] says where it comes from
 * ("user/repo"), or is null for an attachment.
 */
internal class PluginOffer(val name: String, val download: String, val source: String?)

internal object PluginOffers {
    /** At most this many cards under one message, so a long list of links doesn't fill the chat. */
    private const val MOST_PER_MESSAGE = 5

    /**
     * Plugin zips on GitHub, in the forms people post them:
     * - `https://github.com/{user}/{repo}/raw|blob/[refs/heads/]{branch}/{path/}{Name}.zip`
     * - `https://raw.githubusercontent.com/{user}/{repo}/[refs/heads/]{branch}/{path/}{Name}.zip`
     * - `https://github.com/{user}/{repo}/releases/download/{tag}/{Name}.zip`
     * - `https://cdn.jsdelivr.net/gh/{user}/{repo}@{ref}/{path/}{Name}.zip`
     * Group 1 is the user, 2 the repo, 3 the plugin's name.
     */
    private val githubZip = Pattern.compile(
        "https?://(?:www\\.)?(?:github\\.com/([\\w.\\-]+)/([\\w.\\-]+)/(?:raw|blob|releases/download)/" +
            "|raw\\.githubusercontent\\.com/([\\w.\\-]+)/([\\w.\\-]+)/" +
            "|cdn\\.jsdelivr\\.net/gh/([\\w.\\-]+)/([\\w.\\-]+)@)" +
            "((?:[\\w.\\-%]+/)*)([\\w\\-]+)\\.zip(?![\\w.\\-/])",
    )

    /** A plain plugin name: what Aliucord's plugins are called, and safe as a file name. */
    private val plainName = Pattern.compile("[A-Za-z0-9_\\-]{1,64}")

    /** The plugins linked in [text], each once. */
    fun inText(text: String?): List<PluginOffer> {
        if (text == null || !text.contains(".zip")) return emptyList()
        val found = LinkedHashMap<String, PluginOffer>()
        val matcher = githubZip.matcher(text)
        while (matcher.find() && found.size < MOST_PER_MESSAGE) {
            val user = matcher.group(1) ?: matcher.group(3) ?: matcher.group(5) ?: continue
            val repo = matcher.group(2) ?: matcher.group(4) ?: matcher.group(6) ?: continue
            val name = matcher.group(8) ?: continue
            if (!isPluginName(name)) continue
            val link = matcher.group(0) ?: continue
            if (found.containsKey(link)) continue
            found[link] = PluginOffer(name, downloadOf(link), "$user/$repo")
        }
        return ArrayList(found.values)
    }

    /** The plugin [file] is, if it's a zip with a plugin's name. */
    fun ofAttachment(file: MessageAttachment): PluginOffer? {
        val fileName = file.a() ?: return null
        val url = file.f() ?: return null
        if (!fileName.endsWith(".zip", ignoreCase = true) || fileName.startsWith(MessageAttachment.SPOILER_PREFIX)) return null
        val name = fileName.substring(0, fileName.length - 4)
        return if (isPluginName(name)) PluginOffer(name, url, null) else null
    }

    /** Aliucord itself is shipped as a zip too, and must never be installed as a plugin. */
    private fun isPluginName(name: String): Boolean =
        plainName.matcher(name).matches() && !name.equals("Aliucord", ignoreCase = true)

    /**
     * Where to download a linked zip. A `blob` page is GitHub's viewer, not the file, so it's turned into the raw
     * file; GitHub serves raw files with only a few minutes of caching, unlike jsDelivr's hours, so a link to a
     * `builds` branch gets the plugin's latest build.
     */
    private fun downloadOf(link: String): String {
        val https = if (link.startsWith("http://")) "https://" + link.substring(7) else link
        val blob = Pattern.compile("^https://(?:www\\.)?github\\.com/([^/]+)/([^/]+)/(?:raw|blob)/(.+)$").matcher(https)
        return if (blob.matches()) {
            "https://raw.githubusercontent.com/${blob.group(1)}/${blob.group(2)}/${blob.group(3)}"
        } else {
            https
        }
    }
}
