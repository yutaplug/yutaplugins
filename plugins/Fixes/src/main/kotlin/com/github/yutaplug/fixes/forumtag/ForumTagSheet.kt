package com.github.yutaplug.fixes.forumtag

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.fragment.app.FragmentManager
import com.aliucord.Http
import com.aliucord.Utils
import com.aliucord.utils.IOUtils
import com.aliucord.views.Button
import com.aliucord.widgets.BottomSheet
import com.aliucord.wrappers.ChannelWrapper
import com.discord.stores.StoreStream
import com.discord.views.CheckedSetting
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

        // The title of Discord's channel and thread sheets.
        val header = LayoutInflater.from(context)
            .inflate(Utils.getResId("widget_channels_list_item_thread_actions", "layout"), linearLayout, false)
            .findViewById<TextView>(Utils.getResId("channels_list_item_thread_actions_title", "id"))
        (header.parent as? ViewGroup)?.removeView(header)
        header.text = if (threadId != 0L) "Change Tags" else "Tags"
        addView(header)

        for (tag in tags) {
            val id = tag.c()
            val label = listOfNotNull(tag.b(), tag.d()).joinToString(" ")
            val box = Utils.createCheckedSetting(context, CheckedSetting.ViewType.CHECK, label, null)
            box.isChecked = id in picked
            box.setOnCheckedListener { checked ->
                if (!checked) {
                    picked.remove(id)
                } else if (picked.size >= MAX_TAGS) {
                    box.isChecked = false
                    Utils.showToast("A post can have up to $MAX_TAGS tags")
                } else {
                    picked.add(id)
                }
            }
            addView(box)
        }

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
