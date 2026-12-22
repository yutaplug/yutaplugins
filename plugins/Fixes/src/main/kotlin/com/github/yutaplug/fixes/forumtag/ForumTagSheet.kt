package com.github.yutaplug.fixes.forumtag

import android.os.Bundle
import android.view.View
import androidx.fragment.app.FragmentManager
import com.aliucord.Http
import com.aliucord.Utils
import com.aliucord.utils.IOUtils
import com.aliucord.views.Button
import com.aliucord.widgets.BottomSheet
import com.aliucord.wrappers.ChannelWrapper
import com.discord.stores.StoreStream
import org.json.JSONArray
import org.json.JSONObject

/**
 * Picks a forum post's tags, at most [MAX_TAGS] like newer Discord. For a new post they're kept in [drafts]
 * until it's sent; for an existing post they're saved with `PATCH /channels/{id}` right away. Everything it
 * needs is in its arguments, so Android can recreate it.
 */
class ForumTagSheet : BottomSheet() {
    private val picked = LinkedHashSet<Long>()

    override fun onViewCreated(view: View, bundle: Bundle?) {
        super.onViewCreated(view, bundle)
        val context = requireContext()
        val forumId = arguments?.getLong(FORUM) ?: 0L
        val threadId = arguments?.getLong(THREAD) ?: 0L
        val forum = StoreStream.getChannels().getChannel(forumId)
        val tags = forum?.let { ChannelWrapper(it).availableTags }
        if (tags.isNullOrEmpty()) {
            dismissAllowingStateLoss()
            return
        }
        if (bundle != null) {
            bundle.getLongArray(PICKED)?.let { saved -> for (id in saved) picked.add(id) }
        } else if (threadId != 0L) {
            StoreStream.getChannels().getChannel(threadId)?.let { ChannelWrapper(it).appliedTags }?.let { picked.addAll(it) }
        } else {
            drafts[forumId]?.let { picked.addAll(it) }
        }

        val select = Utils.getResId(if (threadId != 0L) "forum_tag_post_edit" else "forum_tag_post_select", "string")
        addView(TagChips.title(context, linearLayout, if (select != 0) context.getString(select) else "Select Tags"))
        addView(TagChips.subtitle(context, "Tags will be displayed in the order you select them"))
        addView(
            TagChips.group(context, forumId, tags, picked) { id, on ->
                when {
                    !on -> picked.remove(id).let { true }
                    picked.size >= MAX_TAGS -> {
                        Utils.showToast("A post can have up to $MAX_TAGS tags")
                        false
                    }
                    else -> picked.add(id).let { true }
                }
            },
        )

        addView(
            Button(context).apply {
                text = "Save"
                setOnClickListener { save(forumId, threadId) }
            },
        )
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putLongArray(PICKED, picked.toLongArray())
    }

    private fun save(forumId: Long, threadId: Long) {
        val tags = picked.toList()
        dismissAllowingStateLoss()
        if (threadId == 0L) {
            drafts[forumId] = tags
            onChanged?.run()
            return
        }
        Utils.threadPool.execute {
            val error = try {
                val request = Http.Request.newDiscordRequest("/channels/$threadId", "PATCH")
                try {
                    request.setRequestTimeout(15_000)
                    request.setHeader("Content-Type", "application/json")
                    request.executeWithBody(JSONObject().put("applied_tags", JSONArray(tags.map { it.toString() })).toString())
                    val status = request.conn.responseCode
                    if (status / 100 == 2) {
                        null
                    } else {
                        val text = request.conn.errorStream?.let { IOUtils.readAsText(it) } ?: ""
                        try {
                            JSONObject(text).optString("message")
                        } catch (_: Exception) {
                            ""
                        }.ifEmpty { "Discord answered $status" }
                    }
                } finally {
                    request.close()
                }
            } catch (e: Throwable) {
                e.message ?: "Couldn't reach Discord"
            }
            if (error != null) Utils.mainThread.post { Utils.showToast("Couldn't change the tags: $error", true) }
        }
    }

    companion object {
        const val MAX_TAGS = 5
        private const val FORUM = "forum_id"
        private const val THREAD = "thread_id"
        private const val PICKED = "picked"

        /** Tags picked for a new post, by forum, until the post is sent. */
        val drafts = HashMap<Long, List<Long>>()

        /** Called when [drafts] changed, to update the "Tags" row. */
        @Volatile var onChanged: Runnable? = null

        /** For a new post, [threadId] is 0. */
        fun open(manager: FragmentManager, forumId: Long, threadId: Long) {
            ForumTagSheet().apply {
                arguments = Bundle().apply {
                    putLong(FORUM, forumId)
                    putLong(THREAD, threadId)
                }
            }.show(manager, "ForumTags")
        }
    }
}
