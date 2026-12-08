package com.github.yutaplug.fixes.forumbrowse

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.fragment.app.FragmentManager
import com.aliucord.Utils
import com.aliucord.views.Button
import com.aliucord.widgets.BottomSheet
import com.discord.views.CheckedSetting

/**
 * Picks the tags a forum's posts are narrowed to, applied as they're ticked: posts with any of them, or with all
 * of them when "Match all tags" is on. Its only argument is the forum, so Android can recreate it.
 */
class ForumTagFilterSheet : BottomSheet() {
    override fun onViewCreated(view: View, bundle: Bundle?) {
        super.onViewCreated(view, bundle)
        val context = requireContext()
        val forumId = arguments?.getLong(FORUM) ?: 0L
        val host = ForumBrowseFix.sheetHost
        val tags = host?.tagsOf(forumId).orEmpty()
        if (host == null || tags.isEmpty()) {
            dismissAllowingStateLoss()
            return
        }
        val filter = host.filterOf(forumId)
        val picked = LinkedHashSet<Long>()
        filter?.tags?.let { picked.addAll(it) }
        var matchAll = filter?.matchAll == true
        // Tags the forum no longer has don't count.
        val known = HashSet<Long>()
        for (tag in tags) known.add(tag.c())
        picked.retainAll(known)

        // The title of Discord's channel and thread sheets.
        val header = LayoutInflater.from(context)
            .inflate(Utils.getResId("widget_channels_list_item_thread_actions", "layout"), linearLayout, false)
            .findViewById<TextView>(Utils.getResId("channels_list_item_thread_actions_title", "id"))
        (header.parent as? ViewGroup)?.removeView(header)
        header.text = context.getString(Utils.getResId("forum_tags", "string"))
        addView(header)

        val all = Utils.createCheckedSetting(
            context,
            CheckedSetting.ViewType.SWITCH,
            "Match all tags",
            "Show posts that have every tag you pick, instead of any of them",
        )
        all.isChecked = matchAll
        all.setOnCheckedListener { checked ->
            matchAll = checked
            if (picked.isNotEmpty()) host.setTags(forumId, picked, matchAll)
        }
        addView(all)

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
                    Utils.showToast("You can pick up to $MAX_TAGS tags")
                    return@setOnCheckedListener
                } else {
                    picked.add(id)
                }
                host.setTags(forumId, picked, matchAll)
            }
            addView(box)
        }

        addView(
            Button(context).apply {
                text = "Show all posts"
                setOnClickListener {
                    picked.clear()
                    host.setTags(forumId, picked, matchAll)
                    dismissAllowingStateLoss()
                }
            },
        )
    }

    companion object {
        /** The most tags Discord's search takes. */
        private const val MAX_TAGS = 20
        private const val FORUM = "forum_id"

        fun open(manager: FragmentManager, forumId: Long) {
            ForumTagFilterSheet().apply {
                arguments = Bundle().apply { putLong(FORUM, forumId) }
            }.show(manager, "ForumTagFilter")
        }
    }
}
