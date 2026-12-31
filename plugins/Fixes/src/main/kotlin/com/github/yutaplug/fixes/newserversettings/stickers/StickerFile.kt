package com.github.yutaplug.fixes.newserversettings.stickers

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import com.aliucord.Http
import com.github.yutaplug.fixes.CaptchaRequests
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

/** A picked picture, ready to be a sticker. */
internal class StickerFile private constructor(private val bytes: ByteArray, private val extension: String, val preview: Bitmap) {
    /** Makes it a sticker of the server and returns that. Blocking; throws with Discord's reason. */
    fun upload(context: Context, guildId: Long, name: String, description: String, tags: String): JSONObject {
        val file = File.createTempFile("sticker", ".$extension", context.cacheDir)
        try {
            file.writeBytes(bytes)
            Http.Request.newDiscordRNRequest("/guilds/$guildId/stickers", "POST").use { request ->
                request.setRequestTimeout(60_000)
                val form = mapOf<String, Any>("name" to name, "tags" to tags, "description" to description, "file" to file)
                request.executeWithMultipartForm(form).use { response ->
                    if (response.ok()) return JSONObject(response.text())
                    val reason = try {
                        request.conn.errorStream?.bufferedReader()?.use { CaptchaRequests.explain(JSONObject(it.readText())) }
                    } catch (_: Throwable) {
                        null
                    }
                    throw IllegalStateException(reason ?: "Discord refused it (HTTP ${response.statusCode})")
                }
            }
        } finally {
            file.delete()
        }
    }

    companion object {
        /** Nothing a phone's camera makes is this big. */
        private const val MOST_READ = 40 * 1024 * 1024

        /**
         * Reads a picked picture. As in the web client, animations and small PNGs stay as they are, and other pictures
         * become a PNG that fits. Blocking; throws with a reason to show.
         */
        fun read(context: Context, uri: Uri): StickerFile = of(load(context, uri))

        /** The same for a picture that's already loaded. */
        fun of(bytes: ByteArray): StickerFile {
            val kind = StickerRules.kindOf(bytes)
            val fits = bytes.size <= StickerRules.MOST_BYTES
            val still = kind == StickerRules.FileKind.PNG || kind == StickerRules.FileKind.OTHER
            if (!fits && !still) throw IllegalStateException("That sticker is too big. Animated ones must be under 512 KB.")
            val small = shrink(bytes) ?: throw IllegalStateException("Unsupported file format")
            if (fits && kind != StickerRules.FileKind.OTHER) {
                return StickerFile(bytes, if (kind == StickerRules.FileKind.GIF) "gif" else "png", small)
            }
            val png = ByteArrayOutputStream()
            small.compress(Bitmap.CompressFormat.PNG, 100, png)
            return StickerFile(png.toByteArray(), "png", small)
        }

        /** A picked file's bytes. Blocking; throws with a reason to show. A role's icon is read with it too. */
        fun load(context: Context, uri: Uri): ByteArray {
            val input = context.contentResolver.openInputStream(uri) ?: throw IllegalStateException("Couldn't read the file")
            input.use {
                val all = ByteArrayOutputStream()
                val part = ByteArray(64 * 1024)
                while (true) {
                    val read = it.read(part)
                    if (read < 0) return all.toByteArray()
                    all.write(part, 0, read)
                    if (all.size() > MOST_READ) throw IllegalStateException("That file is too big")
                }
            }
        }

        /** The picture (an animation's first frame), upright and at most [side] pixels, or null when it isn't one. */
        fun shrink(bytes: ByteArray, side: Int = StickerRules.SIDE): Bitmap? {
            val options = BitmapFactory.Options()
            options.inJustDecodeBounds = true
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            val longest = Math.max(options.outWidth, options.outHeight)
            if (longest <= 0) return null
            var sample = 1
            while (longest / (sample * 2) >= side) sample *= 2
            options.inJustDecodeBounds = false
            options.inSampleSize = sample
            val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
            val turn = turnOf(bytes)
            val scale = Math.min(1f, side.toFloat() / Math.max(decoded.width, decoded.height))
            if (turn == 0f && scale == 1f) return decoded
            val change = Matrix()
            change.postScale(scale, scale)
            change.postRotate(turn)
            return Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, change, true)
        }

        /** Cameras save photos lying on their side, with a note how to turn them, which Android doesn't follow. */
        private fun turnOf(bytes: ByteArray): Float {
            if (Build.VERSION.SDK_INT < 24) return 0f
            val orientation = try {
                ExifInterface(ByteArrayInputStream(bytes)).getAttributeInt(ExifInterface.TAG_ORIENTATION, 0)
            } catch (_: Throwable) {
                0
            }
            return when (orientation) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        }
    }
}
