package com.github.yutaplug.fixes.forwardlook

import android.content.Context
import com.discord.models.message.Message
import com.github.yutaplug.fixes.ThemeUi

/** What the other fixes that draw messages need to know about forwards and their newer look ([ForwardLookFix]). */
internal object ForwardLook {
    /** Whether forwards are drawn with the bar now. */
    @Volatile var isOn = false

    /** Aliucord keeps what a forward holds in a field its patched app adds. Null on an older one, without forwards. */
    private val snapshots = try {
        Message::class.java.getDeclaredField("messageSnapshots").apply { isAccessible = true }
    } catch (_: NoSuchFieldException) {
        null
    }

    fun isForward(message: Message): Boolean = (snapshots?.get(message) as? List<*>)?.isNotEmpty() == true

    /** Whether [message] is a forward drawn with the bar. */
    fun applies(message: Message): Boolean = isOn && isForward(message)

    /** How much narrower [message]'s images and other content are, to make room for the bar. */
    fun indent(context: Context, message: Message): Int = if (applies(message)) width(context) else 0

    /** From the bar's start to the forward's content. */
    fun width(context: Context): Int = ThemeUi.dp(context, 20)
}
