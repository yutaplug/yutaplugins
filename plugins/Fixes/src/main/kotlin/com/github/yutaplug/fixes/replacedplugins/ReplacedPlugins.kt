package com.github.yutaplug.fixes.replacedplugins

import com.aliucord.Logger
import com.aliucord.PluginManager
import com.aliucord.Utils
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.Fixes
import com.github.yutaplug.fixes.pluginbrowser.RepoInstaller
import java.util.Locale

/**
 * The way back from Fixes to the plugins it replaces: turns one on again (downloading it when it's gone) and the options
 * that replace it off, since the two never run together. Used on the main thread only.
 */
internal class ReplacedPlugins(private val plugin: Fixes) {
    /** A plugin, and the options replacing it. */
    class Entry(val name: String, val fixes: List<Fix>) {
        val key: String = name.lowercase(Locale.ROOT)
    }

    private val logger = Logger("Fixes/ReplacedPlugins")

    /** The options turned off for each plugin (by [Entry.key]) since the app started, to turn on again with it off. */
    private val turnedOff = HashMap<String, List<Fix>>()

    /** Whether plugins are being downloaded: one round at a time. */
    var busy = false
        private set

    /** Every plugin Fixes replaces, by name. */
    fun all(): List<Entry> {
        val names = LinkedHashMap<String, String>()
        val fixes = HashMap<String, ArrayList<Fix>>()
        for (fix in plugin.fixes) {
            if (fix.secret) continue
            for (name in fix.replacedPlugins.distinct()) {
                val key = name.lowercase(Locale.ROOT)
                if (key !in names) names[key] = name
                fixes.getOrPut(key) { ArrayList() }.add(fix)
            }
        }
        return names.map { (key, name) -> Entry(name, fixes[key].orEmpty()) }
            .filter { entry -> loadedName(entry)?.let { RepoInstaller.isBuiltIn(it) } != true }
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    }

    /** The name Aliucord has the plugin loaded under, or null when it isn't installed. */
    private fun loadedName(entry: Entry): String? =
        ArrayList(PluginManager.plugins.keys).firstOrNull { it.equals(entry.name, ignoreCase = true) }

    fun isInstalled(entry: Entry): Boolean = loadedName(entry) != null

    fun isOn(entry: Entry): Boolean = loadedName(entry)?.let { PluginManager.isPluginEnabled(it) } ?: false

    /** The options that are on and would be turned off for [entries]. */
    fun optionsInTheWay(entries: List<Entry>): List<Fix> =
        entries.flatMap { it.fixes }.distinct().filter { it.disabledReason == null && plugin.isFixEnabled(it) }

    /**
     * Turns [entries] on in place of their options: installed ones at once, then the others are downloaded one after
     * another. [done] gets the ones that are on, and runs right away when there's nothing to download.
     */
    fun turnOn(entries: List<Entry>, done: (List<Entry>) -> Unit) {
        if (busy) return
        busy = true
        val off = plugin.turnOffTogether(optionsInTheWay(entries))
        for (entry in entries) {
            val own = entry.fixes.filter { it in off }
            if (own.isNotEmpty()) turnedOff[entry.key] = own
        }
        // The settings would suggest the options right back.
        plugin.dismissSuggestions(entries.map { it.name })
        val missing = ArrayList<Entry>()
        var restart = false
        for (entry in entries) {
            val name = loadedName(entry)
            if (name == null) {
                missing.add(entry)
                continue
            }
            try {
                PluginManager.enablePlugin(name)
                if (PluginManager.plugins[name]?.requiresRestart() == true) restart = true
            } catch (error: Throwable) {
                logger.error("Could not turn on $name", error)
            }
        }
        if (restart) Utils.promptRestart()
        download(missing, 0) {
            busy = false
            // The options of plugins that couldn't be brought back take over again.
            val (on, failed) = entries.partition { isOn(it) }
            for (entry in failed) turnOptionsBackOn(entry)
            plugin.forgetUninstalled(on.map { it.name })
            done(on)
        }
    }

    private fun download(entries: List<Entry>, index: Int, done: () -> Unit) {
        if (index >= entries.size) {
            done()
            return
        }
        val entry = entries[index]
        val next = { download(entries, index + 1, done) }
        Utils.threadPool.execute {
            var offline = false
            val zip = try {
                OldPluginZips.find(entry.name)
            } catch (error: Throwable) {
                logger.error("Could not look up ${entry.name}", error)
                offline = true
                null
            }
            Utils.mainThread.post {
                if (zip != null) {
                    // Says itself how it went.
                    RepoInstaller.installZip(zip.name, zip.url) { next() }
                } else {
                    Utils.showToast(
                        if (offline) {
                            "Couldn't load the plugin repository to download ${entry.name}"
                        } else {
                            "${entry.name} can't be downloaded anymore: it's not in the plugin repository"
                        },
                        true,
                    )
                    next()
                }
            }
        }
    }

    /** Turns [entry] off, and the options that were turned off for it on again. Returns those options. */
    fun turnOff(entry: Entry): List<Fix> {
        val name = loadedName(entry) ?: return emptyList()
        try {
            PluginManager.disablePlugin(name)
            if (PluginManager.plugins[name]?.requiresRestart() == true) Utils.promptRestart()
        } catch (error: Throwable) {
            logger.error("Could not turn off $name", error)
        }
        return if (isOn(entry)) emptyList() else turnOptionsBackOn(entry)
    }

    private fun turnOptionsBackOn(entry: Entry): List<Fix> {
        // An option can replace several plugins: it stays off while another of them is on.
        val back = turnedOff.remove(entry.key).orEmpty()
            .filter { !plugin.isFixEnabled(it) && plugin.enabledReplaced(it).isEmpty() }
        for (fix in back) plugin.setFixEnabled(fix, true)
        return back
    }
}
