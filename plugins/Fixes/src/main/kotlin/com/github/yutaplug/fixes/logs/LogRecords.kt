package com.github.yutaplug.fixes.logs

import android.content.Context
import com.aliucord.Utils
import com.github.yutaplug.fixes.Fixes
import rx.Subscription
import rx.functions.Action1
import java.io.PrintWriter
import java.io.StringWriter
import java.util.Locale

/** Android's log levels, by priority, with the letter logcat writes for each. */
internal enum class Severity(val priority: Int, val letter: Char, val label: String) {
    VERBOSE(2, 'V', "Verbose"),
    DEBUG(3, 'D', "Debug"),
    INFO(4, 'I', "Info"),
    WARN(5, 'W', "Warning"),
    ERROR(6, 'E', "Error"),
    FATAL(7, 'F', "Fatal"),
    ;

    companion object {
        fun ofPriority(priority: Int): Severity {
            for (level in values()) if (level.priority >= priority) return level
            return FATAL
        }

        fun ofLetter(letter: Char): Severity? {
            if (letter == 'A') return FATAL
            for (level in values()) if (level.letter == letter) return level
            return null
        }
    }
}

/** One thing logged: how serious, what was said, and the error's stack trace if there was one. */
internal class LogRecord(val severity: Severity, val said: String, val trace: String?) {
    /** Whether a reader shows all of it (it shows two lines until tapped). */
    var showAll = false

    /** Lowercased once, for searching. */
    val haystack: String = (said + (trace?.let { "\n$it" } ?: "")).lowercase(Locale.ROOT)

    /** What was said and the trace under it, as one entry is copied (its row already shows the level). */
    fun text(): String = if (trace == null) said else "$said\n$trace"

    /** As it's written out in a whole log: its level's letter, then [text]. */
    fun written(): String = buildString {
        append(severity.letter).append(' ').append(said)
        if (trace != null) append('\n').append(trace)
    }
}

/** Where a log reader's records come from. */
internal abstract class LogOrigin {
    abstract val heading: String

    /** Shared and saved files are named after this. */
    abstract val fileStem: String

    /** The most records kept; the oldest go first. */
    open val capacity: Int = Int.MAX_VALUE

    /** Starts handing records over to [into], from any thread, oldest first. */
    abstract fun begin(context: Context, into: (List<LogRecord>) -> Unit)

    abstract fun end()
}

/**
 * The phone's log for this app, as the Logs tab collects it ([AppLog]: a summary of the phone, the app and its
 * plugins, then logcat). Read once; each line is a record, logcat's lines at their own level, the summary's as info.
 */
internal class PhoneLogOrigin(private val plugin: Fixes) : LogOrigin() {
    override val heading = "App log"
    override val fileStem = "fixes-log"

    @Volatile private var cancelled = false

    override fun begin(context: Context, into: (List<LogRecord>) -> Unit) {
        cancelled = false
        Utils.threadPool.execute {
            val records = try {
                AppLog.collect(context, plugin).split('\n').filter { it.isNotEmpty() }.map { line ->
                    LogRecord(levelOf(line), LogSecrets.hide(line), null)
                }
            } catch (e: Throwable) {
                listOf(LogRecord(Severity.ERROR, "The log couldn't be read: ${e.message ?: e.javaClass.simpleName}", null))
            }
            if (!cancelled) into(records)
        }
    }

    override fun end() {
        cancelled = true
    }

    /**
     * Logcat's "threadtime" lines are "MM-DD HH:MM:SS.mmm  PID  TID L Tag: text": the level letter is the first
     * single-letter word after the time and the two numbers.
     */
    private fun levelOf(line: String): Severity {
        if (line.length < 20 || line[2] != '-' || line[5] != ' ') return Severity.INFO
        val words = line.split(' ').filter { it.isNotEmpty() }
        if (words.size < 5) return Severity.INFO
        val mark = words[4]
        return if (mark.length == 1) Severity.ofLetter(mark[0]) ?: Severity.INFO else Severity.INFO
    }
}

/**
 * Discord's in-app debug log (`com.discord.app.AppLog`, what its Debug page lists): Discord's, Aliucord's and plugins'
 * entries. Subscribing replays the last 5000, then new ones come as they're logged.
 */
internal class DiscordLogOrigin : LogOrigin() {
    override val heading = "Debug log"
    override val fileStem = "debug-log"
    override val capacity = 5000

    private var listening: Subscription? = null

    override fun begin(context: Context, into: (List<LogRecord>) -> Unit) {
        end()
        listening = com.discord.app.AppLog.d.W(
            Action1<com.discord.app.AppLog.LoggedItem> { item ->
                into(listOf(LogRecord(Severity.ofPriority(item.k), item.l ?: "", item.m?.let { stackOf(it) })))
            },
            Action1<Throwable> { },
        )
    }

    override fun end() {
        listening?.unsubscribe()
        listening = null
    }

    /** The full stack trace, trailing blank lines dropped (Android's own helper skips some errors entirely). */
    private fun stackOf(error: Throwable): String {
        val sink = StringWriter()
        error.printStackTrace(PrintWriter(sink))
        val text = sink.toString()
        var end = text.length
        while (end > 0 && (text[end - 1] == '\n' || text[end - 1] == '\r' || text[end - 1] == ' ')) end--
        return text.substring(0, end)
    }
}
