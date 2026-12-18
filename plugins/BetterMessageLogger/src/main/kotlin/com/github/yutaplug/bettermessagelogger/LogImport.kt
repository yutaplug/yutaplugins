package com.github.yutaplug.bettermessagelogger

import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.FragmentActivity
import com.discord.models.message.Message
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream

/** How an import went: messages new to the log, ones it already had, ones the filters exclude and unreadable ones. */
internal data class ImportResult(val added: Int, val known: Int, val ignored: Int, val unreadable: Int)

/** Where a database to import comes from. It's always read from a private copy, so the original is never changed. */
internal object LogImport {
    private const val OTHER_LOGGER_DATABASE = "message_logger.db"
    private const val PICKER_KEY = "BetterMessageLogger.Import"
    private const val HEADER = "SQLite format 3"

    /** The database of the MessageLogger plugin, which this one replaces, when it's still on this phone. */
    fun otherLogger(context: Context): File? = context.getDatabasePath(OTHER_LOGGER_DATABASE)?.takeIf { it.isFile && it.length() > 0 }

    /** Opens the system's file picker; [picked] gets the chosen file. False when there's no files app. */
    fun pick(context: Context, picked: (Uri) -> Unit): Boolean {
        val registry = activityOf(context)?.activityResultRegistry ?: return false
        registry.unregister(PICKER_KEY)
        var self: ActivityResultLauncher<String>? = null
        val launcher = registry.register(PICKER_KEY, ActivityResultContracts.GetContent()) { uri ->
            self?.unregister()
            if (uri != null) picked(uri)
        }
        self = launcher
        return try {
            // Files apps know no type for databases.
            launcher.launch("*/*")
            true
        } catch (_: Exception) {
            launcher.unregister()
            false
        }
    }

    private fun activityOf(context: Context): FragmentActivity? {
        var current: Context? = context
        while (current != null) {
            if (current is FragmentActivity) return current
            current = (current as? ContextWrapper)?.baseContext
        }
        return null
    }

    fun copyOf(context: Context, uri: Uri): File {
        val input = checkNotNull(context.contentResolver.openInputStream(uri)) { "Couldn't open that file" }
        return copy(context, input)
    }

    /** Also takes the changes SQLite keeps next to the file until it writes them into it. */
    fun copyOf(context: Context, database: File): File {
        val result = copy(context, FileInputStream(database))
        val log = File(database.path + "-wal")
        if (log.isFile) log.copyTo(File(result.path + "-wal"), overwrite = true)
        return result
    }

    private fun copy(context: Context, input: InputStream): File {
        val target = File.createTempFile("import", ".db", context.cacheDir)
        try {
            input.use { from -> FileOutputStream(target).use { from.copyTo(it) } }
            val start = ByteArray(HEADER.length)
            val read = FileInputStream(target).use { it.read(start) }
            check(read == start.size && String(start, Charsets.US_ASCII) == HEADER) { "That file isn't a database" }
            return target
        } catch (error: Exception) {
            target.delete()
            throw error
        }
    }
}

/** What MessageLogger keeps of a message, as JSON. The names are its format; every field can be missing. */
internal class OtherLoggerRecord {
    @JvmField var message: Message? = null

    @JvmField var deleteData: Deletion? = null

    @JvmField var editHistory: Array<Edit>? = null

    class Deletion {
        @JvmField var time = 0L
    }

    class Edit {
        @JvmField var content: String? = null

        @JvmField var time = 0L
    }

    /** As one of ours, in the server [guildOf] gives for its channel. */
    fun toRecord(deletedAt: Long?, deleted: Boolean, guildOf: (Long, Long?) -> Long?): MessageRecord? {
        val message = message ?: return null
        if (message.id <= 0 || message.channelId <= 0) return null
        val edits = editHistory.orEmpty().map { MessageEdit(it.time, it.content.orEmpty()) }
        val record = MessageRecord.of(message, guildOf(message.channelId, message.guildId))
        val payload = try {
            record.serialized()
        } catch (_: Exception) {
            null
        }
        return record.copy(
            deleted = deleted,
            deletedTimestamp = if (deleted) (deletedAt ?: deleteData?.time)?.takeIf { it > 0 } else null,
            edits = edits,
            payload = payload,
            message = null,
        ).takeIf { it.logged }
    }
}
