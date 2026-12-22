package com.github.yutaplug.fixes.logs

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.FileProvider
import com.aliucord.Constants
import com.aliucord.PluginManager
import com.github.yutaplug.fixes.Fixes
import com.github.yutaplug.fixes.screenrefresh.RefreshLog
import com.github.yutaplug.fixes.screenrefresh.ScreenRefreshFix
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The app's log, for the settings' Logs tab: a short summary of the phone, the app and the plugins, Aliucord's
 * recent crash files, then what logcat holds for this app (Android lets an app read its own lines, including those of
 * its process before a crash).
 */
internal object AppLog {
    private const val PREFIX = "fixes-log"

    /** The summary and the log, as one text. Slow: run it off the main thread. */
    fun collect(context: Context, plugin: Fixes): String = buildString {
        append("Fixes log, ").append(SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())).append('\n')
        append("Phone: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
        append(", Android ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")\n")
        try {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            append("App: ").append(context.packageName).append(' ').append(info.versionName).append('\n')
        } catch (_: Throwable) {
        }
        append("Fixes: ").append(plugin.manifest.version).append('\n')
        append("Fixes on: ").append(plugin.fixes.filter { !it.secret && plugin.isFixActive(it) }.joinToString(", ") { it.id }).append('\n')
        try {
            val names = PluginManager.plugins.keys.sorted()
            append("Plugins (").append(names.size).append("): ")
            append(names.joinToString(", ") { if (PluginManager.isPluginEnabled(it)) it else "$it (off)" }).append('\n')
        } catch (_: Throwable) {
        }
        append('\n')
        try {
            append(crashFiles())
        } catch (_: Throwable) {
        }
        append(readLogcat())
        // The screen refresh fix's own record of screens opening and closing, kept across restarts.
        plugin.fixes.filterIsInstance<ScreenRefreshFix>().firstOrNull()?.let { fix ->
            try {
                append("\n\n").append(fix.exportText(context))
            } catch (_: Throwable) {
            }
        }
    }

    /**
     * Aliucord's own crash files, newest first (at most [MAX_CRASHES], from the last [CRASH_DAYS] days). Aliucord's
     * crash handler catches crashes on the main thread and saves them there, so they never reach logcat: without
     * these, a log shared after such a crash doesn't show it.
     */
    private fun crashFiles(): String {
        val files = File(Constants.CRASHLOGS_PATH).listFiles { file -> file.isFile && file.name.endsWith(".txt") }
            ?: return ""
        val since = System.currentTimeMillis() - CRASH_DAYS * 24L * 60 * 60 * 1000
        val recent = files.filter { it.lastModified() >= since }.sortedByDescending { it.lastModified() }.take(MAX_CRASHES)
        if (recent.isEmpty()) return ""
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        return buildString {
            append("--------- Aliucord crashes (newest first)\n")
            for (file in recent) {
                append("Crash at ").append(stamp.format(Date(file.lastModified()))).append(" (").append(file.name).append(")\n")
                val text = try {
                    file.readText()
                } catch (error: Throwable) {
                    "Couldn't read it: $error"
                }
                // A crash file is a stack trace; a very long one is cut, the top says what crashed.
                append(if (text.length > MAX_CRASH_CHARS) text.substring(0, MAX_CRASH_CHARS) + "\n[...]" else text.trimEnd())
                append("\n\n")
            }
        }
    }

    private const val MAX_CRASHES = 3
    private const val CRASH_DAYS = 7
    private const val MAX_CRASH_CHARS = 20_000

    private fun readLogcat(): String {
        val process = ProcessBuilder("logcat", "-d", "-v", "threadtime").redirectErrorStream(true).start()
        return try {
            process.inputStream.bufferedReader().use { it.readText() }
        } finally {
            process.destroy()
        }
    }

    /** Saves [text] to Downloads; returns the file's name. */
    fun save(context: Context, text: String, stem: String = PREFIX): String = RefreshLog.saveToDownloads(context, text, stem)

    /** Writes [text] to a file only the share sheet's pick can read, and returns the intent that shares it. */
    fun shareIntent(context: Context, text: String, stem: String = PREFIX): Intent {
        // Discord's FileProvider serves the app's files folder ("files-path" in its file_paths).
        val folder = File(context.filesDir, "fixes-logs")
        folder.listFiles()?.forEach { it.delete() }
        if (!folder.isDirectory) folder.mkdirs()
        val file = File(folder, "$stem-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".txt")
        file.writeText(text)
        val uri = FileProvider.getUriForFile(context, providerAuthority(context), file)
        val send = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, file.name)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return Intent.createChooser(send, "Share log").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    /** The FileProvider's authority: Aliucord's installs rename the package, and with it Discord's `com.discord.file-provider`. */
    private fun providerAuthority(context: Context): String {
        val providers = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PROVIDERS).providers
        return providers?.firstOrNull { it.name == FileProvider::class.java.name }?.authority
            ?: "${context.packageName}.file-provider"
    }
}
