package com.github.yutaplug.fixes

import com.aliucord.Logger
import com.aliucord.PluginManager
import java.util.Locale

/** Finds and disables the standalone plugins that are now part of Fixes. */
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
}
