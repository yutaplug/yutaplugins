package com.github.yutaplug.fixes.searchfilters

import com.discord.utilities.search.query.FilterType
import com.discord.utilities.search.query.node.QueryNode
import com.discord.utilities.search.query.node.answer.HasNode
import com.discord.utilities.search.query.node.answer.UserNode
import com.discord.utilities.search.query.node.content.ContentNode
import com.discord.utilities.search.query.node.filter.FilterNode
import com.discord.utilities.search.validation.SearchData
import java.util.Locale

/**
 * Lets from: and mentions: take today's usernames. Discord's parser only sees a person in `name#1234`, so `from:name`
 * was left as text, and someone without a number had to be written as `name#0000`.
 */
internal object PlainUsernames {
    private const val NO_NUMBER = "#0000"

    /**
     * [query], read from [text], with an empty piece at its end when a space follows the answer of a filter there:
     * Discord's parser drops that space. Discord removes the piece again after [resolve].
     */
    fun keepSpace(text: String, query: List<QueryNode>): List<QueryNode> {
        if (text.isEmpty() || !Character.isWhitespace(text[text.length - 1])) return query
        if (query.size < 2 || query[query.size - 2] !is FilterNode || query[query.size - 1] !is ContentNode) return query
        return ArrayList(query).also { it.add(ContentNode("")) }
    }

    /**
     * [query] with each username after from: or mentions: as the person it names, if [data] has them. While it's
     * being typed ([typing]), one at the very end only counts once a space follows it: the longer names that start the
     * same are still suggested until then (see [keepSpace]).
     */
    fun resolve(query: List<QueryNode>, data: SearchData, typing: Boolean): List<QueryNode> {
        var result: ArrayList<QueryNode>? = null
        var i = 1
        while (i < query.size) {
            val node = query[i]
            val type = (query[i - 1] as? FilterNode)?.filterType
            // A HasNode too: someone can be called "image", which the parser reads as an answer to has:.
            if ((type == FilterType.FROM || type == FilterType.MENTIONS) && (node is ContentNode || node is HasNode)) {
                val ended = !typing || i < query.size - 1
                // These are always lowercase, while keyboards like to start with a capital.
                val name = node.text.toString().trim().lowercase(Locale.ROOT)
                if (ended && name.isNotEmpty() && data.getUserId(name, 0) != null) {
                    val changed = result ?: ArrayList(query).also { result = it }
                    changed[i] = UserNode(name, 0)
                }
            }
            i++
        }
        return result ?: query
    }

    /** What to show for [node] in the search box and the recent searches, or null when its number is a real one. */
    fun shown(node: UserNode): String? = if (node.text.toString().endsWith(NO_NUMBER)) node.userName else null
}
