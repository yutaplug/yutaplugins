package com.github.yutaplug.bettermessagelogger

import android.content.Context
import com.aliucord.Constants
import com.aliucord.Utils
import org.json.JSONObject
import java.io.File

/**
 * A second copy of the plugin's settings. Aliucord writes the whole settings file again on every change, so when the
 * app is closed in the middle of that, the file is left cut off. Aliucord then starts with empty settings, and every
 * blocked place is logged again. [restore] puts the copy back before anything reads the settings.
 */
internal class SettingsBackup(context: Context, private val reportError: (String, Throwable) -> Unit) {
    private val settingsFile = File(Constants.SETTINGS_PATH, "BetterMessageLogger.json")
    private val copy = File(context.filesDir, "BetterMessageLogger-settings.json")

    /** True when a damaged settings file was replaced. A missing one is left missing: that's a reset. */
    fun restore(): Boolean = try {
        if (settingsFile.exists() && read(settingsFile) == null) {
            val saved = read(copy)
            if (saved != null) settingsFile.writeText(saved)
            saved != null
        } else {
            false
        }
    } catch (error: Exception) {
        reportError("restore the settings", error)
        false
    }

    /** Copies the current settings, off the calling thread. */
    fun saveLater() = Utils.threadPool.execute {
        try {
            save()
        } catch (error: Exception) {
            reportError("back up the settings", error)
        }
    }

    @Synchronized
    private fun save() {
        // Null while the file is being written; the previous copy is better than half of this one.
        val current = read(settingsFile) ?: return
        val fresh = File(copy.path + ".new")
        fresh.writeText(current)
        if (!fresh.renameTo(copy)) fresh.delete()
    }

    /** The file's text, or null when it isn't a whole settings file. */
    private fun read(file: File): String? {
        if (!file.exists()) return null
        val text = file.readText()
        return try {
            JSONObject(text)
            text
        } catch (_: Exception) {
            null
        }
    }
}
