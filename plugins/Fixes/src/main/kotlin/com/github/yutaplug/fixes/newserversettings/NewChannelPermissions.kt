package com.github.yutaplug.fixes.newserversettings

import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import com.aliucord.Logger
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.aliucord.wrappers.PermissionOverwriteWrapper.Companion.allowed
import com.aliucord.wrappers.PermissionOverwriteWrapper.Companion.denied
import com.aliucord.wrappers.PermissionOverwriteWrapper.Companion.id
import com.discord.api.permission.Permission
import com.discord.restapi.RestAPIParams
import com.discord.views.TernaryCheckBox
import com.discord.widgets.channels.permissions.WidgetChannelSettingsEditPermissions
import com.discord.widgets.channels.permissions.WidgetChannelSettingsEditPermissionsModel
import com.discord.widgets.channels.permissions.`WidgetChannelSettingsEditPermissions$permissionCheckboxes$2`
import com.discord.widgets.channels.permissions.`WidgetChannelSettingsEditPermissions$updatePermissionOverwrites$1`
import com.github.yutaplug.fixes.FixPatcher
import com.github.yutaplug.fixes.ThemeUi
import java.util.WeakHashMap

/**
 * The permissions newer than 126.21 on the page for what a role or person may do in a channel. The switches join
 * Discord's own list, so its code sets, watches and saves them. Pin Messages isn't one of them: Aliucord adds that.
 *
 * Saving there sends only the permissions the page knows, which took away any newer one the channel already had. Those
 * are sent back as they were ([keepUnknown]).
 */
internal class NewChannelPermissions(private val patcher: FixPatcher, private val logger: Logger) {
    /** What a channel lets the page's role or person do, as Discord last told. */
    private class Given(val allowed: Long, val denied: Long)

    /** [neighbor] is the Discord row it goes next to. Two after the same one are in the order they're listed. */
    private class Added(
        val bit: Int,
        val title: String,
        val neighbor: String,
        val above: Boolean = false,
        /** Whether stage channels, which share the voice channels' part of the page, have it. */
        val onStages: Boolean = true,
        val textFor: (Kind) -> String,
    ) {
        val viewId = View.generateViewId()
    }

    private enum class Kind(val place: String) {
        CATEGORY("these channels"),
        FORUM("this channel’s threads"),
        CHANNEL("this channel"),
    }

    private val pages = WeakHashMap<WidgetChannelSettingsEditPermissions, Given>()

    private val companion = WidgetChannelSettingsEditPermissions::class.java.getDeclaredField("Companion").get(null)
    private val bitOf = WidgetChannelSettingsEditPermissions.Companion::class.java
        .getDeclaredMethod("getPermission", Int::class.javaPrimitiveType)
        .apply { isAccessible = true }

    fun start() {
        patcher.patch(
            WidgetChannelSettingsEditPermissions::class.java.getDeclaredMethod("onViewBound", View::class.java),
            PreHook { call ->
                try {
                    addTo(call.args[0] as View)
                } catch (e: Throwable) {
                    logger.error("Couldn't add the newer permissions to a channel's page", e)
                }
            },
        )
        // Which permission a switch is for.
        patcher.patch(
            bitOf,
            PreHook { call ->
                val id = call.args[0] as Int
                for (added in ADDED) if (added.viewId == id) call.result = 1L shl added.bit
            },
        )
        // The page's list of its switches, made once for each page.
        patcher.patch(
            method(`WidgetChannelSettingsEditPermissions$permissionCheckboxes$2`::class.java, Any::class.java),
            Hook { call ->
                val known = call.result as? List<*> ?: return@Hook
                val page = (call.thisObject as `WidgetChannelSettingsEditPermissions$permissionCheckboxes$2`).`this$0`.view
                val all = ArrayList<Any?>(known)
                for (added in ADDED) page?.findViewById<View>(added.viewId)?.let { all.add(it) }
                call.result = all
            },
        )
        val made = RestAPIParams.ChannelPermissionOverwrites::class.java
        val allow = made.getDeclaredField("allow").apply { isAccessible = true }
        val deny = made.getDeclaredField("deny").apply { isAccessible = true }
        patcher.patch(
            method(`WidgetChannelSettingsEditPermissions$updatePermissionOverwrites$1`::class.java, made),
            Hook { call ->
                val toSave = call.result ?: return@Hook
                val saving = call.thisObject as `WidgetChannelSettingsEditPermissions$updatePermissionOverwrites$1`
                val given = pages[saving.`this$0`] ?: return@Hook
                val known = switchesOf(saving.`this$0`).fold(0L) { bits, row -> bits or bitOf(row) }
                val allowed = keepUnknown(allow.get(toSave) as? Long ?: 0L, given.allowed, known)
                val denied = keepUnknown(deny.get(toSave) as? Long ?: 0L, given.denied, known)
                call.result = if (saving.`$type` == WidgetChannelSettingsEditPermissions.TYPE_ROLE) {
                    RestAPIParams.ChannelPermissionOverwrites.createForRole(saving.`$targetId`, allowed, denied)
                } else {
                    RestAPIParams.ChannelPermissionOverwrites.createForMember(saving.`$targetId`, allowed, denied)
                }
            },
        )
    }

