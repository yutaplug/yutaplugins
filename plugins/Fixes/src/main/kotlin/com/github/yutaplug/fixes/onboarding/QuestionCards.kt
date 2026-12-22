package com.github.yutaplug.fixes.onboarding

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.discord.models.domain.emoji.ModelEmojiCustom
import com.discord.stores.StoreStream
import com.discord.utilities.icon.IconUtils
import com.discord.utilities.images.MGImages
import com.github.yutaplug.fixes.ThemeUi
import com.lytefast.flexinput.R

/** A server's onboarding questions, a card each, with the answers to pick in outlined rows. */
internal class QuestionCards(
    private val context: Context,
    private val questions: List<Question>,
    before: Set<Long>,
    private val onPick: () -> Unit,
) {
    /** The answers picked now, also those of questions that aren't shown. */
    val chosen = HashSet(before)

    val view = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val rows = HashMap<Long, PickRow>()

    init {
        for (question in questions) view.addView(card(question))
    }

    /** The first required question without an answer, or null. */
    fun missing(): Question? = questions.firstOrNull { question ->
        question.required && question.answers.isNotEmpty() && question.answers.none { it.id in chosen }
    }

    private fun card(question: Question): View {
        val card = PickRow.card(context)
        val pad = ThemeUi.dp(context, 16)
        card.setPadding(pad, pad, pad, pad)
        card.addView(
            TextView(context, null, 0, R.i.UiKit_TextView_Semibold).apply {
                text = question.title
                textSize = 16f
            },
        )
        for (answer in question.answers) card.addView(answerRow(question, answer))
        val how = if (question.single) "Choose one." else "Choose all that apply."
        card.addView(
            TextView(context, null, 0, R.i.UiKit_TextView_Subtext).apply {
                text = if (question.required) "Required. $how" else how
                setPadding(0, ThemeUi.dp(context, 12), 0, 0)
            },
        )
        return card
    }

    private fun answerRow(question: Question, answer: Answer): View {
        val row = PickRow(context, answer.title, answer.description)
        row.title.maxLines = 3
        row.check.visibility = View.GONE
        val image = emojiImage(context, answer.emojiId, answer.emojiName, answer.emojiAnimated)
        if (image == null) row.icon.visibility = View.GONE else MGImages.setImage(row.icon, image)
        row.view.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = ThemeUi.dp(context, 8) }
        rows[answer.id] = row
        draw(answer.id)
        row.view.setOnClickListener { pick(question, answer.id) }
        return row.view
    }

    private fun pick(question: Question, id: Long) {
        if (id in chosen) {
            // A required question's last answer stays until another one is picked.
            if (question.required && question.answers.count { it.id in chosen } == 1) return
            chosen.remove(id)
        } else {
            if (question.single) {
                for (other in question.answers) if (chosen.remove(other.id)) draw(other.id)
            }
            chosen.add(id)
        }
        draw(id)
        onPick()
    }

    private fun draw(id: Long) {
        val row = rows[id]?.view ?: return
        val picked = id in chosen
        row.isSelected = picked
        row.background = GradientDrawable().apply {
            cornerRadius = ThemeUi.dp(context, 8).toFloat()
            setColor(if (picked) BRAND_TINT else Color.TRANSPARENT)
            setStroke(
                ThemeUi.dp(context, 2),
                if (picked) BRAND else ThemeUi.color(context, "colorBackgroundModifierAccent", Color.GRAY),
            )
        }
    }

    private companion object {
        const val BRAND = 0xFF5865F2.toInt()
        const val BRAND_TINT = 0x265865F2
    }
}

/** The image of a row's emoji: a custom one by [id], or (with id 0) a Unicode one by its characters, or null. */
internal fun emojiImage(context: Context, id: Long, name: String, animated: Boolean): String? {
    val size = ThemeUi.dp(context, 24)
    if (id != 0L) return ModelEmojiCustom.getImageUri(id, animated, IconUtils.getMediaProxySize(size))
    if (name.isEmpty()) return null
    return try {
        StoreStream.getEmojis().unicodeEmojiSurrogateMap[name]?.getImageUri(false, size, context)
    } catch (_: Throwable) {
        null
    }
}
