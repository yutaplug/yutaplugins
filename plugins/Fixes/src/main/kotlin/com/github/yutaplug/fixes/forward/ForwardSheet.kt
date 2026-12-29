package com.github.yutaplug.fixes.forward

import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.text.Editable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.constraintlayout.widget.ConstraintLayout
import com.aliucord.Utils
import com.aliucord.widgets.BottomSheet
import com.discord.api.channel.Channel
import com.discord.api.channel.ChannelUtils
import com.discord.stores.StoreChannels
import com.discord.stores.StoreStream
import com.discord.utilities.frecency.FrecencyTracker
import com.discord.utilities.drawable.DrawableCompat
import com.discord.utilities.icon.IconUtils
import com.discord.utilities.images.MGImages
import com.discord.utilities.permissions.PermissionUtils
import com.discord.views.CheckedSetting
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.squareavatars.AvatarPlace
import com.github.yutaplug.fixes.squareavatars.AvatarShape
import com.google.android.material.button.MaterialButton
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.textfield.TextInputLayout
import com.lytefast.flexinput.R

/**
 * Where to forward a message: DMs, group DMs, text channels and threads you can send in, favorites first, then those you opened
 * most recently, then the most recently active. Each row has a star (favorite) and a checkbox, so several can be picked.
 * Built from Discord's own pieces: the share screen's comment and search fields, the invite sheet's button, and the
 * group DM picker's rows.
 */
