package com.github.yutaplug.fixes

import com.aliucord.Constants
import com.aliucord.Logger
import com.aliucord.PluginManager
import java.io.File
import java.util.Locale

/** Finds and disables (or uninstalls) the standalone plugins that are now part of Fixes. */
internal object LegacyPlugins {
    /**
     * Returns the legacy plugin names (from [names]) that are loaded and enabled, as plugin-manager names. A disabled
     * plugin (or a zip that failed to load) doesn't run, so it doesn't get in the way of the fix replacing it.
     */
    fun enabled(names: Collection<String>): Set<String> {
        val wanted = names.associateBy { it.lowercase(Locale.ROOT) }
        val found = LinkedHashSet<String>()
        for (name in PluginManager.plugins.keys.toList()) {
            val legacy = wanted[name.lowercase(Locale.ROOT)] ?: continue
            if (PluginManager.isPluginEnabled(name)) found.add(legacy)
        }
        return found
    }

    /** The legacy plugin names (from [names]) that are installed, enabled or not. */
    fun installed(names: Collection<String>): List<String> {
        val wanted = names.associateBy { it.lowercase(Locale.ROOT) }
        val found = ArrayList<String>()
        for (name in PluginManager.plugins.keys.toList()) {
            wanted[name.lowercase(Locale.ROOT)]?.let { if (it !in found) found.add(it) }
        }
        return found
    }

    /** Stops and disables each legacy plugin (it stays installed). Returns the names that were disabled. */
    fun disable(names: Collection<String>, logger: Logger): List<String> {
        val disabled = ArrayList<String>()
        val loadedNames = PluginManager.plugins.keys.toList()
        for (name in names) {
            val loadedName = loadedNames.firstOrNull { it.equals(name, ignoreCase = true) } ?: continue
            try {
                PluginManager.disablePlugin(loadedName)
                if (PluginManager.isPluginEnabled(loadedName)) {
                    logger.warn("Could not disable the $name plugin")
                } else {
                    disabled.add(name)
                }
            } catch (error: Throwable) {
                logger.error("Could not disable $name", error)
            }
        }
        return disabled
    }

    /** Stops, unloads and deletes each legacy plugin's zip. Returns the names that were uninstalled. */
    fun uninstall(names: Collection<String>, logger: Logger): List<String> {
        val uninstalled = ArrayList<String>()
        val loadedNames = PluginManager.plugins.keys.toList()
        val dir = File(Constants.PLUGINS_PATH)
        for (name in names) {
            val loadedName = loadedNames.firstOrNull { it.equals(name, ignoreCase = true) } ?: continue
            try {
                val zipName = PluginManager.plugins[loadedName]?.__filename
                if (PluginManager.isPluginEnabled(loadedName)) PluginManager.stopPlugin(loadedName)
                PluginManager.unloadPlugin(loadedName)
                // Its own file name, and the plugin's name in case the zip was renamed by hand.
                val zips = dir.listFiles()?.filter { file ->
                    file.name.equals("$zipName.zip", ignoreCase = true) || file.name.equals("$name.zip", ignoreCase = true)
                }.orEmpty()
                if (zips.isNotEmpty() && zips.all { it.delete() }) {
                    uninstalled.add(name)
                } else {
                    logger.warn("Could not delete the $name plugin file")
                }
            } catch (error: Throwable) {
                logger.error("Could not uninstall $name", error)
            }
        }
        return uninstalled
    }
}
