package com.github.yutaplug.fixes.messageapps

import android.content.Context
import android.graphics.drawable.Drawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.api.interaction.InteractionStateUpdate
import com.discord.stores.StoreApplicationInteractions
import com.discord.stores.StoreStream
import com.discord.widgets.chat.list.actions.WidgetChatListActions
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.slashcommands.CommandIndex
import java.io.File
import b.a.a.d.a as UserActionsDialog

/**
 * Apps' message and user commands, from newer Discord, which 126.21 never had: an Apps row in a message's menu lists
 * the message commands usable in that channel, and one in a profile's ⋮ menu the user commands ([AppsSheet]). In
 * servers, DMs and group DMs, from the server's apps, a bot's DM, a group DM's apps and the apps installed to your
 * account, as the slash command picker finds them ([CommandIndex]).
 */
internal class MessageAppsFix :
    Fix(
        "MessageApps",
        "Message apps",
        "Adds Apps to the message menu and to the ⋮ menu of profiles, to use apps' message and user commands, like " +
            "newer Discord. Works in servers, DMs and group DMs, also with apps added to your account.",
    ) {
    private val groupOption = FixOption(
        "messageAppsGroupActions",
        "Group apps' actions",
        "Apps with two or more actions show as one row that opens to list them, instead of one row per action.",
        true,
    )

    override val fixOptions get() = listOf(groupOption)

    private val messageRowId = View.generateViewId()
    private val userRowId = View.generateViewId()

    override fun start(context: Context) {
        // The same saved copies the slash command picker keeps, so apps show even when Discord can't be reached.
        CommandIndex.start(File(context.cacheDir, "SlashCommands"))

        patcher.patch(
            WidgetChatListActions::class.java.getDeclaredMethod("configureUI", WidgetChatListActions.Model::class.java),
            Hook { call ->
                try {
                    messageRow(call.thisObject as WidgetChatListActions, call.args[0] as WidgetChatListActions.Model)
                } catch (e: Throwable) {
                    logger.error("Couldn't add Apps to the message menu", e)
                }
            },
        )

        patcher.patch(
            UserActionsDialog::class.java.getDeclaredMethod("onViewBound", View::class.java),
            Hook { call ->
                try {
                    userRow(call.thisObject as UserActionsDialog, call.args[0] as View)
                } catch (e: Throwable) {
                    logger.error("Couldn't add Apps to the profile menu", e)
                }
            },
        )

        // The gateway tells how each interaction went (by nonce); Discord's store does nothing visible for ours.
        patcher.patch(
            StoreApplicationInteractions::class.java.getDeclaredMethod("handleInteractionFailure", InteractionStateUpdate::class.java),
            Hook { call -> AppInteraction.failed((call.args[0] as InteractionStateUpdate).b()) },
        )
        patcher.patch(
            StoreApplicationInteractions::class.java.getDeclaredMethod("handleInteractionSuccess", InteractionStateUpdate::class.java),
            Hook { call -> AppInteraction.succeeded((call.args[0] as InteractionStateUpdate).b()) },
        )
    }

    override fun stop(context: Context) {}

    // region message menu

    private fun messageRow(menu: WidgetChatListActions, model: WidgetChatListActions.Model) {
        val list = menu.view?.findViewById<LinearLayout>(Utils.getResId("dialog_chat_actions_container", "id")) ?: return
        val row = list.findViewById<TextView>(messageRowId) ?: newMessageRow(list) ?: return
        val message = model.message
        val channel = model.channel
        // Only a message Discord has: not one still sending, failed, or only on this device.
        val usable = channel != null && !message.isLocal && message.id > 0
        row.visibility = if (usable) View.VISIBLE else View.GONE
        if (!usable) return
        row.setOnClickListener {
            val activity = menu.activity ?: return@setOnClickListener
            menu.dismiss()
            val preview = message.content?.replace('\n', ' ')?.trim() ?: ""
            val target = AppTarget(CommandIndex.MESSAGE_COMMAND, message.id, channel.k(), channel.i(), preview)
            AppsSheet(target, isOptionOn(groupOption)).show(activity.supportFragmentManager, "FixesMessageApps")
        }
    }

    /** A copy of the menu's Reply row, with the apps icon, placed before Mark Unread (or last). */
    private fun newMessageRow(list: LinearLayout): TextView? {
        val context = list.context
        val template = LayoutInflater.from(context).inflate(Utils.getResId("widget_chat_list_actions", "layout"), null) as ViewGroup
        val row = template.findViewById<TextView>(Utils.getResId("dialog_chat_actions_reply", "id")) ?: return null
        (row.parent as ViewGroup).removeView(row)
        row.id = messageRowId
        row.text = "Apps"
        // The menu's icons are tinted with ?attr/colorInteractiveNormal.
        val icon = appsIcon()?.apply { setTint(ThemeUi.color(context, "colorInteractiveNormal", 0xFFB9BBBE.toInt())) }
        row.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, null, null, null)
        val before = list.findViewById<View>(Utils.getResId("dialog_chat_actions_mark_unread", "id"))
        list.addView(row, if (before == null) list.childCount else list.indexOfChild(before))
        return row
    }

    // endregion

    // region profile menu

    private fun userRow(dialog: UserActionsDialog, root: View) {
        val args = dialog.arguments ?: return
        val userId = args.getLong("com.discord.intent.extra.EXTRA_USER_ID", 0L)
        // User commands are used in a channel: the one the profile was opened from. From elsewhere (the friends
        // list) there's none, so there's no row.
        val channelId = args.getLong("com.discord.intent.extra.EXTRA_CHANNEL_ID", 0L)
        if (userId == 0L || channelId == 0L) return
        val row = root.findViewById<TextView>(userRowId) ?: newUserRow(root) ?: return
        row.setOnClickListener {
            val activity = dialog.activity ?: return@setOnClickListener
            dialog.dismiss()
            val guildId = StoreStream.getChannels().getChannel(channelId)?.i() ?: 0L
            val name = StoreStream.getUsers().users[userId]?.username ?: ""
            val target = AppTarget(CommandIndex.USER_COMMAND, userId, channelId, guildId, name)
            AppsSheet(target, isOptionOn(groupOption)).show(activity.supportFragmentManager, "FixesUserApps")
        }
    }

    /** A copy of the ⋮ menu's Remove Friend row, with the apps icon, before Block. */
    private fun newUserRow(root: View): TextView? {
        val anchor = root.findViewById<View>(Utils.getResId("user_actions_dialog_block_item", "id")) ?: return null
        val container = anchor.parent as? ViewGroup ?: return null
        val template = LayoutInflater.from(root.context).inflate(Utils.getResId("user_actions_dialog", "layout"), null) as ViewGroup
        val row = template.findViewById<TextView>(Utils.getResId("user_actions_dialog_remove_friend_item", "id")) ?: return null
        (row.parent as ViewGroup).removeView(row)
        row.id = userRowId
        row.text = "Apps"
        row.visibility = View.VISIBLE
        // This menu's icons are per-theme drawables: white at 60% in the dark themes, #4f545c at 60% in the light one.
        val light = try {
            StoreStream.getUserSettingsSystem().theme == "light"
        } catch (_: Throwable) {
            false
        }
        val icon = appsIcon()?.apply { setTint(if (light) 0x994f545c.toInt() else 0x99ffffff.toInt()) }
        row.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, null, null, null)
        container.addView(row, container.indexOfChild(anchor))
        return row
    }

    // endregion

    /** Fixes' own apps icon (126.21 has none), white until tinted. */
    private fun appsIcon(): Drawable? {
        val own = resources ?: return null
        val id = own.getIdentifier("ic_apps_24dp", "drawable", "com.github.yutaplug.fixes")
        return if (id == 0) null else ResourcesCompat.getDrawable(own, id, null)?.mutate()
    }
}
