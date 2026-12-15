package com.github.yutaplug.fixes.forms

import android.content.ActivityNotFoundException
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.FragmentActivity
import com.aliucord.Utils
import com.discord.stores.StoreStream
import com.discord.utilities.premium.PremiumUtils
import com.github.yutaplug.fixes.voicemessages.VoiceSender
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** A file picked for a form. [size] is in bytes. */
internal class FormFile(val uri: Uri, val name: String, val size: Long, val type: String)

/**
 * Files for a form's upload fields (component type 19): picking them, and sending them to Discord's cloud storage
 * before the form (`POST /channels/{id}/attachments`, a PUT to the URL it gives, then the form's `attachments` name
 * them; docs.discord.food: Cloud Uploads, Sendable Modal Submit Data).
 */
internal object FormFiles {
    private const val PICK_KEY = "Fixes.Forms.Pick"

    /** Opens the phone's file picker; [then] gets what was picked, if anything. Main thread. */
    fun pick(screen: FragmentActivity, several: Boolean, then: (List<Uri>) -> Unit) {
        val registry = screen.activityResultRegistry
        registry.unregister(PICK_KEY)
        var self: ActivityResultLauncher<String>? = null
        val opened = if (several) {
            registry.register(PICK_KEY, ActivityResultContracts.GetMultipleContents()) { uris ->
                self?.unregister()
                if (uris != null && uris.isNotEmpty()) then(uris)
            }
        } else {
            registry.register(PICK_KEY, ActivityResultContracts.GetContent()) { uri ->
                self?.unregister()
                if (uri != null) then(listOf(uri))
            }
        }
        self = opened
        try {
            opened.launch("*/*")
        } catch (_: ActivityNotFoundException) {
            opened.unregister()
            Utils.showToast("No files app available")
        }
    }

    /** The name, size and type of the file at [uri]. Blocking. */
    fun read(context: Context, uri: Uri): FormFile {
        val resolver = context.contentResolver
        var name: String? = null
        var size = -1L
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { row ->
            if (row.moveToFirst()) {
                val nameAt = row.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeAt = row.getColumnIndex(OpenableColumns.SIZE)
                if (nameAt >= 0) name = row.getString(nameAt)
                if (sizeAt >= 0 && !row.isNull(sizeAt)) size = row.getLong(sizeAt)
            }
        }
        // Some apps don't say how big their file is, and the upload has to know: it's read through once.
        if (size <= 0L) {
            size = resolver.openInputStream(uri)?.use { input ->
                val buffer = ByteArray(BUFFER)
                var total = 0L
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                }
                total
            } ?: 0L
        }
        val type = resolver.getType(uri) ?: "application/octet-stream"
        return FormFile(uri, name ?: uri.lastPathSegment?.substringAfterLast('/') ?: "file", size, type)
    }

    /** The biggest file you can send here, in MB: yours or the server's limit, as in the chat box. */
    fun limitMb(): Int {
        val mine = PremiumUtils.INSTANCE.getMaxFileSizeMB(StoreStream.getUsers().me)
        val guild = StoreStream.getGuilds().getGuild(StoreStream.getGuildSelected().selectedGuildId)
        return Math.max(mine, PremiumUtils.INSTANCE.getGuildMaxFileSizeMB(guild?.premiumTier ?: 0))
    }

    /**
     * Uploads [files] and returns them as the form's `attachments`, each with its place in the list as its id, which
     * is what the fields' answers refer to. Blocking; throws with Discord's reason.
     */
    fun upload(context: Context, channelId: Long, files: List<FormFile>): JSONArray {
        val attachments = JSONArray()
        var slots: JSONArray? = null
        for ((index, file) in files.withIndex()) {
            // Discord gives places for up to 10 files at a time, and a form with several fields can have more.
            if (index % SLOTS == 0) slots = slots(channelId, files, index)
            val slot = slots?.optJSONObject(index % SLOTS)
            val url = slot?.optString("upload_url")
            if (slot == null || url.isNullOrEmpty()) throw IllegalStateException("Discord didn't accept ${file.name}")
            put(context, url, file)
            attachments.put(
                JSONObject()
                    .put("id", index.toString())
                    .put("filename", file.name)
                    .put("uploaded_filename", slot.optString("upload_filename")),
            )
        }
        return attachments
    }

    /** Where to upload [files] from the one at [from], up to [SLOTS] of them. */
    private fun slots(channelId: Long, files: List<FormFile>, from: Int): JSONArray? {
        val wanted = JSONArray()
        var i = from
        while (i < files.size && i < from + SLOTS) {
            val file = files[i]
            wanted.put(JSONObject().put("id", i.toString()).put("filename", file.name).put("file_size", file.size))
            i++
        }
        return VoiceSender.discord("/channels/$channelId/attachments", JSONObject().put("files", wanted)).optJSONArray("attachments")
    }

    private fun put(context: Context, url: String, file: FormFile) {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "PUT"
            connection.doOutput = true
            connection.connectTimeout = 15_000
            connection.readTimeout = 60_000
            connection.setRequestProperty("Content-Type", file.type)
            connection.setFixedLengthStreamingMode(file.size)
            val input = context.contentResolver.openInputStream(file.uri)
                ?: throw IllegalStateException("${file.name} can't be read anymore")
            input.use { from -> connection.outputStream.use { to -> from.copyTo(to, BUFFER) } }
            val status = connection.responseCode
            if (status / 100 != 2) throw IllegalStateException("${file.name} wasn't uploaded (HTTP $status)")
        } finally {
            connection.disconnect()
        }
    }

    private const val BUFFER = 64 * 1024
    private const val SLOTS = 10
}
