package com.github.yutaplug.fixes.serversettings

import android.content.Context
import android.graphics.Color
import android.text.TextUtils
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.RelativeLayout
import android.widget.TextView
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.fragments.ConfirmDialog
import com.aliucord.utils.RxUtils.subscribe
import com.discord.stores.StoreStream
import com.discord.utilities.guilds.RoleUtils
import com.discord.views.TernaryCheckBox
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.channellist.ChannelListParts
import com.github.yutaplug.fixes.onboarding.PickRow
import com.github.yutaplug.fixes.serverlinks.ServerPages
import rx.Subscription

/**
 * The roles, members and channels that can or can't use an app's commands, or one [command] of it: a card for each kind,
 * with the switch of three buttons Discord's channel permissions have. Its middle one takes the override away. Changes
 * are saved a moment after the last one, like newer Discord only those that leave you able to use the command.
 */
internal class OverrideEditor(private val context: Context, private val app: AppCommands, private val command: ServerCommand?) {
    private val logger = Logger("Fixes/ServerSettingsFix")
    private val targets = CommandTargets(app.guildId)

    /** What's shown, by [CommandOverride.key]. Those set to the middle button stay listed, with null. */
    private val edited = LinkedHashMap<String, CommandOverride?>()
    private val ids = HashMap<String, Pair<Long, Int>>()

    private var open = true
    private var saving = false
    private val saveLater = Runnable { save() }

    /** Members with an override that Discord hasn't loaded yet. */
    private val awaited = HashSet<Long>()
    private var members: Subscription? = null

    val view = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    init {
        reset()
    }

    /** Saves what's left. Nothing is shown afterwards but a message when that fails. */
    fun close() {
        open = false
        members?.unsubscribe()
        members = null
        Utils.mainThread.removeCallbacks(saveLater)
        save()
    }

    private fun savedOverrides(): Map<String, CommandOverride> =
        command?.overrides ?: CommandRules.ofApp(app.guildId, app.overrides)

    /** Back to what Discord has. */
    private fun reset() {
        edited.clear()
        for (override in savedOverrides().values) put(override)
        show()
    }

    private fun put(override: CommandOverride) {
        edited[override.key] = override
        ids[override.key] = override.id to override.type
    }

    private fun wanted(): List<CommandOverride> = edited.values.filterNotNull()

    // region what's shown

    private fun show() {
        view.removeAllViews()
        val people = ArrayList<String>()
        val channels = ArrayList<String>()
        for (key in edited.keys) {
            val (id, type) = ids.getValue(key)
            if (targets.nameOf(id, type) == null) {
                if (type == CommandRules.USER) awaited.add(id)
                continue
            }
            (if (type == CommandRules.CHANNEL) channels else people).add(key)
        }
        val usable = usable(wanted())
        val nobody = if (command == null) null else "This command has no overrides for roles or members."
        val nowhere = if (command == null) null else "This command has no overrides for channels."
        section("Roles & members", sorted(people), nobody, usable, false)
        section("Channels", sorted(channels), nowhere, usable, true)
        askForMembers()
    }

    /** Roles in the server's order with everyone first, then members by name; all channels first, then by name. */
    private fun sorted(keys: List<String>): List<String> {
        val roles = targets.roles()
        return keys.sortedWith(
            Comparator { a, b ->
                val (id, type) = ids.getValue(a)
                val (otherId, otherType) = ids.getValue(b)
                val first = targets.isEveryone(id, type) || targets.isAllChannels(id, type)
                val otherFirst = targets.isEveryone(otherId, otherType) || targets.isAllChannels(otherId, otherType)
                when {
                    type != otherType -> type.compareTo(otherType)
                    first != otherFirst -> if (first) -1 else 1
                    type == CommandRules.ROLE -> RoleUtils.getROLE_COMPARATOR().compare(roles[id], roles[otherId])
                    else -> (targets.nameOf(id, type) ?: "").compareTo(targets.nameOf(otherId, otherType) ?: "", true)
                }
            },
        )
    }

