package com.github.yutaplug.fixes.superreactions

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import com.discord.api.message.reaction.MessageReaction
import com.github.yutaplug.fixes.ThemeUi

/** How super reactions are drawn: their chips in chat and their tabs in the reactions sheet. */
internal object BurstLook {
    /** Discord's Nitro pink, for super reactions without a vivid color. */
    val NITRO_PINK = Color.rgb(0xFF, 0x73, 0xFA)

    /** Super reaction chips made for the chat (by identity), so a long-press on one opens its super tab. */
    private val chips = ArrayList<MessageReaction>()

    fun markChip(reaction: MessageReaction) = synchronized(chips) {
        chips.add(reaction)
        while (chips.size > MAX_CHIPS) chips.removeAt(0)
    }

    fun isChip(reaction: Any?): Boolean = reaction != null && synchronized(chips) { chips.any { it === reaction } }

    /** Discord's chip shape (6dp corners), filled with the reaction's color; outlined when [outlined]. */
    fun background(context: Context, tally: BurstTally?, outlined: Boolean): GradientDrawable {
        val main = accent(tally?.colors ?: IntArray(0))
        return GradientDrawable().apply {
            cornerRadius = ThemeUi.dp(context, 6).toFloat()
            setColor(Color.argb(0x40, Color.red(main), Color.green(main), Color.blue(main)))
            if (outlined) setStroke(ThemeUi.dp(context, 1), main)
        }
    }

    /**
     * The one color a super reaction is drawn in. Discord's `burst_colors` is a palette taken from the emoji's image,
     * often with black outlines, white highlights or a small unrelated detail in it: like newer Discord, the most
     * vivid of them is used, and grays (black and white included) only when there's nothing else.
     */
    fun accent(colors: IntArray): Int {
        var best = 0
        var bestScore = 0f
        val hsv = FloatArray(3)
        for (color in colors) {
            Color.colorToHSV(color, hsv)
            // Vivid and bright enough to show on a dark chip; near-black and washed-out colors score nothing.
            val score = if (hsv[1] < 0.25f || hsv[2] < 0.35f) 0f else hsv[1] * hsv[2]
            if (score > bestScore) {
                bestScore = score
                best = color
            }
        }
        return if (bestScore > 0f) best else NITRO_PINK
    }

    private const val MAX_CHIPS = 400
}