internal class ForwardSheet(
    private val fix: ForwardFix,
    private val original: ForwardFix.Original,
    private val preview: String,
) : BottomSheet() {
    private class Target(val channel: Channel, val title: String, val place: String?, val icon: String?) {
        val id get() = channel.k()
        val searchText = (title + " " + (place ?: "")).lowercase()
    }

    private val picked = LinkedHashSet<Long>()
    private var all: List<Target> = emptyList()
    private var query = ""
    private var sending = false

    private lateinit var list: LinearLayout
    private lateinit var sendButton: MaterialButton
    private var noteField: TextInputLayout? = null

    override fun onViewCreated(view: View, bundle: Bundle?) {
        super.onViewCreated(view, bundle)
        // Opens all the way up, and one swipe down closes it.
        setBottomSheetCollapsedStateDisabled()
        val context = requireContext()
        addView(
            TextView(context, null, 0, R.i.UiKit_Settings_Item_Header).apply {
                text = "Forward To"
                setPaddingRelative(paddingStart, paddingTop, paddingEnd, 0)
            },
        )
        if (preview.isNotEmpty()) {
            addView(
                TextView(context, null, 0, R.i.UiKit_Settings_Item_SubText).apply {
                    text = preview
                    maxLines = 2
                    background = null
                },
            )
        }

        val share = LayoutInflater.from(context).inflate(Utils.getResId("widget_incoming_share", "layout"), null) as ViewGroup
        noteField = take<TextInputLayout>(share, "external_share_comment")?.apply { hint = "Add an optional message" }
        noteField?.let { addView(it) }
        val search = take<TextInputLayout>(share, "external_share_search")
        if (search != null) {
            // A light grey placeholder in the field itself, like newer Discord (the search style has no floating label).
            search.hint = null
            search.editText?.hint = "Search"
            search.editText?.setHintTextColor(ThemeUi.color(context, "colorTextMuted", 0xff72767d.toInt()))
            val pad = ThemeUi.dp(context, 16)
            search.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { setMargins(pad, 0, pad, ThemeUi.dp(context, 8)) }
            addView(search)
            search.editText?.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    query = s?.toString()?.trim()?.lowercase() ?: ""
                    showList()
                }
            })
        }

        // The same setting as the fix's "Go to the channel" option, so it can be changed right where it matters.
        addView(
            Utils.createCheckedSetting(context, CheckedSetting.ViewType.SWITCH, fix.goThereOption.title, null).apply {
                isChecked = fix.isOptionOn(fix.goThereOption)
                setOnCheckedListener { on -> fix.settings.setBool(fix.goThereOption.key, on) }
            },
        )

        val invite = LayoutInflater.from(context).inflate(Utils.getResId("widget_guild_invite_share_sheet", "layout"), null) as ViewGroup
        sendButton = take<MaterialButton>(invite, "empty_state_share_btn") ?: MaterialButton(context)
        sendButton.setOnClickListener { send() }
        val pad = ThemeUi.dp(context, 16)
        sendButton.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { setMargins(pad, 0, pad, ThemeUi.dp(context, 8)) }
        addView(sendButton)

        list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        addView(list)
        all = targets()
        showList()
        updateButton()
    }

    override fun onStart() {
        super.onStart()
        // As tall as the screen, also when a search leaves only a few rows. The view is in its dialog only from here on.
        val sheet = view?.parent as? View ?: return
        val params = sheet.layoutParams ?: return
        params.height = ViewGroup.LayoutParams.MATCH_PARENT
        sheet.layoutParams = params
    }

    /** [name]'s view in [layout], taken out of it. */
    private fun <T : View> take(layout: ViewGroup, name: String): T? {
        val view = layout.findViewById<T>(Utils.getResId(name, "id")) ?: return null
        (view.parent as? ViewGroup)?.removeView(view)
        return view
    }

    // region choices

    /** Everywhere you can send to: DMs and group DMs, and guild text and announcement channels you can write in. */
    private fun targets(): List<Target> {
        @Suppress("UNCHECKED_CAST")
        val byId = StoreChannels.`access$getChannelsByIdSnapshot$p`(StoreStream.getChannels()) as Map<Long, Channel>
        val channels = byId.values
        val guilds = StoreStream.getGuilds().guilds
        val permissions = StoreStream.getPermissions().permissionsByChannel
        val found = ArrayList<Target>()
        for (channel in channels) {
            when (channel.D()) {
                DM, GROUP_DM -> {
                    val icon = if (channel.D() == DM) {
                        ChannelUtils.a(channel)?.let { IconUtils.getForUser(it) }
                    } else {
                        IconUtils.getForChannel(channel.k(), channel.j(), channel.D(), false, null)
                    }
                    found.add(Target(channel, ChannelUtils.c(channel), null, icon))
                }
                TEXT, NEWS -> {
                    val perms = permissions[channel.k()]
                    if (!PermissionUtils.can(VIEW_CHANNEL, perms) || !PermissionUtils.can(SEND_MESSAGES, perms)) continue
                    val guild = guilds[channel.i()] ?: continue
                    found.add(Target(channel, "#" + channel.p(), guild.name, IconUtils.getForGuild(guild.id, guild.icon)))
                }
            }
        }
        // Threads and forum posts the app knows (the active ones). Their permissions already turn "Send Messages in
        // Threads" (and, for a private thread, being in it) into Send Messages.
        for (thread in activeThreads()) {
            val meta = thread.B()
            if (meta != null && (meta.b() || meta.d())) continue // archived or locked
            val perms = permissions[thread.k()]
            if (!PermissionUtils.can(VIEW_CHANNEL, perms) || !PermissionUtils.can(SEND_MESSAGES, perms)) continue
            val guild = guilds[thread.i()] ?: continue
            val parent = byId[thread.u()]
            val place = if (parent != null) "#" + parent.p() + " · " + guild.name else guild.name
            found.add(Target(thread, thread.p(), place, IconUtils.getForGuild(guild.id, guild.icon)))
        }
        // Where you've been chatting first, most recent first (Discord's own history of the channels you open, as in
        // its quick switcher), then the rest by their latest message: channel and message ids are both snowflakes,
        // so they compare by time.
        val visited = lastVisits()
        found.sortWith(
            Comparator { a, b ->
                val byVisit = (visited[b.id] ?: 0L).compareTo(visited[a.id] ?: 0L)
                if (byVisit != 0) byVisit else Math.max(b.channel.l(), b.channel.k()).compareTo(Math.max(a.channel.l(), a.channel.k()))
            },
        )
        return found
    }

    /**
     * The threads Discord's channel store has (active threads of every server). Kept apart from the channel snapshot
     * and changed on Discord's store thread, so it's copied, again if a change came in during the copy.
     */
    private fun activeThreads(): List<Channel> {
        val store = StoreStream.getChannels()
        var attempt = 0
        while (attempt < 3) {
            attempt++
            try {
                return ArrayList(store.`getThreadsByIdInternal$app_productionGoogleRelease`().values)
            } catch (_: ConcurrentModificationException) {
            } catch (e: Throwable) {
                fix.logger.error("Couldn't list threads to forward to", e)
                return emptyList()
            }
        }
        return emptyList()
    }

    /** When you last opened each channel, from the history Discord keeps of them (`CHANNEL_HISTORY_V3`). */
    private fun lastVisits(): Map<Long, Long> = try {
        val tracker = StoreStream.getChannelsSelected().frecency
        synchronized(tracker) {
            @Suppress("UNCHECKED_CAST")
            val history = FrecencyTracker.`access$getHistory$p`(tracker) as Map<Long, List<Long>>
            val out = HashMap<Long, Long>(history.size)
            for ((channelId, times) in history) {
                var latest = 0L
                for (time in times) if (time > latest) latest = time
                out[channelId] = latest
            }
            out
        }
    } catch (e: Throwable) {
        emptyMap()
    }

    private fun showList() {
        list.removeAllViews()
        val favorites = Favorites.read(fix.settings)
        val matching = all.filter { query.isEmpty() || it.searchText.contains(query) }
        // Favorites, then the rest; picked ones stay visible (if they match) however far down they are.
        val shown = matching.filter { favorites.contains(it.id) } +
            matching.filter { !favorites.contains(it.id) }.let { rest ->
                rest.filter { picked.contains(it.id) } + rest.filter { !picked.contains(it.id) }.take(MAX_ROWS)
            }
        for (target in shown) list.addView(row(target, favorites.contains(target.id)))
        if (shown.isEmpty()) {
            list.addView(
                TextView(requireContext(), null, 0, R.i.UiKit_Settings_Item_SubText).apply { text = "Nothing found" },
            )
        }
    }

    /** The group DM picker's row (avatar, name, checkbox), with a star between the name and the checkbox. */
    private fun row(target: Target, favorite: Boolean): View {
        val context = requireContext()
        val row = LayoutInflater.from(context)
            .inflate(Utils.getResId("group_invite_friends_sheet_item", "layout"), list, false) as ConstraintLayout
        val avatar = row.findViewById<SimpleDraweeView>(Utils.getResId("friends_list_item_avatar", "id"))
        val name = row.findViewById<TextView>(Utils.getResId("friends_list_item_name", "id"))
        val check = row.findViewById<MaterialCheckBox>(Utils.getResId("user_selected_checkbox", "id"))

        avatar?.let {
            // The row's layout makes it round. MGImages.setRoundingParams would undo that: its circle only paints over the
            // corners, in a color it has to be given.
            if (target.icon != null && AvatarShape.isAvatar(target.icon)) AvatarShape.apply(it, AvatarPlace.ELSEWHERE)
            if (target.icon != null) MGImages.setImage(it, target.icon) else it.setImageURI(null as String?)
        }
        name?.text = SpannableStringBuilder(target.title).apply {
            target.place?.let { place ->
                val from = length
                append("  ").append(place)
                setSpan(
                    ForegroundColorSpan(ThemeUi.color(context, "colorTextMuted", Color.GRAY)),
                    from,
                    length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
            }
        }

        if (check != null && name != null) addStar(row, name, check, target, favorite)
        check?.isChecked = picked.contains(target.id)
        check?.setOnCheckedChangeListener { _, on ->
            if (on) picked.add(target.id) else picked.remove(target.id)
            updateButton()
        }
        row.setOnClickListener { check?.toggle() }
        return row
    }

    private fun addStar(row: ConstraintLayout, name: TextView, check: View, target: Target, favorite: Boolean) {
        val context = row.context
        val res = Utils.getResId("ic_emoji_picker_category_favorites_star", "drawable")
        if (res == 0) return
        val tint = if (favorite) STAR_YELLOW else ThemeUi.color(context, "colorInteractiveMuted", Color.GRAY)
        val star = ImageView(context).apply {
            id = View.generateViewId()
            setImageDrawable(DrawableCompat.getDrawable(context, res, tint))
            val pad = ThemeUi.dp(context, 8)
            setPadding(pad, pad, pad, pad)
            contentDescription = if (favorite) "Remove from favorites" else "Add to favorites"
            setOnClickListener {
                Favorites.toggle(fix.settings, target.id)
                showList()
            }
        }
        val size = ThemeUi.dp(context, 40)
        row.addView(
            star,
            ConstraintLayout.LayoutParams(size, size).apply {
                topToTop = ConstraintLayout.LayoutParams.PARENT_ID
                bottomToBottom = ConstraintLayout.LayoutParams.PARENT_ID
                endToStart = check.id
            },
        )
        (name.layoutParams as? ConstraintLayout.LayoutParams)?.let {
            it.endToStart = star.id
            it.endToEnd = ConstraintLayout.LayoutParams.UNSET
            name.layoutParams = it
        }
    }

    // endregion

    private fun updateButton() {
        val count = picked.size
        sendButton.text = when {
            sending -> "Sending…"
            count > 1 -> "Send to $count"
            else -> "Send"
        }
        sendButton.isEnabled = count > 0 && !sending
    }

    private fun send() {
        if (sending || picked.isEmpty()) return
        sending = true
        updateButton()
        val targets = picked.toList()
        val note = noteField?.editText?.text?.toString()?.trim() ?: ""
        val context = requireContext().applicationContext
        Utils.threadPool.execute {
            var failed = 0
            for (channelId in targets) {
                try {
                    fix.send(original, channelId, note)
                } catch (e: Throwable) {
                    failed++
                    fix.logger.error("Could not forward to $channelId", e)
                }
            }
            Utils.mainThread.post {
                val sent = targets.size - failed
                Utils.showToast(
                    when {
                        failed == 0 -> if (sent == 1) "Forwarded" else "Forwarded to $sent"
                        sent == 0 -> "Could not forward the message"
                        else -> "Forwarded to $sent, $failed failed"
                    },
                )
                if (failed == 0) {
                    dismissAllowingStateLoss()
                    // To the first one picked, when several were.
                    if (fix.isOptionOn(fix.goThereOption)) fix.openChannel(context, targets.first())
                } else {
                    sending = false
                    if (isAdded) updateButton()
                }
            }
        }
    }

    private companion object {
        const val DM = 1
        const val GROUP_DM = 3
        const val TEXT = 0
        const val NEWS = 5
        const val VIEW_CHANNEL = 1024L
        const val SEND_MESSAGES = 2048L

        /** Rows shown besides favorites and picked ones; searching finds the rest. */
        const val MAX_ROWS = 40

        /** Discord's yellow, as newer Discord stars its favorites. */
        val STAR_YELLOW = Color.rgb(240, 178, 50)
    }
}

/** Favorite DMs and channels, kept in Fixes' settings as a list of channel ids. */
internal object Favorites {
    private const val KEY = "forwardFavorites"

    fun read(settings: com.aliucord.api.SettingsAPI): Set<Long> =
        settings.getString(KEY, "").split(',').mapNotNull { it.trim().toLongOrNull() }.toSet()

    fun toggle(settings: com.aliucord.api.SettingsAPI, channelId: Long) {
        val now = read(settings).toMutableSet()
        if (!now.remove(channelId)) now.add(channelId)
        settings.setString(KEY, now.joinToString(","))
    }
}
