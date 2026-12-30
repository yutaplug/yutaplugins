package com.github.yutaplug.fixes.activities

import android.content.ActivityNotFoundException
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.FragmentActivity
import com.aliucord.Http
import com.aliucord.Utils
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Files an activity asks for: the system's picker (through the screen's own result registry, since a plugin can't
 * declare a screen), and uploading a picked image for `INITIATE_IMAGE_UPLOAD`.
 */
internal object ActivityFiles {
    private const val PICK_KEY = "Fixes.Activities.Pick"
    private var launcher: ActivityResultLauncher<String>? = null

    /** Opens the picker for [mimeType]; [then] gets the file, or null when nothing was picked. Main thread. */
    fun pick(screen: FragmentActivity, mimeType: String, then: (Uri?) -> Unit) {
        launcher?.unregister()
        val registry = screen.activityResultRegistry
        registry.unregister(PICK_KEY)
        var answered = false
        var self: ActivityResultLauncher<String>? = null
        val opened = registry.register(PICK_KEY, ActivityResultContracts.GetContent()) { uri ->
            self?.unregister()
            // It would keep the screen, which can be closed soon, until the next pick.
            if (launcher === self) launcher = null
            if (!answered) {
                answered = true
                then(uri)
            }
        }
        self = opened
        launcher = opened
        try {
            opened.launch(mimeType)
        } catch (_: ActivityNotFoundException) {
            opened.unregister()
            Utils.showToast("No files app available")
            answered = true
            then(null)
        }
    }

    /**
     * Uploads [image] as the app's ephemeral attachment (`POST /applications/{id}/attachment`, how Discord answers
     * INITIATE_IMAGE_UPLOAD) and returns its CDN address. Only JPEG, PNG and GIF are taken, so other images (WebP,
     * HEIC) are sent as PNG. Blocking.
     */
    fun uploadImage(context: Context, applicationId: Long, image: Uri): String {
        val resolver = context.contentResolver
        val type = resolver.getType(image) ?: ""
        val bytes = resolver.openInputStream(image)?.use { it.readBytes() } ?: throw IllegalStateException("Couldn't read the image")
        val (data, extension) = when (type) {
            "image/jpeg", "image/jpg" -> Pair(bytes, "jpg")
            "image/png" -> Pair(bytes, "png")
            "image/gif" -> Pair(bytes, "gif")
            else -> {
                val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: throw IllegalStateException("That isn't an image")
                val out = ByteArrayOutputStream()
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                bitmap.recycle()
                Pair(out.toByteArray(), "png")
            }
        }
        val file = File(context.cacheDir, "activity-image.$extension")
        file.writeBytes(data)
        try {
            Http.Request.newDiscordRNRequest("/applications/$applicationId/attachment", "POST").use { request ->
                request.setRequestTimeout(60_000)
                val response = request.executeWithMultipartForm(mapOf<String, Any>("file" to file))
                if (!response.ok()) {
                    val reason = try {
                        request.conn.errorStream?.bufferedReader()?.use { it.readText() }
                    } catch (_: Throwable) {
                        null
                    }
                    throw IllegalStateException("HTTP ${response.statusCode}: $reason")
                }
                val attachment = JSONObject(response.text()).optJSONObject("attachment")
                    ?: throw IllegalStateException("Discord sent no attachment")
                return attachment.optString("url").ifEmpty { attachment.optString("proxy_url") }
                    .ifEmpty { throw IllegalStateException("Discord sent no address") }
            }
        } finally {
            file.delete()
        }
    }
}
