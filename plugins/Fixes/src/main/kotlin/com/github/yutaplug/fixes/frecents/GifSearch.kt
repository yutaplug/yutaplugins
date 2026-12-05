package com.github.yutaplug.fixes.frecents

import android.net.Uri
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import com.discord.views.SearchInputView
import com.github.yutaplug.fixes.ThemeUi
import rx.subjects.BehaviorSubject
import java.util.Locale

/**
 * Searching your favorite GIFs: a search box under the Favorites category's title, and the words it matches. A
 * favorite is saved as its link only, so a GIF is found by the words in its link and file name, which is how Tenor
 * and most sites name them ("tenor.com/view/cat-dance-gif-123").
 */
internal object GifSearch {
    /** What the open Favorites category's box holds, trimmed and lowercased. */
    val query: BehaviorSubject<String> = BehaviorSubject.l0("")

    fun reset() {
        if (query.n0() != "") query.onNext("")
    }

    /** Discord's own search box, put under the category's title in its app bar. */
    fun addBox(title: View) {
        val bar = title.parent?.parent as? ViewGroup ?: return
        val context = title.context
        val box = SearchInputView(context, null)
        box.setHint("Search favorite GIFs")
        (box.editText as EditText).addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}

            override fun afterTextChanged(text: Editable?) {
                val typed = text?.toString() ?: ""
                // Switches the box's icon between search and clear.
                box.b(typed)
                val wanted = typed.trim().lowercase(Locale.ROOT)
                if (wanted != query.n0()) query.onNext(wanted)
            }
        })
        val side = ThemeUi.dp(context, 12)
        bar.addView(
            box,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { setMargins(side, ThemeUi.dp(context, 4), side, ThemeUi.dp(context, 12)) },
        )
    }

    /** Whether every word of [wanted] (already lowercased) is in [gif]'s link or file name. */
    fun matches(gif: FavoriteGif, wanted: String): Boolean {
        if (wanted.isEmpty()) return true
        val words = wordsOf(gif.url) + " " + wordsOf(gif.src)
        var start = 0
        while (start < wanted.length) {
            var end = wanted.indexOf(' ', start)
            if (end < 0) end = wanted.length
            if (end > start && !words.contains(wanted.substring(start, end))) return false
            start = end + 1
        }
        return true
    }

    /** A link's path, decoded and lowercased, with its separators as spaces. */
    private fun wordsOf(link: String): String {
        val path = try {
            Uri.decode(Uri.parse(link).path ?: link)
        } catch (_: Throwable) {
            link
        }
        val out = StringBuilder(path.length)
        for (c in path.lowercase(Locale.ROOT)) out.append(if (c == '-' || c == '_' || c == '/' || c == '.' || c == '+') ' ' else c)
        return out.toString()
    }
}
