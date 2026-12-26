package com.github.yutaplug.fixes

import java.io.File
import java.io.FileOutputStream

/**
 * A text file that's always whole: a new version is written next to it and then takes its place in one step, so when
 * the app closes or the storage is full in the middle, the old version is still there. [keepCopy] keeps a second copy
 * for when the file is damaged anyway, like when the phone itself turned off.
 */
internal class SafeFile(
    private val file: File,
    /** Puts the first file in the second one's place in one step, as Android's rename does. False if it can't. */
    private val swap: (File, File) -> Boolean = { from, to -> from.renameTo(to) },
) {
    private val copy = File(file.path + ".bak")

    /**
     * What [parse] makes of the file, or of the copy when the file can't be read. Null when there's no file (deleting
     * it resets everything, so the copy isn't used then) or both are damaged. [parse] throws on damaged text.
     */
    fun <T> read(parse: (String) -> T, onDamaged: (Throwable) -> Unit): T? {
        if (!file.exists()) return null
        for (candidate in arrayOf(file, copy)) {
            if (!candidate.exists()) continue
            try {
                return parse(candidate.readText())
            } catch (e: Exception) {
                onDamaged(e)
            }
        }
        return null
    }

    fun write(text: String) {
        file.parentFile?.mkdirs()
        replace(file, text, false)
    }

    /** Keeps [text], which was read or written without trouble, as the copy. */
    fun keepCopy(text: String) {
        if (!copy.exists() || copy.readText() != text) replace(copy, text, true)
    }

    private fun replace(target: File, text: String, toDisk: Boolean) {
        val next = File(target.path + ".tmp")
        try {
            FileOutputStream(next).use {
                it.write(text.toByteArray())
                // Slow, so not for each saved setting: only a phone that turns off needs it, and the copy is for that.
                if (toDisk) it.fd.sync()
            }
            // Storage that can't do it: better saved the unsafe way than not at all. It did fit, so it's not full.
            if (!swap(next, target)) target.writeText(text)
        } finally {
            next.delete()
        }
    }
}