    /** After Discord has set up all switches, also these, for the channel. */
    fun update(screen: WidgetChannelSettingsEditPermissions, model: WidgetChannelSettingsEditPermissionsModel) {
        val page = screen.view ?: return
        val channel = model.channel
        val given = channel.v()?.firstOrNull { it.id == model.targetId }
        pages[screen] = Given(given?.allowed ?: 0L, given?.denied ?: 0L)

        val type = channel.D()
        val kind = when (type) {
            CATEGORY -> Kind.CATEGORY
            FORUM, MEDIA -> Kind.FORUM
            else -> Kind.CHANNEL
        }
        for (added in ADDED) {
            val row = page.findViewById<TernaryCheckBox>(added.viewId) ?: continue
            row.setSubtext(added.textFor(kind))
            row.visibility = if (type == STAGE && !added.onStages) View.GONE else View.VISIBLE
        }
        // It only changes other people's now, since Create Events was split off.
        page.findViewById<TernaryCheckBox>(ThemeUi.resourceId(EVENTS, "id"))
            ?.setSubtext("Allows members to edit and cancel events in ${kind.place}.")
        letAdminsChange(screen, model)
    }

    /**
     * An owner's or admin's permissions are only the ones 126.21 knows, so it takes them for people who don't have the
     * newer ones, and wouldn't let them change those. Also for Aliucord's Pin Messages.
     */
    private fun letAdminsChange(
        screen: WidgetChannelSettingsEditPermissions,
        model: WidgetChannelSettingsEditPermissionsModel,
    ) {
        val mine = when (model) {
            // Nobody can change their own.
            is WidgetChannelSettingsEditPermissionsModel.ModelForUser -> if (model.isMe) return else model.myPermissionsForChannel
            is WidgetChannelSettingsEditPermissionsModel.ModelForRole -> model.myPermissionsForChannel
            else -> return
        }
        if (mine and Permission.ADMINISTRATOR == 0L) return
        for (row in switchesOf(screen)) {
            if (bitOf(row) and Permission.ALL != 0L) continue
            row.isEnabled = true
            row.c()
        }
    }

    /**
     * Closes the pages that are open: they'd go on asking Discord which permission the added switches are for, and it
     * doesn't know.
     */
    fun stop() {
        for (screen in ArrayList(pages.keys)) screen?.appActivity?.finish()
        pages.clear()
    }

    private fun addTo(page: View) {
        val lastBelow = HashMap<String, View>()
        for (added in ADDED) {
            val neighbor = page.findViewById<View>(ThemeUi.resourceId(added.neighbor, "id")) ?: continue
            val list = neighbor.parent as? LinearLayout ?: continue
            val row = TernaryCheckBox(page.context, null)
            row.id = added.viewId
            row.setLabel(added.title)
            // It keeps both texts hidden when they don't come from a layout.
            for (text in TEXTS) row.findViewById<View>(ThemeUi.resourceId(text, "id"))?.visibility = View.VISIBLE
            val at = if (added.above) {
                list.indexOfChild(neighbor)
            } else {
                list.indexOfChild(lastBelow[added.neighbor] ?: neighbor) + 1
            }
            list.addView(
                row,
                at,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
            if (!added.above) lastBelow[added.neighbor] = row
        }
    }

    private fun switchesOf(screen: WidgetChannelSettingsEditPermissions): List<TernaryCheckBox> =
        WidgetChannelSettingsEditPermissions.`access$getPermissionCheckboxes$p`(screen).filterIsInstance<TernaryCheckBox>()

    private fun bitOf(row: View) = bitOf.invoke(companion, row.id) as Long

    /** The one of a lambda's two invoke functions that returns [type]. */
    private fun method(lambda: Class<*>, type: Class<*>) =
        lambda.declaredMethods.first { it.name == "invoke" && it.parameterTypes.isEmpty() && it.returnType == type }

    companion object {
        private const val CATEGORY = 4
        private const val STAGE = 13
        private const val FORUM = 15
        private const val MEDIA = 16

        private const val EVENTS = "channel_permission_events_manage_events"
        private const val VIDEO = "channel_permission_voice_video"
        private const val TTS = "channel_permission_text_send_tts_messages"
        private const val COMMANDS = "channel_permission_use_application_commands"

        private val TEXTS = arrayOf("setting_label", "setting_subtext")

        /** In newer Discord's order and words. */
        private val ADDED = listOf(
            Added(52, "Bypass Slowmode", "channel_permission_text_read_message_history", above = true) {
                "Allows members to send messages in ${channels(it)} without being affected by slowmode."
            },
            Added(46, "Send Voice Messages", TTS) {
                "Allows members to send voice messages in ${channels(it)}. Requires the ‘Attach Files’ permission as well."
            },
            Added(49, "Create Polls", TTS) { "Allows members to create polls in ${channels(it)}." },
            Added(39, "Use Activities", COMMANDS) { "Allows members to use Activities in ${it.place}." },
            Added(50, "Use External Apps", COMMANDS) {
                if (it == Kind.FORUM) {
                    "Allows members to use External Apps in ${it.place}."
                } else {
                    "Allows apps that members have added to their account to post messages in ${it.place}. When disabled, " +
                        "the messages will be private."
                }
            },
            Added(42, "Use Soundboard", VIDEO, onStages = false) {
                val place = if (it == Kind.CATEGORY) "these voice channels" else "this voice channel"
                "Allows members to send sounds from server soundboard in $place."
            },
            Added(45, "Use External Sounds", VIDEO, onStages = false) {
                "Allows members to use sounds from other servers if they’re a Discord Nitro member."
            },
            Added(48, "Set Voice Channel Status", "channel_permission_voice_move_members", onStages = false) {
                "Allows members to create and edit voice channel status."
            },
            Added(44, "Create Events", EVENTS, above = true) { "Allows members to create events in ${it.place}." },
        )

        /** Most texts only tell a category from a channel. */
        private fun channels(kind: Kind) = if (kind == Kind.CATEGORY) kind.place else Kind.CHANNEL.place
    }
}

/** [toSave] with those of the permissions [before] that aren't among the [known] ones. */
internal fun keepUnknown(toSave: Long, before: Long, known: Long) = toSave or (before and known.inv())
