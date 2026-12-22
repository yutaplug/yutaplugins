package com.github.yutaplug.fixes.sentspoilers

import android.content.Context
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.api.message.LocalAttachment
import com.discord.stores.StoreMessages
import com.discord.utilities.attachments.AttachmentUtilsKt
import com.discord.utilities.rest.SendUtils
import com.github.yutaplug.fixes.Fix
import com.lytefast.flexinput.model.Attachment
import de.robv.android.xposed.XposedBridge

/**
 * Files marked as a spoiler in the chat box are sent as one.
 *
 * Discord sends the mark as a `SPOILER_` in front of the file's name, but loses it whenever it makes a new
 * [Attachment] from a marked one:
 * - compressing images (Auto-compress Images in Text & Images, or Send Compressed for files that are too large);
 * - numbering files of the same name in one message;
 * - keeping a message's files ([LocalAttachment]) to send them again after it failed.
 */
internal class SentSpoilersFix :
    Fix(
        "SentSpoilers",
        "Sending spoilers",
        "Fixes images you mark as a spoiler being sent without it, like when Auto-compress Images is on.",
    ) {
    override fun start(context: Context) {
        patcher.patch(
            SendUtils::class.java.getDeclaredMethod(
                "compressImageAttachments",
                Context::class.java,
                List::class.java,
                Function1::class.java,
            ),
            PreHook { call ->
                @Suppress("UNCHECKED_CAST")
                val marks = (call.args[1] as List<Attachment<*>>).map { it.spoiler }
                val next = call.args[2]
                if (next != null && marks.contains(true)) call.args[2] = MarkCompressed(marks, next)
            },
        )
        patcher.patch(
            SendUtils::class.java.getDeclaredMethod(
                "renamedWithDuplicateCount",
                Attachment::class.java,
                Int::class.javaPrimitiveType!!,
            ),
            Hook { call ->
                if ((call.args[0] as Attachment<*>).spoiler) (call.result as? Attachment<*>)?.spoiler = true
            },
        )
        // A LocalAttachment has no mark, only a name, so the name gets the prefix right away. It's kept with the
        // failed message, also after a restart.
        patcher.patch(
            AttachmentUtilsKt::class.java.getDeclaredMethod("toLocalAttachment", Attachment::class.java),
            Hook { call ->
                if (!(call.args[0] as Attachment<*>).spoiler) return@Hook
                val kept = call.result as? LocalAttachment ?: return@Hook
                call.result = LocalAttachment(kept.b(), kept.c(), PREFIX + kept.a())
            },
        )
        // toLocalAttachment is short enough for ART to compile it into its caller, which would skip the hook.
        StoreMessages::class.java.declaredMethods
            .filter { it.name == "sendMessage" && it.parameterTypes.size > 3 }
            .forEach { if (!XposedBridge.deoptimizeMethod(it)) logger.warn("Could not run $it interpreted") }
    }

    override fun stop(context: Context) {}

    private companion object {
        const val PREFIX = "SPOILER_"
    }
}

/** Marks the compressed files like the ones they were made from (same order), then goes on to Discord's [next]. */
internal class MarkCompressed(
    private val marks: List<Boolean>,
    private val next: Any,
) : Function1<List<Attachment<*>>, Any?> {
    override fun invoke(files: List<Attachment<*>>): Any? {
        if (files.size == marks.size) {
            var at = 0
            while (at < files.size) {
                if (marks[at]) files[at].spoiler = true
                at++
            }
        }
        // By reflection: a Kotlin cast fails on Discord's renamed runtime.
        val send = next.javaClass.getMethod("invoke", Any::class.java)
        send.isAccessible = true
        return send.invoke(next, files)
    }
}