    private fun section(title: String, keys: List<String>, none: String?, usable: Boolean, channels: Boolean) {
        view.addView(ServerPages.header(context, title))
        if (keys.isEmpty() && none != null) view.addView(ServerPages.note(context, none))
        val card = PickRow.card(context)
        for (key in keys) {
            card.addView(overrideRow(key, usable))
            card.addView(line())
        }
        val add = PickRow(context, if (channels) "Add channels" else "Add roles or members", "")
        add.check.visibility = View.GONE
        add.icon.setImageDrawable(
            PickRow.discordIcon(context, "ic_add_24dp", ThemeUi.color(context, "colorInteractiveNormal", Color.LTGRAY)),
        )
        CommandTargets.fade(!usable, add.icon, add.title)
        add.view.setOnClickListener { if (usable) openPicker(channels) else Utils.showToast(noAccess()) }
        card.addView(add.view)
        view.addView(card)
    }

    /** Like the select menu rows' own line, from the names on. */
    private fun line() = View(context).apply {
        setBackgroundColor(ThemeUi.color(context, "colorPrimaryDivider", Color.DKGRAY))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, ThemeUi.dp(context, 1) / 4))
            .apply { marginStart = ThemeUi.dp(context, TEXT_START_DP) }
    }

    private fun overrideRow(key: String, usable: Boolean): View {
        val (id, type) = ids.getValue(key)
        val name = targets.nameOf(id, type) ?: ""
        val row = TernaryCheckBox(context, null)
        // The switch keeps both texts hidden when they don't come from a layout.
        row.setLabel(name)
        val label = row.findViewById<TextView>(Utils.getResId("setting_label", "id"))
        label.visibility = View.VISIBLE
        label.maxLines = 1
        label.ellipsize = TextUtils.TruncateAt.END
        val detail = targets.detailOf(id, type)
        if (detail.isNotEmpty() && detail != name) {
            row.setSubtext(detail)
            row.findViewById<View>(Utils.getResId("setting_subtext", "id")).visibility = View.VISIBLE
        }

        val icon = SimpleDraweeView(context)
        targets.showIcon(icon, id, type)
        val size = ThemeUi.dp(context, ICON_DP)
        val side = ThemeUi.dp(context, SIDE_DP)
        row.addView(
            icon,
            RelativeLayout.LayoutParams(size, size).apply {
                marginStart = side
                addRule(RelativeLayout.ALIGN_PARENT_START)
                addRule(RelativeLayout.CENTER_VERTICAL)
            },
        )
        val texts = label.parent as View
        texts.setPaddingRelative(ThemeUi.dp(context, TEXT_START_DP), texts.paddingTop, texts.paddingEnd, texts.paddingBottom)

        // An app's own overrides for everyone and all channels are always there.
        if (command == null && (targets.isEveryone(id, type) || targets.isAllChannels(id, type))) {
            row.findViewById<View>(Utils.getResId("ternary_check_neutral", "id")).visibility = View.GONE
        }
        select(row, key)

        val locked = if (usable) targets.lockOf(id, type) else noAccess()
        if (locked == null) {
            var restoring = false
            row.setOnSwitchStatusChangedListener { status ->
                if (!restoring && !change(key, name, status)) {
                    restoring = true
                    select(row, key)
                    restoring = false
                }
            }
        } else {
            // Discord's own cover over a switch that can't be changed, without its color, which custom themes don't have.
            val cover = row.findViewById<View>(Utils.getResId("setting_disabled_overlay", "id"))
            cover.background = null
            cover.visibility = View.VISIBLE
            cover.setOnClickListener { Utils.showToast(locked) }
            CommandTargets.fade(true, icon, texts, row.findViewById(Utils.getResId("checkboxes_container", "id")))
        }
        return row
    }

    private fun select(row: TernaryCheckBox, key: String) {
        val override = edited[key]
        when {
            override == null -> row.d()
            override.allowed -> row.f()
            else -> row.e()
        }
    }

    private fun noAccess() = if (command == null) {
        "You can't change this, as you aren't allowed to use this app's commands"
    } else {
        "You can't change this, as you aren't allowed to use this command"
    }

    // endregion

    // region changing it

    private fun usable(overrides: Collection<CommandOverride>): Boolean {
        val own = overrides.associateBy { it.key }
        return if (command == null) app.youCanUse(own, null, null) else app.youCanUse(CommandRules.ofApp(app.guildId, app.overrides), command, own)
    }

    /** Returns false when it would lock you out, which Discord doesn't allow. */
    private fun change(key: String, name: String, status: Int): Boolean {
        val (id, type) = ids.getValue(key)
        val before = edited[key]
        val now = if (status == NEUTRAL) null else CommandOverride(id, type, status == ALLOWED)
        if (before?.allowed == now?.allowed) return true
        if (now != null && before == null && wanted().size >= CommandRules.MOST) {
            Utils.showToast(FULL)
            return false
        }
        edited[key] = now
        if (!usable(wanted())) {
            edited[key] = before
            explainLockout(name, type, now == null)
            return false
        }
        saveSoon()
        return true
    }

    private fun explainLockout(name: String, type: Int, removing: Boolean) {
        val activity = ChannelListParts.activityOf(context) ?: return
        val dialog = ConfirmDialog()
        dialog.setTitle("Pretty sure you don't want to do this")
            .setDescription(
                when {
                    removing && type == CommandRules.USER ->
                        "Without this, you would lose access yourself. Allow a role you have or @everyone first."
                    removing -> "Without the permission for $name, you would lose access yourself. Allow another role you have or yourself first."
                    else -> "Denying $name would take away your own access too. Allow another role you have or yourself first."
                },
            )
            .setOnOkListener { dialog.dismiss() }
            .show(activity.supportFragmentManager, "FixesCommandLockout")
    }

    private fun openPicker(channels: Boolean) {
        val room = CommandRules.MOST - wanted().size
        if (room <= 0) {
            Utils.showToast(FULL)
            return
        }
        // What was set to the middle button can be picked again.
        val taken = wanted().mapTo(HashSet()) { it.key }
        Utils.openPageWithProxy(
            context,
            OverridePickerPage(app.guildId, channels, taken, room) { picked ->
                if (open && picked.isNotEmpty()) {
                    for (override in picked) put(override)
                    show()
                    saveSoon()
                }
            },
        )
    }

    private fun saveSoon() {
        Utils.mainThread.removeCallbacks(saveLater)
        Utils.mainThread.postDelayed(saveLater, SAVE_DELAY_MS)
    }

    private fun save() {
        val wanted = wanted()
        // While one save is on its way, the next one waits for its answer.
        if (saving || CommandRules.same(wanted, savedOverrides().values)) return
        saving = true
        app.save(command, wanted) { error ->
            saving = false
            if (error == null) {
                // Only what changed since: Discord's answer may leave something out, which would be sent forever.
                if (!CommandRules.same(wanted(), wanted)) save()
                return@save
            }
            Utils.showToast("Couldn't save the permissions of ${command?.title ?: app.appName}: $error", true)
            if (open) {
                Utils.mainThread.removeCallbacks(saveLater)
                reset()
            }
        }
    }

    // endregion

    /** Members Discord hasn't loaded are asked for once, and shown when they arrive. */
    private fun askForMembers() {
        if (awaited.isEmpty() || members != null) return
        try {
            StoreStream.getGatewaySocket().requestGuildMembers(app.guildId, null, ArrayList(awaited))
            members = StoreStream.getGuilds().observeComputed(app.guildId).subscribe {
                Utils.mainThread.post { membersCame() }
            }
        } catch (e: Throwable) {
            logger.warn("Couldn't ask for members: $e")
        }
    }

    private fun membersCame() {
        if (!open || awaited.isEmpty()) return
        val users = StoreStream.getUsers().users
        if (awaited.none { users.containsKey(it) }) return
        awaited.clear()
        show()
    }

    private companion object {
        const val SAVE_DELAY_MS = 1_000L
        const val ICON_DP = 24
        const val SIDE_DP = 16
        const val TEXT_START_DP = 56

        // TernaryCheckBox's states; the one that denies is -1.
        const val ALLOWED = 1
        const val NEUTRAL = 0

        const val FULL = "You can't add more, ${CommandRules.MOST} is the most Discord allows"
    }
}
