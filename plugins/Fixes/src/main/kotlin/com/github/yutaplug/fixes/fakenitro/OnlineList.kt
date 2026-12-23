package com.github.yutaplug.fixes.fakenitro

import com.aliucord.Http
import com.aliucord.Logger
import com.aliucord.Utils
import java.io.File
import java.io.InputStream
import java.io.OutputStream

/**
 * A list from the internet, kept in a file of this [name] and downloaded again once it's a day old. Blocks: never on
 * the main thread.
 */
internal class OnlineList(private val name: String, private val address: String, private val logger: Logger) {
    fun interface Saver {
        /** Writes what's needed of the download. */
        fun save(from: InputStream, to: OutputStream)
    }

    /**
     * Gives the kept list to [use] at once, if there is one, and the new one after downloading it when it's due, or
     * always with [now]. Returns whether the list is up to date.
     */
    @Synchronized
    fun load(saver: Saver, now: Boolean = false, use: (File) -> Unit): Boolean {
        val file = File(Utils.appContext.filesDir, "fixes-fakenitro/$name")
        val kept = !now && file.exists() && tryTo("read") { use(file) }
        val age = System.currentTimeMillis() - file.lastModified()
        if (kept && age >= 0 && age < DAY_MS) return true
        return tryTo("download") {
            file.parentFile?.mkdirs()
            val part = File(file.path + ".part")
            Http.Request(address).use { request ->
                val response = request.execute()
                if (!response.ok()) throw IllegalStateException("The server answered ${response.statusCode}")
                response.stream().buffered().use { from -> part.outputStream().buffered().use { to -> saver.save(from, to) } }
            }
            // Only a list that can be read replaces the old one.
            use(part)
            file.delete()
            if (!part.renameTo(file)) throw IllegalStateException("Couldn't save $file")
        }
    }

    private fun tryTo(what: String, action: () -> Unit): Boolean = try {
        action()
        true
    } catch (e: Throwable) {
        logger.warn("Couldn't $what the list from $address: $e")
        false
    }

    private companion object {
        const val DAY_MS = 24 * 60 * 60_000L
    }
}
