package com.github.yutaplug.fixes.newserversettings.automod

import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import com.aliucord.fragments.SettingsPage
import com.aliucord.views.TextInput
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.serverlinks.ServerPages
import rx.functions.Func0

/** One of a rule's word lists, in a field that takes them all at once. [onLeft] gets them on the way back. */
internal class AutoModWordsPage(
    private val list: WordList,
    before: List<String>,
    private val most: Int,
    private val onLeft: (List<String>) -> Unit,
) : SettingsPage() {
    /** What the page says, and how what's typed is taken apart. */
    enum class WordList(val title: String, val about: String, val hint: String, val thing: String, val longest: Int) {
        WORDS(
            "Choose your words",
            "Separate words or phrases with a comma (dog, cat, tiger) or new line. For each word, use * at the beginning, " +
                "end or both for partial matching.",
            "Words or phrases",
            "word",
            AutoModRule.WORD_LENGTH,
        ),
        PATTERNS(
            "Regex patterns",
            "For advanced matching, one on each line. Discord uses Rust's kind of regex.",
            "Regex patterns",
            "pattern",
            AutoModRule.PATTERN_LENGTH,
        ),
        ALLOWED(
            "Allowed words",
            "Words and phrases this rule leaves alone, separated with a comma or new line.",
            "Words or phrases",
            "word",
            AutoModRule.WORD_LENGTH,
        ),
        ;

        fun parse(typed: String) = if (this == PATTERNS) AutoModRule.patternsIn(typed) else AutoModRule.wordsIn(typed)

        fun join(all: List<String>) = all.joinToString(if (this == PATTERNS) "\n" else ", ")
    }

    /** Kept here for when Android makes the view again. */
    private var typed = list.join(before)

    override fun onViewBound(view: View) {
        super.onViewBound(view)
        val context = linearLayout.context
        ServerPages.prepare(linearLayout)
        setActionBarTitle(list.title)
        setActionBarSubtitle("AutoMod")
        addView(ServerPages.note(context, list.about))
        val note = ServerPages.note(context, "")
        val count = Runnable { note.text = countOf(list.parse(typed)) }
        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}

            override fun afterTextChanged(text: Editable?) {
                typed = text?.toString() ?: ""
                // Once typing stops for a moment.
                note.removeCallbacks(count)
                note.postDelayed(count, COUNT_DELAY_MS)
            }
        }
        val input = TextInput(context, list.hint)
        val box = input.editText
        box.isSaveEnabled = false
        box.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        box.setSingleLine(false)
        box.minLines = 4
        box.maxLines = Integer.MAX_VALUE
        box.gravity = Gravity.TOP or Gravity.START
        box.setText(typed)
        box.setSelection(box.text.length)
        box.addTextChangedListener(watcher)
        addView(input)
        val side = ThemeUi.dp(context, 12)
        input.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { setMargins(side, 0, side, ThemeUi.dp(context, 8)) }
        addView(note)
        count.run()
        setOnBackPressed(
            Func0<Boolean> {
                onLeft(list.parse(typed))
                false
            },
            0,
        )
    }

    private fun countOf(all: List<String>): String {
        val long = all.count { it.length > list.longest }
        val total = "${AutoModRule.count(all.size, list.thing)} of $most"
        return if (long == 0) total else "$total. ${AutoModRule.count(long, list.thing)} longer than ${list.longest} characters"
    }

    private companion object {
        const val COUNT_DELAY_MS = 300L
    }
}
