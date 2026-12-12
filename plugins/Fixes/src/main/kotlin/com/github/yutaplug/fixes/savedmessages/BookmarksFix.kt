package com.github.yutaplug.fixes.savedmessages

import android.content.Context
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.Toolbar
import com.aliucord.Utils
import com.aliucord.fragments.ConfirmDialog
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.aliucord.utils.GsonUtils
import com.aliucord.utils.GsonUtils.fromJson
import com.discord.models.message.Message
import com.discord.models.user.CoreUser
import com.discord.widgets.chat.list.actions.WidgetChatListActions
import com.discord.widgets.user.WidgetUserMentions
import com.github.yutaplug.fixes.Fix
import org.json.JSONObject
import rx.Subscription
import rx.subjects.BehaviorSubject
import java.util.Collections
import java.util.WeakHashMap

/**
 * Message bookmarks as newer Discord has them, saved to your account so they match the official apps:
 * - "Bookmark Message" (or "Remove Bookmark") in the message long-press menu;
 * - a bookmark button in Recent Mentions' top bar that switches its list to your bookmarks, shown as real messages
 *   (tap one to jump to it, long-press for its menu). Tap it again for your mentions.
 *
 * Bookmarks and reminders are one record in Discord (a reminder is a bookmark with a due date), so a message with a
 * reminder is bookmarked too, and removing its bookmark removes its reminder.
 */
