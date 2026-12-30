package com.github.yutaplug.fixes.newserversettings.roles

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Base64
import com.github.yutaplug.fixes.newserversettings.stickers.StickerFile
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/** Pictures for a role's icon, as the data URIs Discord takes. All of it blocks, and throws with a reason to show. */
internal object RoleIconFile {
    /** Discord's limit, as in the web client. */
    private const val MOST_BYTES = 256_000

    /** Tried in this order until the picture fits. Discord shows icons at 20dp, and asks for at least 64 pixels. */
    private val SIDES = intArrayOf(256, 128, 64)

    fun ofFile(context: Context, uri: Uri): String {
        val bytes = StickerFile.load(context, uri)
        for (side in SIDES) {
            val picture = StickerFile.shrink(bytes, side) ?: throw IllegalStateException("Unsupported file format")
            val png = ByteArrayOutputStream()
            picture.compress(Bitmap.CompressFormat.PNG, 100, png)
            if (png.size() <= MOST_BYTES) return dataUri(png.toByteArray())
        }
        throw IllegalStateException("That image is too big")
    }

    fun ofEmoji(id: Long): String {
        val connection = URL("https://cdn.discordapp.com/emojis/$id.png?size=128").openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 20_000
            if (connection.responseCode / 100 != 2) {
                throw IllegalStateException("The emoji didn't load (HTTP ${connection.responseCode})")
            }
            return dataUri(connection.inputStream.use { it.readBytes() })
        } finally {
            connection.disconnect()
        }
    }

    private fun dataUri(png: ByteArray) = "data:image/png;base64," + Base64.encodeToString(png, Base64.NO_WRAP)
}
