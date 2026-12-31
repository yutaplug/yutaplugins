package com.github.yutaplug.fixes.voice

import com.aliucord.Http
import com.aliucord.Utils
import java.io.File
import java.io.IOException

/** Soundboard sounds from Discord's CDN, kept in the cache folder. */
internal object SoundFiles {
    /** Sounds are 512 KB at most, so this stays a few MB. */
    private const val MOST_KEPT = 100

    /** Downloads the sound once. Blocking. */
    fun get(soundId: Long): File {
        val dir = File(Utils.appContext.cacheDir, "soundboard").apply { mkdirs() }
        val file = File(dir, soundId.toString())
        if (file.length() > 0) return file
        val partial = File(dir, "$soundId.part")
        Http.Request("https://cdn.discordapp.com/soundboard-sounds/$soundId").execute().use { response ->
            response.assertOk()
            partial.outputStream().use { response.pipe(it) }
        }
        if (!partial.renameTo(file)) throw IOException("rename failed")
        trim(dir)
        return file
    }

    /** Keeps the newest ones. */
    private fun trim(dir: File) {
        val files = dir.listFiles()?.filter { !it.name.endsWith(".part") } ?: return
        if (files.size <= MOST_KEPT) return
        files.sortedBy { it.lastModified() }.take(files.size - MOST_KEPT).forEach { it.delete() }
    }
}
