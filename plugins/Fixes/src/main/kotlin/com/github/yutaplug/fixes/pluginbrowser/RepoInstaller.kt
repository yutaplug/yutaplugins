package com.github.yutaplug.fixes.pluginbrowser

import com.aliucord.Constants
import com.aliucord.Http
import com.aliucord.Logger
import com.aliucord.PluginManager
import com.aliucord.Utils
import com.aliucord.entities.Plugin
import java.io.File

/**
 * Installs, updates and removes plugins from the repository the way Aliucord's own downloader does: the zip goes in
 * Aliucord's plugins folder under the plugin's name, and is loaded and started at once, without a restart.
 */
internal object RepoInstaller {
    private val logger = Logger("Fixes/PluginBrowser")

    /** The plugin named [name] as Aliucord has it loaded, unless it's one of Aliucord's built-in ones. */
    fun loaded(name: String): Plugin? = PluginManager.plugins[name]?.takeIf { !isCore(it) }

    fun isBuiltIn(name: String): Boolean = PluginManager.plugins[name]?.let { isCore(it) } ?: false

    /** Aliucord's built-in plugins extend its `CorePlugin`, which plugins can't name (it's internal). */
    private fun isCore(plugin: Plugin): Boolean {
        var type: Class<*>? = plugin.javaClass
        while (type != null) {
            if (type.name == "com.aliucord.entities.CorePlugin") return true
            type = type.superclass
        }
        return false
    }

    /** The plugin's zip, where Aliucord loads it from. */
    private fun zipOf(name: String): File = File(Constants.PLUGINS_PATH, "${loaded(name)?.__filename ?: name}.zip")

    fun isInstalled(name: String): Boolean = loaded(name) != null || zipOf(name).exists()

    /** The installed version, or null when it isn't installed or loaded (e.g. in safe mode). */
    fun installedVersion(name: String): String? = loaded(name)?.manifest?.version

    /**
     * Downloads [plugin] and loads it in place of the version installed, if any. [done] runs on the main thread with
     * whether it worked.
     */
    fun install(plugin: RepoPlugin, done: (Boolean) -> Unit) = installZip(plugin.name, plugin.zipUrl, done)

    /**
     * Downloads the plugin zip at [url] as `[name].zip` and loads it in place of the version installed, if any. [done]
     * runs on the main thread with whether it worked. [name] must be a plain file name (no path).
     */
    fun installZip(name: String, url: String, done: (Boolean) -> Unit) {
        if (isBuiltIn(name)) {
            Utils.showToast("$name is built into Aliucord")
            done(false)
            return
        }
        Utils.threadPool.execute {
            val folder = File(Constants.PLUGINS_PATH)
            val target = File(folder, "$name.zip")
            // Downloaded beside it first, so a failed download leaves the installed version alone.
            val download = File(folder, "$name.zip.download")
            val ok = try {
                if (!folder.exists()) folder.mkdirs()
                Http.simpleDownload(url, download)
                if (target.exists() && !target.delete()) throw IllegalStateException("couldn't replace the old zip")
                if (!download.renameTo(target)) throw IllegalStateException("couldn't move the download into place")
                true
            } catch (e: Throwable) {
                logger.error("Couldn't download $name", e)
                download.delete()
                false
            }
            Utils.mainThread.post {
                if (!ok) {
                    Utils.showToast("Couldn't download $name")
                    done(false)
                    return@post
                }
                done(load(name, target))
            }
        }
    }

    /**
     * The plugin loaded from `[fileName].zip`: Aliucord names a plugin by its manifest, which can differ from its
     * zip's name (a renamed attachment, say).
     */
    private fun loadedFromFile(fileName: String): Plugin? =
        loaded(fileName) ?: PluginManager.plugins.values.firstOrNull { it.__filename == fileName && !isCore(it) }

    /** Loads the zip just installed, replacing the running copy. Main thread. */
    private fun load(fileName: String, zip: File): Boolean {
        val old = loadedFromFile(fileName)
        val wasLoaded = old != null
        if (PluginManager.isSafeModeEnabled()) {
            Utils.showToast("$fileName installed. It will load when safe mode is off")
            return true
        }
        return try {
            if (old != null) {
                val oldName = old.manifest.name ?: fileName
                PluginManager.stopPlugin(oldName)
                PluginManager.unloadPlugin(oldName)
            }
            PluginManager.loadPlugin(Utils.appContext, zip)
            val plugin = loadedFromFile(fileName)
            if (plugin == null) {
                Utils.showToast("$fileName was downloaded but couldn't be loaded. See Plugin Errors in Plugins")
                return false
            }
            val name = plugin.manifest.name ?: fileName
            if (PluginManager.isPluginEnabled(name)) PluginManager.startPlugin(name) else PluginManager.enablePlugin(name)
            Utils.showToast("$name ${if (wasLoaded) "updated" else "installed"}")
            if (plugin.requiresRestart()) Utils.promptRestart()
            true
        } catch (e: Throwable) {
            logger.error("Couldn't load $fileName", e)
            Utils.showToast("Couldn't load $fileName")
            false
        }
    }

    /** Stops [name] and deletes its zip. Main thread. */
    fun uninstall(name: String): Boolean {
        val plugin = loaded(name)
        val zip = zipOf(name)
        if (zip.exists() && !zip.delete()) {
            Utils.showToast("Couldn't delete $name")
            return false
        }
        if (plugin != null) {
            try {
                PluginManager.stopPlugin(name)
                PluginManager.unloadPlugin(name)
            } catch (e: Throwable) {
                logger.error("Couldn't stop $name", e)
            }
        }
        Utils.showToast("$name uninstalled")
        if (plugin?.requiresRestart() == true) Utils.promptRestart()
        return true
    }

    /** Whether [available] is a newer version than [installed] (numbers compared part by part). */
    fun isNewer(available: String, installed: String): Boolean {
        val a = parts(available)
        val b = parts(installed)
        var i = 0
        while (i < a.size || i < b.size) {
            val x = if (i < a.size) a[i] else 0
            val y = if (i < b.size) b[i] else 0
            if (x != y) return x > y
            i++
        }
        return false
    }

    private fun parts(version: String): List<Int> {
        val parts = ArrayList<Int>()
        for (part in version.split('.')) {
            var digits = 0
            var value = 0
            while (digits < part.length && part[digits] >= '0' && part[digits] <= '9' && digits < 9) {
                value = value * 10 + (part[digits] - '0')
                digits++
            }
            parts.add(value)
        }
        return parts
    }
}
