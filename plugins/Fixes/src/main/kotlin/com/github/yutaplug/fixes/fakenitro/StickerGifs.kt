package com.github.yutaplug.fixes.fakenitro

import android.graphics.Bitmap
import com.aliucord.Http
import com.aliucord.Utils
import com.discord.api.sticker.Sticker
import com.discord.rlottie.RLottieDrawable
import com.github.yutaplug.fixes.gifdownload.GifColors
import com.github.yutaplug.fixes.gifdownload.GifWriter
import java.io.File
import java.io.IOException

/**
 * Lottie stickers as GIFs, drawn with the library Discord shows them with. That library has no way to free a drawing
 * it has opened, so each sticker is drawn once and its GIF is kept for the next time.
 */
internal object StickerGifs {
    private const val FOLDER = "fixes-stickers"
    private const val MOST_KEPT = 40

    /** Discord's stickers have 60 frames a second, and a GIF's frames last a number of hundredths: 5 of them here. */
    private const val FRAMES_PER_SECOND = 20

    /** Ten seconds. Discord's own stickers take up to three. */
    private const val MOST_FRAMES = 200

    /** How many of the frames the colours are picked from. */
    private const val COUNTED_FRAMES = 10

    private fun fileOf(sticker: Sticker, size: Int) = File(File(Utils.appContext.filesDir, FOLDER), "${sticker.id}-$size.gif")

    /** The GIF of [sticker], if it was made before. */
    fun kept(sticker: Sticker, size: Int): File? {
        val file = fileOf(sticker, size)
        if (!file.exists()) return null
        file.setLastModified(System.currentTimeMillis())
        return file
    }

    /** Makes the GIF of [sticker], [size] pixels wide and high, unless there is one. Not on the main thread. */
    @Synchronized
    fun make(sticker: Sticker, size: Int): File {
        kept(sticker, size)?.let { return it }
        val file = fileOf(sticker, size)
        val folder = file.parentFile!!
        folder.mkdirs()
        val part = File(file.path + ".part")
        val drawing = File(folder, "${sticker.id}.json")
        try {
            Http.Request("https://cdn.discordapp.com/stickers/${sticker.id}.json").use { request ->
                val response = request.execute()
                if (!response.ok()) throw IOException("The server answered ${response.statusCode}")
                response.stream().use { from -> drawing.outputStream().use { to -> from.copyTo(to) } }
            }
            draw(drawing, part, size)
            if (!part.renameTo(file)) throw IOException("Couldn't save $file")
        } finally {
            part.delete()
            drawing.delete()
        }
        trim(folder)
        return file
    }

    private fun draw(drawing: File, gif: File, size: Int) {
        val library = RLottieDrawable.o
        // How many frames it has, and how many of them a second.
        val about = IntArray(3)
        val handle = library.create(drawing.absolutePath, size, size, about, false, null, false)
        if (handle == 0L || about[0] <= 0 || about[1] <= 0) throw IOException("Couldn't read the sticker")
        val step = Math.max(1, Math.round(about[1].toFloat() / FRAMES_PER_SECOND))
        val frames = Math.min(MOST_FRAMES, (about[0] + step - 1) / step)
        val picture = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        try {
            val pixels = IntArray(size * size)
            fun read(frame: Int) {
                if (library.getFrame(handle, frame * step, picture, size, size, picture.rowBytes, true) == -1) {
                    throw IOException("Couldn't draw frame ${frame * step}")
                }
                picture.getPixels(pixels, 0, size, 0, 0, size, size)
            }

            val colors = GifColors()
            val apart = Math.max(1, frames / COUNTED_FRAMES)
            var frame = 0
            while (frame < frames) {
                read(frame)
                colors.count(pixels)
                frame += apart
            }
            gif.outputStream().buffered().use { out ->
                val writer = GifWriter(out, size, size, colors)
                var shown = 0
                frame = 0
                while (frame < frames) {
                    read(frame)
                    // In hundredths of a second, adding up to the sticker's length.
                    val until = Math.min(about[0], (frame + 1) * step) * 100 / about[1]
                    writer.frame(pixels, until - shown)
                    shown = until
                    frame++
                }
                writer.finish()
            }
        } finally {
            picture.recycle()
        }
    }

    /** Deletes the GIFs that weren't sent for the longest time. */
    private fun trim(folder: File) {
        val files = folder.listFiles() ?: return
        if (files.size <= MOST_KEPT) return
        for (old in files.sortedBy { it.lastModified() }.take(files.size - MOST_KEPT)) old.delete()
    }
}
