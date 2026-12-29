package com.github.yutaplug.fixes.audioplayer

import android.util.Base64
import com.aliucord.Logger
import com.discord.api.message.attachment.MessageAttachment
import com.github.yutaplug.fixes.FixPatcher
import com.github.yutaplug.fixes.GsonFields
import com.github.yutaplug.fixes.parsedExtras
import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.internal.bind.ReflectiveTypeAdapterFactory
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter
import java.lang.reflect.Field
import java.util.IdentityHashMap

/** A voice message's length and loudness curve (one byte per point, 0-255), as the API sends them. */
internal class VoiceShape(@Volatile var seconds: Double = 0.0, @Volatile var levels: ByteArray? = null)

/**
 * Reads the `duration_secs` and `waveform` of voice message attachments, which 126.21's attachment drops, through
 * [GsonFields]. They're kept by attachment id: the attachment compares by content, and Gson is still filling it in
 * while these fields are read, so it can't be the key. A field read before the `id` waits for it.
 *
 * Discord's message cache isn't JSON and has only 126.21's own fields, so at startup voice messages are first shown
 * without a waveform. Discord doesn't redraw a message that comes again with nothing new in it as far as it can tell,
 * so [onRead] is called with the id of a file whose waveform was read after it was asked for. From any thread.
 */
internal class VoiceDetails(logger: Logger, private val onRead: (Long) -> Unit) {
    private val gson = Gson()

    private val shapes = parsedExtras<Long, VoiceShape>(400)

    /** Shown files without a waveform, by id. Most are normal audio files, which never get one. */
    private val missing = parsedExtras<Long, Boolean>(100)

    /** Attachments whose voice fields came before their `id`, per thread (Gson reads one object at a time per thread). */
    private val waiting = object : ThreadLocal<IdentityHashMap<Any, VoiceShape>>() {
        override fun initialValue() = IdentityHashMap<Any, VoiceShape>()
    }

    private val json = GsonFields(logger, { names ->
        names.contains("filename") && names.contains("proxy_url") && names.contains("id")
    }) { fields ->
        val id = fields["id"] ?: return@GsonFields
        fields["id"] = IdField(id)
        fields["duration_secs"] = ShapeField("duration_secs")
        fields["waveform"] = ShapeField("waveform")
    }

    fun start(patcher: FixPatcher) = json.start(patcher)

    fun stop() {
        json.stop()
        shapes.clear()
        missing.clear()
    }

    /** [of], for a file that's being shown: [onRead] tells when its waveform comes later. */
    fun toShow(file: MessageAttachment): VoiceShape? {
        // First, so a waveform read right now on another thread isn't missed.
        val id = idOf(file)
        if (id != 0L) missing[id] = true
        val shape = of(file)
        if (shape?.levels != null) missing.remove(id)
        return shape
    }

    private fun wasRead(id: Long) {
        if (id != 0L && missing.remove(id) != null) onRead(id)
    }

    /** The voice details of [file], or null when it isn't a voice message (or was read before the fix started). */
    fun of(file: MessageAttachment): VoiceShape? {
        val id = idOf(file)
        return if (id == 0L) null else shapes[id]?.takeIf { it.levels != null || it.seconds > 0 }
    }

    private fun shapeFor(file: Any): VoiceShape {
        val id = idOf(file)
        if (id == 0L) {
            val pending = waiting.get()!!
            // An attachment that never got an id (cut-off JSON) is let go of rather than kept.
            if (pending.size > 16) pending.clear()
            return pending.getOrPut(file) { VoiceShape() }
        }
        synchronized(shapes) { return shapes.getOrPut(id) { VoiceShape() } }
    }

    private inner class IdField(private val own: ReflectiveTypeAdapterFactory.a) : ReflectiveTypeAdapterFactory.a("id", true, true) {
        override fun a(reader: JsonReader, value: Any) {
            own.a(reader, value)
            val read = waiting.get()!!.remove(value) ?: return
            val id = idOf(value)
            if (id == 0L) return
            // Merged into what's known: replaced, a message read again showed no waveform until its last field.
            synchronized(shapes) {
                val known = shapes[id]
                if (known == null) {
                    shapes[id] = read
                } else {
                    read.levels?.let { known.levels = it }
                    if (read.seconds > 0) known.seconds = read.seconds
                }
            }
            if (read.levels != null) wasRead(id)
        }

        override fun b(writer: JsonWriter, value: Any) = own.b(writer, value)

        override fun c(value: Any) = own.c(value)
    }

    /** `duration_secs` (a number) or `waveform` (base64). Written back as text, which this reads too. */
    private inner class ShapeField(private val name: String) : ReflectiveTypeAdapterFactory.a(name, true, true) {
        override fun a(reader: JsonReader, value: Any) {
            val raw = gson.d<JsonElement>(reader, JsonElement::class.java)?.toString() ?: return
            if (raw == "null") return
            val text = if (raw.startsWith("\"") && raw.endsWith("\"") && raw.length >= 2) raw.substring(1, raw.length - 1) else raw
            try {
                if (name == "waveform") {
                    val levels = Base64.decode(text, Base64.DEFAULT)
                    if (levels.isNotEmpty()) {
                        shapeFor(value).levels = levels
                        wasRead(idOf(value))
                    }
                } else {
                    val seconds = text.toDouble()
                    if (seconds > 0) shapeFor(value).seconds = seconds
                }
            } catch (_: Throwable) {
            }
        }

        override fun b(writer: JsonWriter, value: Any) {
            val shape = (value as? MessageAttachment)?.let { of(it) } ?: return
            // H() is JsonWriter.value(String) in Discord's renamed Gson.
            if (name == "waveform") {
                writer.H(Base64.encodeToString(shape.levels ?: return, Base64.NO_WRAP))
            } else if (shape.seconds > 0) {
                writer.H(shape.seconds.toString())
            }
        }

        override fun c(value: Any): Boolean {
            val shape = (value as? MessageAttachment)?.let { of(it) } ?: return false
            return if (name == "waveform") shape.levels != null else shape.seconds > 0
        }
    }

    companion object {
        @Volatile private var idField: Field? = null

        /** An attachment's id, for which it has no getter, or 0 when it hasn't been read yet. */
        fun idOf(file: Any): Long = try {
            val field = idField ?: file.javaClass.getDeclaredField("id").apply { isAccessible = true }.also { idField = it }
            field.getLong(file)
        } catch (_: Throwable) {
            0L
        }
    }
}
