package com.github.yutaplug.fixes.filenames

import android.content.Context
import android.graphics.Bitmap
import com.aliucord.patcher.PreHook
import com.discord.api.message.attachment.MessageAttachment
import com.discord.utilities.attachments.AttachmentUtilsKt
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.GsonFields
import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.internal.bind.ReflectiveTypeAdapterFactory
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter
import de.robv.android.xposed.XposedBridge
import org.json.JSONArray

/**
 * Files keep the name they were sent with. Discord's servers take spaces and most characters that aren't Latin out of
 * an attachment's `filename`, and send the original, without its extension, as its `title`, which 126.21 doesn't know.
 *
 * The original name takes the place of the attachment's own as it's read from the JSON, so everything that shows a
 * file's name or downloads it has it, and Discord's message cache keeps it too.
 *
 * Files you send are uploaded with their own name too. 126.21 takes accents off and makes a ? of everything that isn't
 * ASCII before uploading (`getSanitizedFileName`), so the original never reached Discord's servers.
 */
internal class FileNamesFix :
    Fix(
        "FileNames",
        "Original file names",
        "Sends, shows and downloads files with their original name, like newer Discord. Spaces and characters like " +
            "Japanese, Chinese and Korean ones were missing or replaced with _ or ?.",
        requiresRestart = true,
    ) {
    private val gson = Gson()

    private val nameField by lazy { MessageAttachment::class.java.getDeclaredField("filename").apply { isAccessible = true } }

    /** An attachment whose title came before its file name, per thread (Gson reads them one at a time on each). */
    private class Early(val file: Any, val title: String)

    private val early = ThreadLocal<Early>()

    private val json by lazy {
        GsonFields(logger, { names -> names.contains("filename") && names.contains("url") && names.contains("proxy_url") }) { fields ->
            val name = fields["filename"] ?: return@GsonFields
            fields["filename"] = NameField(name)
            fields["title"] = TitleField()
        }
    }

    override fun start(context: Context) {
        json.start(patcher)
        patcher.patch(
            AttachmentUtilsKt::class.java.getDeclaredMethod(
                "getSanitizedFileName",
                String::class.java,
                Bitmap.CompressFormat::class.java,
            ),
            PreHook { call ->
                // With a format, Discord changes the extension too. Its uploads never ask for one.
                if (call.args[1] == null) call.result = FileNames.toSend(call.args[0] as String)
            },
        )
        // Its only caller, once per file. ART may compile the short method into it, which would skip the hook.
        Class.forName("com.discord.utilities.rest.SendUtils\$getPart\$1\$1").declaredMethods
            .filter { it.name == "invoke" }
            .forEach { if (!XposedBridge.deoptimizeMethod(it)) logger.warn("Could not run $it interpreted") }
    }

    override fun stop(context: Context) = json.stop()

    private fun rename(file: Any, title: String) {
        val sent = nameField.get(file) as? String ?: return
        nameField.set(file, FileNames.original(sent, title))
    }

    private inner class NameField(private val own: ReflectiveTypeAdapterFactory.a) :
        ReflectiveTypeAdapterFactory.a("filename", true, true) {
        override fun a(reader: JsonReader, value: Any) {
            own.a(reader, value)
            val waiting = early.get() ?: return
            early.remove()
            if (waiting.file === value) rename(value, waiting.title)
        }

        override fun b(writer: JsonWriter, value: Any) = own.b(writer, value)

        override fun c(value: Any) = own.c(value)
    }

    /** Only read: the name that's written to Discord's message cache is the original one already. */
    private inner class TitleField : ReflectiveTypeAdapterFactory.a("title", true, true) {
        override fun a(reader: JsonReader, value: Any) {
            // Read as JSON text: Discord's Gson has JsonElement's accessors renamed.
            val raw = gson.d<JsonElement>(reader, JsonElement::class.java)?.toString() ?: return
            if (!raw.startsWith("\"") || value !is MessageAttachment) return
            val title = JSONArray("[$raw]").optString(0)
            if (nameField.get(value) == null) early.set(Early(value, title)) else rename(value, title)
        }

        override fun b(writer: JsonWriter, value: Any) {}

        override fun c(value: Any) = false
    }
}
