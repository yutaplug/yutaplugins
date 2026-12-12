package com.github.yutaplug.fixes.forumtag

import android.content.Context
import android.content.ContextWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.graphics.Color
import com.google.android.material.textfield.TextInputLayout
import com.google.android.flexbox.FlexboxLayout
import com.github.yutaplug.fixes.ThemeUi
import com.discord.widgets.home.WidgetHome
import com.discord.widgets.home.WidgetHomeHeaderManager
import com.discord.widgets.home.WidgetHomeModel
import com.discord.databinding.WidgetHomeBinding
import com.discord.stores.StoreChannelsSelected
import androidx.fragment.app.FragmentActivity
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.aliucord.wrappers.ChannelWrapper
import com.discord.api.channel.Channel
import com.discord.api.channel.ForumTag
import com.discord.api.permission.Permission
import com.discord.stores.StoreStream
import com.discord.utilities.color.ColorCompat
import com.discord.utilities.drawable.DrawableCompat
import com.discord.utilities.permissions.PermissionUtils
import com.discord.utilities.error.Error
import com.discord.utilities.rest.RestAPI
import com.discord.utilities.rest.RestAPIAbortMessages
import com.discord.utilities.threads.ThreadUtils
import com.discord.widgets.channels.list.WidgetChannelsListItemThreadActions
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterItemThreadDraftForm
import com.discord.widgets.chat.list.entries.ChatListEntry
import com.discord.widgets.chat.list.entries.ThreadDraftFormEntry
import com.github.yutaplug.fixes.Fix
import okhttp3.Headers
import okhttp3.MediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/**
 * Forum post tags, which 126.21 can't pick:
 *  - a "Tags" row in the new post form opens [ForumTagSheet]; the picked tags are sent with the post,
 *  - "Change Tags" in a post's long-press menu, for its author and for people who can manage threads.
 *
 * 126.21 sends a new post as multipart form fields, which Discord no longer reads tags from; when tags are
 * picked, the post's fields go in a `payload_json` part instead, which Discord then uses for all of them.
 */
