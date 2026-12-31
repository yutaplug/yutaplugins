package com.github.yutaplug.fixes.callsounds

import android.content.Context
import android.content.res.Resources
import android.media.AudioAttributes
import android.media.MediaPlayer
import com.aliucord.Logger
import com.aliucord.PluginManager
import com.aliucord.Utils
import java.io.File

/**
 * Plays [CallSound]s the way Discord's `AppSoundManager` plays its own, which only takes sounds from Discord's
 * resources. Each is copied to a file the first time, which works however the plugin's zip was packed. A theme's own
 * sound is played instead when it has one.
 */
internal class SoundPlayer(private val context: Context, private val resources: Resources?, private val logger: Logger) {
    /** Kept until they're done, or Android could free one while it plays. */
    private val playing = HashSet<MediaPlayer>()
    private var stopped = false

    fun play(sound: CallSound) {
        Utils.threadPool.execute {
            val theirs = themed(sound)
            if (theirs == null || !playFile(sound, theirs)) playFile(sound, null)
        }
    }

    /** The file the Themes plugin's theme (1.0.15 and later) has for [sound], if any. */
    fun themed(sound: CallSound): File? {
        val themes = PluginManager.plugins["Themes"] ?: return null
        if (!PluginManager.isPluginEnabled("Themes")) return null
        return try {
            themes.javaClass.getMethod("themedSound", String::class.java).invoke(themes, sound.file) as? File
        } catch (_: NoSuchMethodException) {
            null
        } catch (e: Throwable) {
            logger.error("Couldn't ask Themes for ${sound.file}", e)
            null
        }
    }

    /** Plays [theirs], or Fixes' own [sound] without one. False when it couldn't be played. */
    private fun playFile(sound: CallSound, theirs: File?): Boolean {
        val player = MediaPlayer()
        try {
            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .setUsage(if (sound.asMedia) AudioAttributes.USAGE_MEDIA else AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .build(),
            )
            player.setDataSource((theirs ?: fileOf(sound)).path)
            player.setOnCompletionListener { release(it) }
            player.setOnErrorListener { failed, what, extra ->
                logger.warn("Couldn't play ${sound.file} ($what/$extra)")
                release(failed)
                true
            }
            player.prepare()
            val start = synchronized(playing) { !stopped && playing.add(player) }
            if (start) player.start() else player.release()
            return true
        } catch (e: Throwable) {
            logger.error("Couldn't play ${if (theirs == null) "" else "the theme's "}${sound.file}", e)
            release(player)
            return false
        }
    }

    fun stop() {
        val left = synchronized(playing) {
            stopped = true
            ArrayList(playing).also { playing.clear() }
        }
        for (player in left) player.release()
    }

    private fun release(player: MediaPlayer) {
        synchronized(playing) { playing.remove(player) }
        player.release()
    }

    @Synchronized
    private fun fileOf(sound: CallSound): File {
        val file = File(context.filesDir, "fixes-sounds/${sound.file}.mp3")
        if (file.isFile && file.length() > 0L) return file
        val id = resources?.getIdentifier(sound.file, "raw", "com.github.yutaplug.fixes") ?: 0
        if (id == 0) throw IllegalStateException("The sound isn't in Fixes' resources")
        file.parentFile?.mkdirs()
        val part = File(file.path + ".part")
        resources!!.openRawResource(id).use { input -> part.outputStream().use { input.copyTo(it) } }
        if (!part.renameTo(file)) throw IllegalStateException("Couldn't save the sound")
        return file
    }
}