internal class BookmarksFix :
    Fix(
        "MessageBookmarks",
        "Message bookmarks",
        "Bookmark messages from their long-press menu and see them from Recent Mentions' top bar. Bookmarks are " +
            "saved to your account, like on newer Discord.",
    ) {
    private val rowId = View.generateViewId()
    private val menuItemId = View.generateViewId()
    private val rows = Collections.newSetFromMap(WeakHashMap<View, Boolean>())
    private val toolbars = Collections.newSetFromMap(WeakHashMap<Toolbar, Boolean>())

    /** Recent Mentions screens showing bookmarks, and their message loaders. */
    private val showing = Collections.newSetFromMap(WeakHashMap<WidgetUserMentions, Boolean>())
    private val pausedLoaders = Collections.newSetFromMap(WeakHashMap<Any, Boolean>())

    /** Messages already turned into Discord's model, by their JSON. */
    private val models = WeakHashMap<JSONObject, Message>()

    private val onChange: () -> Unit = { ArrayList(showing).forEach { publish(it) } }

    override fun start(context: Context) {
        SavedUi.pluginResources = resources
        SavedMessages.use(this)
        SavedMessages.addListener(onChange)
        patchMessageMenu()
        patchMentions()
    }

    override fun stop(context: Context) {
        ArrayList(showing).forEach { hideBookmarks(it) }
        showing.clear()
        pausedLoaders.clear()
        SavedMessages.removeListener(onChange)
        SavedMessages.release(this)
        ArrayList(rows).forEach { (it.parent as? ViewGroup)?.removeView(it) }
        rows.clear()
        toolbars.forEach { runCatching { it.menu?.removeItem(menuItemId) } }
        toolbars.clear()
        models.clear()
    }

    // region message menu

    private fun patchMessageMenu() {
        patcher.patch(
            WidgetChatListActions::class.java.getDeclaredMethod("configureUI", WidgetChatListActions.Model::class.java),
            Hook { call ->
                val actions = call.thisObject as WidgetChatListActions
                val model = call.args[0] as WidgetChatListActions.Model
                val channel = model.channel ?: return@Hook
                val message = model.message
                val container = actions.view?.findViewById<LinearLayout>(Utils.getResId("dialog_chat_actions_container", "id"))
                    ?: return@Hook
                val row = SavedUi.addMenuRow(container, rowId, Utils.getResId("dialog_chat_actions_pin", "id")) ?: return@Hook
                rows.add(row)
                val channelId = channel.k()
                val messageId = message.id
                row.visibility = if (message.isLocal || messageId <= 0L) View.GONE else View.VISIBLE
                label(row, channelId, messageId)
                // Bookmarks made on other devices since the list was loaded.
                SavedMessages.refreshInBackground(REFRESH_MAX_AGE_MS) { if (row.isAttachedToWindow) label(row, channelId, messageId) }
                row.setOnClickListener {
                    val activity = actions.activity ?: return@setOnClickListener
                    actions.dismiss()
                    val existing = SavedMessages.get(channelId, messageId)
                    if (existing == null) {
                        val author = message.author?.let { CoreUser(it).username }
                        val preview = message.content?.replace('\n', ' ')?.trim()?.takeIf { it.isNotEmpty() }
                        bookmark(SavedMessage(channelId, messageId, channel.i(), 0L, 0L, author, preview, null))
                    } else if (existing.isReminder) {
                        val dialog = ConfirmDialog()
                        dialog.setTitle("Remove Bookmark")
                            .setDescription("This message has a reminder. Removing its bookmark removes the reminder too.")
                            .setIsDangerous(true)
                            .setOnOkListener {
                                dialog.dismiss()
                                unbookmark(existing)
                            }
                            .show(activity.supportFragmentManager, "FixesRemoveBookmark")
                    } else {
                        unbookmark(existing)
                    }
                }
            },
        )
    }

    private fun label(row: TextView, channelId: Long, messageId: Long) {
        val saved = SavedMessages.get(channelId, messageId) != null
        row.text = if (saved) "Remove Bookmark" else "Bookmark Message"
        val icon = SavedUi.ownDrawable(if (saved) "ic_bookmark_filled_24dp" else "ic_bookmark_24dp")
        // The menu's own icon color, taken from the Reply row it was copied from.
        row.compoundDrawableTintList?.let { icon?.setTintList(it) }
        row.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, null, null, null)
    }

    private fun bookmark(item: SavedMessage) {
        Utils.threadPool.execute {
            val error = try {
                SavedMessages.save(item.channelId, item.messageId, item.guildId, 0L, item)
                // Discord's answer may leave the message out; it's needed to show the bookmark.
                if (SavedMessages.get(item.channelId, item.messageId)?.message == null) SavedMessages.refresh()
                null
            } catch (e: Throwable) {
                e.message ?: "unknown error"
            }
            Utils.mainThread.post { Utils.showToast(if (error == null) "Message bookmarked" else "Couldn't bookmark the message: $error") }
        }
    }

    private fun unbookmark(item: SavedMessage) {
        Utils.threadPool.execute {
            val error = try {
                SavedMessages.remove(item.channelId, item.messageId)
                null
            } catch (e: Throwable) {
                e.message ?: "unknown error"
            }
            Utils.mainThread.post { Utils.showToast(if (error == null) "Bookmark removed" else "Couldn't remove the bookmark: $error") }
        }
    }

    // endregion

    // region Recent Mentions

    private fun patchMentions() {
        // Discord rebuilds the top bar's menu here (also whenever the list updates), so the button is added each time.
        patcher.patch(
            WidgetUserMentions::class.java.getDeclaredMethod("configureToolbar", String::class.java),
            Hook { call -> setUpToolbar(call.thisObject as WidgetUserMentions) },
        )
        // While bookmarks are shown, the mentions loader mustn't load mentions into the list.
        patcher.patch(
            WidgetUserMentions.Model.MessageLoader::class.java.getDeclaredMethod("tryLoad", Function1::class.java),
            PreHook { call -> if (call.thisObject in pausedLoaders) call.result = null },
        )
    }

    private fun setUpToolbar(fragment: WidgetUserMentions) {
        val toolbar = fragment.appActivity?.u ?: return
        val menu = toolbar.menu ?: return
        val on = fragment in showing
        val context = toolbar.context
        val item = menu.findItem(menuItemId) ?: menu.add(Menu.NONE, menuItemId, Menu.NONE, "Bookmarks").apply {
            setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
            // The item's own listener runs before the toolbar's, which only knows Discord's items.
            setOnMenuItemClickListener {
                if (fragment.isAdded) {
                    if (fragment in showing) hideBookmarks(fragment) else showBookmarks(fragment)
                }
                true
            }
        }
        toolbars.add(toolbar)
        item.title = if (on) "Show mentions" else "Bookmarks"
        item.icon = SavedUi.toolbarTint(context, SavedUi.ownDrawable(if (on) "ic_bookmark_filled_24dp" else "ic_bookmark_24dp"), on)
        // The mention filter doesn't apply to bookmarks.
        menu.findItem(Utils.getResId("menu_user_mentions_filter", "id"))?.isVisible = !on
        if (on) {
            if (isEmbedded(fragment)) fragment.setActionBarTitle("Bookmarks") else fragment.setActionBarSubtitle("Bookmarks")
        }
    }

    private fun showBookmarks(fragment: WidgetUserMentions) {
        val loader = loaderOf(fragment) ?: return
        showing.add(fragment)
        pausedLoaders.add(loader)
        // A mentions load still on its way would replace the bookmarks.
        (field(loader, "loadSubscription") as? Subscription)?.unsubscribe()
        publish(fragment)
        setUpToolbar(fragment)
        SavedMessages.refreshInBackground(REFRESH_MAX_AGE_MS) { ok ->
            if (fragment !in showing) return@refreshInBackground
            if (!ok) {
                Utils.showToast("Couldn't load your bookmarks: ${SavedMessages.lastError ?: "unknown error"}")
            } else if (SavedMessages.all().none { it.message != null }) {
                Utils.showToast("No bookmarks yet. Long-press a message and pick Bookmark Message.")
            }
        }
    }

    private fun hideBookmarks(fragment: WidgetUserMentions) {
        showing.remove(fragment)
        val loader = loaderOf(fragment) ?: return
        pausedLoaders.remove(loader)
        // Mentions are loaded again from the start: the server or filter may have changed meanwhile.
        try {
            (field(loader, "mentions") as? MutableList<*>)?.clear()
            setField(loader, "loadBeforeMessageId", null)
            val fresh = WidgetUserMentions.Model.MessageLoader.LoadingState()
            setField(loader, "mentionsLoadingState", fresh)
            @Suppress("UNCHECKED_CAST")
            (loader.mentionsLoadingStateSubject as BehaviorSubject<Any>).onNext(fresh)
            WidgetUserMentions.Model.MessageLoader::class.java
                .getDeclaredMethod("tryLoad\$default", WidgetUserMentions.Model.MessageLoader::class.java, Function1::class.java, Integer.TYPE, Any::class.java)
                .invoke(null, loader, null, 1, null)
        } catch (e: Throwable) {
            logger.error("Couldn't show mentions again", e)
        }
        if (fragment.isAdded) setUpToolbar(fragment)
    }

    /** Shows the bookmarks in [fragment]'s list, through its mentions loader, so Discord draws them like mentions. */
    private fun publish(fragment: WidgetUserMentions) {
        val loader = loaderOf(fragment) ?: return
        val messages = ArrayList<Message>()
        for (item in SavedMessages.all()) toModel(item.message)?.let { messages.add(it) }
        val state = WidgetUserMentions.Model.MessageLoader.LoadingState(!SavedMessages.loaded, false, messages)
        @Suppress("UNCHECKED_CAST")
        (loader.mentionsLoadingStateSubject as BehaviorSubject<Any>).onNext(state)
    }

    private fun toModel(json: JSONObject?): Message? {
        json ?: return null
        models[json]?.let { return it }
        return try {
            val api = GsonUtils.gsonRestApi.fromJson(json.toString(), com.discord.api.message.Message::class.java)
            Message(api).also { models[json] = it }
        } catch (e: Throwable) {
            logger.error("Couldn't read a bookmarked message", e)
            null
        }
    }

    private fun loaderOf(fragment: WidgetUserMentions): WidgetUserMentions.Model.MessageLoader? =
        field(fragment, "mentionsLoader") as? WidgetUserMentions.Model.MessageLoader

    private fun isEmbedded(fragment: WidgetUserMentions): Boolean = try {
        WidgetUserMentions::class.java.getDeclaredMethod("isEmbedded").apply { isAccessible = true }.invoke(fragment) as Boolean
    } catch (_: Throwable) {
        false
    }

    private fun field(target: Any, name: String): Any? = try {
        target.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(target)
    } catch (_: Throwable) {
        null
    }

    private fun setField(target: Any, name: String, value: Any?) {
        target.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(target, value)
    }

    // endregion

    private companion object {
        const val REFRESH_MAX_AGE_MS = 60_000L
    }
}