internal class ForumTagsFix :
    Fix(
        "ForumTagFix",
        "Forum tags",
        "Lets you pick tags when creating a forum post, and change a post's tags from its long-press menu.",
    ) {
    private val tagRows = WeakHashMap<WidgetChatListAdapterItemThreadDraftForm, WeakReference<LinearLayout>>()
    private val changeRows = WeakHashMap<WidgetChannelsListItemThreadActions, WeakReference<TextView>>()

    private val nameInputId by lazy { Utils.getResId("thread_name_input", "id") }
    private val titleHintId by lazy { Utils.getResId("forum_post_title_placeholder_focused", "string") }
    private val threadNameId by lazy { Utils.getResId("thread_name", "string") }

    override fun start(context: Context) {
        ForumTagSheet.onChanged = Runnable { refreshTagRows() }

        // A new forum post's header says "New Post", like newer Discord, instead of "Create Thread".
        patcher.patch(
            WidgetHomeHeaderManager::class.java.getDeclaredMethod(
                "configure",
                WidgetHome::class.java,
                WidgetHomeModel::class.java,
                WidgetHomeBinding::class.java,
            ),
            Hook { call ->
                val draft = (call.args[1] as WidgetHomeModel).selectedChannel as? StoreChannelsSelected.ResolvedSelectedChannel.ThreadDraft
                    ?: return@Hook
                if (draft.parentChannel.D() != FORUM) return@Hook
                (call.args[0] as WidgetHome).actionBarTitleLayout?.title?.text = "New Post"
            },
        )

        patcher.patch(
            WidgetChatListAdapterItemThreadDraftForm::class.java,
            "onConfigure",
            arrayOf(Int::class.javaPrimitiveType!!, ChatListEntry::class.java),
            Hook { call ->
                val holder = call.thisObject as WidgetChatListAdapterItemThreadDraftForm
                val forum = (call.args[1] as? ThreadDraftFormEntry)?.parentChannel
                bindTagRow(holder, forum)
            },
        )

        patcher.patch(
            RestAPI::class.java,
            "createThreadWithMessage",
            arrayOf(
                Long::class.javaPrimitiveType!!, String::class.java, String::class.java, List::class.java, List::class.java,
                Int::class.javaPrimitiveType!!, Int::class.javaObjectType, Array<MultipartBody.Part>::class.java,
            ),
            PreHook { call -> addTags(call.args) },
        )

        // 126.21 says "network error" for any refusal it has no text for: logs Discord's answer, and shows its message.
        patcher.patch(
            ThreadUtils::class.java,
            "handleThreadCreateError",
            arrayOf(Context::class.java, Error::class.java, Long::class.javaPrimitiveType!!),
            PreHook { call ->
                try {
                    val error = call.args[1] as Error
                    val response = error.response
                    logger.warn(
                        "Creating a post in ${call.args[2]} failed: ${error.type}, code ${response?.code}, " +
                            "\"${response?.message}\", fields ${response?.messages}, body ${error.bodyText}",
                        error.throwable,
                    )
                    val reason = response?.message?.trim().orEmpty()
                    val known = response != null && RestAPIAbortMessages.getAbortCodeMessageResId(response.code) != null
                    if (!known && reason.isNotEmpty() && response?.code != SLOWMODE) {
                        val fields = response?.messages?.values?.flatten().orEmpty().joinToString(" ")
                        Utils.showToast("Couldn't create the post: $reason" + if (fields.isNotEmpty()) " ($fields)" else "")
                        call.result = null
                    }
                } catch (e: Throwable) {
                    logger.error("Couldn't read the post error", e)
                }
            },
        )

        patcher.patch(
            WidgetChannelsListItemThreadActions::class.java,
            "configureUI",
            arrayOf(WidgetChannelsListItemThreadActions.Model::class.java),
            Hook { call ->
                val sheet = call.thisObject as WidgetChannelsListItemThreadActions
                bindChangeRow(sheet, (call.args[0] as WidgetChannelsListItemThreadActions.Model).channel)
            },
        )
    }

    override fun stop(context: Context) {
        patcher.unpatchAll()
        ForumTagSheet.onChanged = null
        ForumTagSheet.drafts.clear()
        for (row in ArrayList(tagRows.values) + ArrayList(changeRows.values)) row.get()?.let { (it.parent as? ViewGroup)?.removeView(it) }
        tagRows.clear()
        changeRows.clear()
    }

    // --- New post ---

    /**
     * A forum's new post form, like newer Discord's: the name field asks for a "Title", and under the form text
     * are the picked tags with a blue "Add Tag" link that opens [ForumTagSheet] (in a thread's form, nothing changes).
     */
    private fun bindTagRow(holder: WidgetChatListAdapterItemThreadDraftForm, forum: Channel?) {
        val root = holder.itemView as? ViewGroup ?: return
        val isForum = forum != null && forum.D() == FORUM
        root.findViewById<TextInputLayout>(nameInputId)?.let { input ->
            val hint = root.context.getString(if (isForum) titleHintId else threadNameId)
            if (input.hint?.toString() != hint) input.hint = hint
        }
        val existing = tagRows[holder]?.get()
        val tags = forum?.let { ChannelWrapper(it).availableTags }
        if (forum == null || tags.isNullOrEmpty()) {
            existing?.visibility = View.GONE
            return
        }
        val box = existing ?: tagBox(root)?.also { box ->
            // Above the divider at the end of the form.
            val divider = root.findViewById<View>(Utils.getResId("divider_stroke", "id"))
            val parent = divider?.parent as? ViewGroup ?: root
            parent.addView(box, if (divider != null) parent.indexOfChild(divider) else parent.childCount)
            tagRows[holder] = WeakReference(box)
        } ?: return
        box.visibility = View.VISIBLE
        box.tag = forum.k()
        fillTagBox(box, forum, tags)
    }

    /** The picked tags (a wrapping row of 126.21's own post tags) and the link under them. */
    private fun tagBox(root: ViewGroup): LinearLayout? {
        val context = root.context
        val picked = FlexboxLayout(context, null).apply { flexWrap = 1 }
        val link = TextView(context, null, 0, com.lytefast.flexinput.R.i.UiKit_TextView_Large).apply {
            setTextColor(ThemeUi.color(context, "colorTextLink", Color.rgb(0x00, 0xA8, 0xFC)))
            val pad = ThemeUi.dp(context, 12)
            setPadding(0, pad, 0, pad)
            setOnClickListener { view ->
                val forumId = (parent as? View)?.tag as? Long ?: return@setOnClickListener
                activityOf(view.context)?.let { ForumTagSheet.open(it.supportFragmentManager, forumId, 0L) }
            }
        }
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, ThemeUi.dp(context, 12), 0, 0)
            addView(picked, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(link, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
    }

    private fun fillTagBox(box: LinearLayout, forum: Channel, tags: List<ForumTag>) {
        val chips = box.getChildAt(0) as? FlexboxLayout ?: return
        val link = box.getChildAt(1) as? TextView ?: return
        val context = box.context
        chips.removeAllViews()
        val gap = ThemeUi.dp(context, 4)
        for (id in ForumTagSheet.drafts[forum.k()].orEmpty()) {
            val tag = tags.firstOrNull { it.c() == id } ?: continue
            val chip = TagChips.postTag(context, tag) ?: continue
            chips.addView(
                chip,
                FlexboxLayout.LayoutParams(
                    ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT),
                ).apply { setMargins(0, gap, gap * 2, gap) },
            )
        }
        chips.visibility = if (chips.childCount == 0) View.GONE else View.VISIBLE
        val required = (ChannelWrapper(forum).flags ?: 0L) and REQUIRE_TAG != 0L
        link.text = when {
            chips.childCount > 0 -> context.getString(Utils.getResId("forum_tag_post_edit", "string"))
            required -> "Add Tag (required)"
            else -> "Add Tag"
        }
    }

    private fun refreshTagRows() {
        for (row in tagRows.values) {
            val box = row.get() ?: continue
            val forum = (box.tag as? Long)?.let { StoreStream.getChannels().getChannel(it) } ?: continue
            fillTagBox(box, forum, ChannelWrapper(forum).availableTags.orEmpty())
        }
    }

    /**
     * When tags were picked, sends the post's fields in one `payload_json` part with its tags, which Discord then
     * reads instead of 126.21's form fields (the files stay their own parts).
     *
     * 126.21 posts to `threads?has_message=true`, which takes the first message's content and stickers at the top
     * level: a nested `message` object is ignored there, and Discord refuses the post as an empty message (50006).
     *
     * The tags argument must stay non-null: `RestAPI.createThreadWithMessage` checks its arguments, and a null made it
     * throw before sending, which 126.21 showed as "network error" (every post in a forum that requires tags).
     */
    private fun addTags(args: Array<Any?>) {
        val forumId = args[0] as Long
        val tags = ForumTagSheet.drafts.remove(forumId)?.takeIf { it.isNotEmpty() } ?: return
        val payload = JSONObject()
            .put("name", args[1] as String?)
            .put("content", args[2] as String? ?: "")
            .put("applied_tags", JSONArray(tags.map { it.toString() }))
            .put("type", args[5] as Int)
        (args[4] as? List<*>)?.takeIf { it.isNotEmpty() }?.let { stickers ->
            payload.put("sticker_ids", JSONArray(stickers.map { it.toString() }))
        }
        (args[6] as Int?)?.let { payload.put("auto_archive_duration", it) }
        val part = MultipartBody.Part.a(
            Headers.j.c("Content-Disposition", "form-data; name=\"payload_json\""),
            RequestBody.create(MediaType.b("application/json"), payload.toString()),
        )
        @Suppress("UNCHECKED_CAST")
        val parts = args[7] as Array<MultipartBody.Part>?
        args[7] = (parts?.toList().orEmpty() + part).toTypedArray()
        logger.info(
            "Creating a post in $forumId: ${tags.size} tags, ${parts?.size ?: 0} files, " +
                "${(args[4] as? List<*>)?.size ?: 0} stickers, payload keys ${payload.keys().asSequence().toList()}",
        )
        // An empty list (never null): no applied_tags form fields, and the argument check passes.
        args[3] = emptyList<Long>()
        Utils.mainThread.post { refreshTagRows() }
    }

    // --- Existing post ---

    private fun bindChangeRow(sheet: WidgetChannelsListItemThreadActions, thread: Channel) {
        val existing = changeRows[sheet]?.get()
        val forum = StoreStream.getChannels().getChannel(ChannelWrapper(thread).parentId)
        val tags = forum?.let { ChannelWrapper(it).availableTags }
        if (forum == null || tags.isNullOrEmpty() || !canChangeTags(thread)) {
            existing?.visibility = View.GONE
            return
        }
        val root = sheet.view as? ViewGroup ?: return
        val row = existing ?: copyRow(root, "widget_channels_list_item_thread_actions", "channels_list_item_thread_actions_edit")?.also { row ->
            val edit = root.findViewById<View>(Utils.getResId("channels_list_item_thread_actions_edit", "id"))
            val parent = edit?.parent as? ViewGroup ?: return
            parent.addView(row, parent.indexOfChild(edit) + 1)
            changeRows[sheet] = WeakReference(row)
        } ?: return
        row.visibility = View.VISIBLE
        row.text = "Change Tags"
        row.setOnClickListener {
            ForumTagSheet.open(sheet.parentFragmentManager, forum.k(), thread.k())
            sheet.dismiss()
        }
    }

    /** Newer Discord: the post's author, or someone who can manage threads in the forum. */
    private fun canChangeTags(thread: Channel): Boolean {
        if (ChannelWrapper(thread).ownerId == StoreStream.getUsers().me.id) return true
        val permissions = StoreStream.getPermissions().permissionsByChannel[ChannelWrapper(thread).parentId]
        return PermissionUtils.can(Permission.MANAGE_THREADS, permissions)
    }

    /** One of Discord's sheet rows (icon, text, padding, ripple), with the edit icon. */
    private fun copyRow(parent: ViewGroup, layout: String, id: String): TextView? {
        val row = LayoutInflater.from(parent.context).inflate(Utils.getResId(layout, "layout"), parent, false)
            .findViewById<TextView>(Utils.getResId(id, "id")) ?: return null
        (row.parent as? ViewGroup)?.removeView(row)
        row.id = View.generateViewId()
        val icon = Utils.getResId("ic_edit_24dp", "drawable")
        if (icon != 0) {
            val tint = ColorCompat.getThemedColor(row.context, Utils.getResId("colorInteractiveNormal", "attr"))
            row.setCompoundDrawablesRelativeWithIntrinsicBounds(DrawableCompat.getDrawable(row.context, icon, tint), null, null, null)
        }
        return row
    }

    private fun activityOf(context: Context): FragmentActivity? {
        var current: Context? = context
        while (current != null && current !is FragmentActivity) current = (current as? ContextWrapper)?.baseContext
        return current as? FragmentActivity
    }

    private companion object {
        /** Forum channel flag: a post needs at least one tag. */
        const val REQUIRE_TAG = 1L shl 4

        /** A forum channel's type. */
        const val FORUM = 15

        /** Slowmode: 126.21 handles it itself (it starts the cooldown). */
        const val SLOWMODE = 20016
    }
}
