package com.github.yutaplug.fixes.reactionsheet

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.aliucord.Http
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.utils.GsonUtils
import com.aliucord.utils.GsonUtils.fromJson
import com.aliucord.widgets.BottomSheet
import com.discord.api.message.reaction.MessageReaction
import com.discord.api.message.reaction.MessageReactionEmoji
import com.discord.api.user.User
import com.discord.stores.StoreApplicationInteractions
import com.discord.stores.StoreStream
import com.discord.utilities.icon.IconUtils
import com.discord.utilities.images.MGImages
import com.discord.utilities.textprocessing.node.EmojiNode
import com.discord.views.ReactionView
import com.discord.widgets.emoji.WidgetEmojiSheet
import com.discord.widgets.user.usersheet.WidgetUserSheet
import com.facebook.drawee.view.SimpleDraweeView
import com.aliucord.utils.RxUtils.subscribe
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.profilestyles.ProfileStylesFix
import com.github.yutaplug.fixes.squareavatars.AvatarShape
import com.github.yutaplug.fixes.superreactions.BurstCounts
import com.github.yutaplug.fixes.superreactions.BurstLook
import com.github.yutaplug.fixes.superreactions.BurstTally
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.lytefast.flexinput.R
import org.json.JSONArray
import org.json.JSONObject
import rx.Subscription

/**
 * Who reacted to a message, like newer Discord's reactions sheet: a row of the message's reactions as tabs (super
 * reactions first, in their colors, then the normal ones), and under it the people of the picked one, in the rows of
 * Discord's own reactions screen. Tapping the open emoji (or holding any) shows its emoji sheet, tapping someone opens
 * their profile; the ✕ removes a reaction (yours, or anyone's with Manage Messages).
 */
internal class ReactionsSheet(
    private val channelId: Long = 0L,
    private val messageId: Long = 0L,
    private val startKey: String? = null,
    private val startSuper: Boolean = false,
    private val tall: Boolean = false,
) : BottomSheet() {
    private val logger = Logger("Fixes/ReactionsSheet")

    /** One tab: an emoji's normal or super reactions. */
    private class Tab(val emoji: MessageReactionEmoji, val isSuper: Boolean, var count: Int, val tally: BurstTally?) {
        var chip: ReactionView? = null
    }

    private val tabs = ArrayList<Tab>()
    private var picked: Tab? = null
    private lateinit var list: LinearLayout
    private lateinit var status: TextView

    @Volatile private var open = false

    /** Bumped for each tab picked, so pages of an older tab are dropped. */
    private var generation = 0

    /** The channel's server (0 in DMs), read once. */
    private val serverId by lazy { guildId() }

    /** A person's name and picture in the list. */
    private class Shown(val name: TextView, val picture: SimpleDraweeView?, val user: User?)

    /**
     * People shown before Discord had their server member (big servers only load members on demand): their role
     * color, style and server avatar are put on once the member arrives ([askForMembers]). Rows of this sheet only.
     */
    private val unstyled = HashMap<Long, Shown>()
    private var members: Subscription? = null

    override fun onViewCreated(view: View, bundle: Bundle?) {
        super.onViewCreated(view, bundle)
        if (channelId == 0L) {
            // Android brought the sheet back without what it was for (after the app was closed in the background).
            dismiss()
            return
        }
        open = true
        val context = requireContext()
        if (tall) linearLayout.minimumHeight = tallHeight()
        readTabs()
        addView(tabStrip(context))
        status = TextView(context, null, 0, R.i.UiKit_Settings_Item_SubText).apply { background = null }
        addView(status)
        list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        addView(list)
        val first = tabs.firstOrNull { it.emoji.c() == startKey && it.isSuper == startSuper }
            ?: tabs.firstOrNull { it.emoji.c() == startKey }
            ?: tabs.firstOrNull()
        if (first == null) status.text = "No reactions" else pick(first)
    }

    override fun onResume() {
        super.onResume()
        if (!tall || channelId == 0L) return
        // A sheet opens at most this high (Material's 16:9 rule). In wide windows, like a phone on its side, that's
        // less than the taller size, so there it opens fully.
        val window = resources.displayMetrics
        if (window.heightPixels - window.widthPixels * 9 / 16 < tallHeight()) {
            setBottomSheetState(BottomSheetBehavior.STATE_EXPANDED)
        }
    }

    /** The least height of the taller sheet: newer Discord's covers a bit over half of the screen. */
    private fun tallHeight(): Int = (resources.displayMetrics.heightPixels * TALL_SHARE).toInt()

    /** Whether the sheet was pulled up all the way, so it stays like that when another emoji is picked. */
    private var pulledUp = false

    /** The sheet itself, around this fragment's view. */
    private fun sheetView(): View? = view?.parent as? View

    /** Whether all of [sheet] shows without pulling it up. Material's rule for how high a sheet opens. */
    private fun fits(sheet: View): Boolean {
        val window = sheet.parent as? View ?: return false
        return sheet.height <= Math.max(ThemeUi.dp(sheet.context, 64), window.height - window.width * 9 / 16)
    }

    /** Before the people shown change: remembers how the sheet was left, which only a list too long for it tells. */
    private fun rememberPulledUp() {
        val sheet = sheetView() ?: return
        if (sheet.height == 0 || fits(sheet)) return
        pulledUp = BottomSheetBehavior.from(sheet).state == BottomSheetBehavior.STATE_EXPANDED
    }

    /**
     * Before people are added: any touch on a sheet that fits makes Material count it as expanded, so it filled the
     * screen once a long list came. It's set back to collapsed, unless it was pulled up or sheets always open fully
     * (Open menus fully).
     */
    private fun keepFromFilling() {
        val sheet = sheetView() ?: return
        if (pulledUp || !fits(sheet)) return
        val behavior = BottomSheetBehavior.from(sheet)
        if (behavior.state == BottomSheetBehavior.STATE_EXPANDED && !behavior.skipCollapsed) {
            behavior.state = BottomSheetBehavior.STATE_COLLAPSED
        }
    }

    override fun onDestroyView() {
        open = false
        members?.unsubscribe()
        members = null
        unstyled.clear()
        super.onDestroyView()
    }

    // region tabs

    /** The message's reactions: super ones first, then normal ones, each by count (like Discord's screen). */
    private fun readTabs() {
        val reactions = try {
            StoreStream.getMessages().getMessage(channelId, messageId)?.reactionsMap?.values?.toList()
        } catch (e: Throwable) {
            logger.error("Couldn't read the message's reactions", e)
            null
        } ?: return
        val tallies = BurstCounts.of(messageId) ?: emptyMap()
        val supers = ArrayList<Tab>()
        val normals = ArrayList<Tab>()
        for (reaction in reactions) {
            val tally = tallies[reaction.b().c()]
            if (tally != null) supers.add(Tab(reaction.b(), true, tally.count, tally))
            val normal = reaction.a() - (tally?.count ?: 0)
            if (normal > 0) normals.add(Tab(reaction.b(), false, normal, null))
        }
        tabs.addAll(supers.sortedByDescending { it.count })
        tabs.addAll(normals.sortedByDescending { it.count })
    }

    /** The tabs, as Discord's own reaction chips in a row that scrolls sideways. */
    private fun tabStrip(context: Context): View {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            val side = ThemeUi.dp(context, 12)
            setPadding(side, ThemeUi.dp(context, 16), side, ThemeUi.dp(context, 8))
        }
        for (tab in tabs) {
            val chip = ReactionView(context, null)
            val padding = ThemeUi.dp(context, 8)
            chip.setPadding(padding, chip.paddingTop, padding, chip.paddingBottom)
            chip.gravity = Gravity.CENTER
            // Like newer Discord: tapping the emoji that's already open shows what it is (Discord's emoji sheet).
            chip.setOnClickListener { if (tab === picked) openEmojiSheet(tab.emoji) else pick(tab) }
            chip.setOnLongClickListener {
                openEmojiSheet(tab.emoji)
                true
            }
            row.addView(
                chip,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ThemeUi.dp(context, 32)).apply {
                    marginEnd = ThemeUi.dp(context, 6)
                },
            )
            tab.chip = chip
        }
        return HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        }
    }

    /** Draws a tab: picked is Discord's "reacted" look (or the outline, for super reactions). */
    private fun draw(tab: Tab) {
        val chip = tab.chip ?: return
        val isPicked = tab === picked
        chip.a(MessageReaction(Math.max(tab.count, 0), tab.emoji, isPicked), messageId, true)
        chip.background = if (tab.isSuper) {
            BurstLook.background(chip.context, tab.tally, isPicked)
        } else {
            val attr = Utils.getResId("theme_chat_reaction_background", "attr")
            val value = TypedValue()
            if (attr != 0 && chip.context.theme.resolveAttribute(attr, value, true) && value.resourceId != 0) {
                chip.context.getDrawable(value.resourceId)
            } else {
                null
            }
        }
    }

    private fun pick(tab: Tab) {
        picked = tab
        for (each in tabs) draw(each)
        generation++
        rememberPulledUp()
        list.removeAllViews()
        unstyled.clear()
        status.visibility = View.VISIBLE
        status.text = "Loading…"
        load(tab, generation)
    }

    /**
     * Discord's emoji sheet for a reaction: a custom emoji by its id, a standard one by its first name, which the
     * sheet looks up in Discord's emoji names (a reaction only has the emoji itself).
     */
    private fun openEmojiSheet(emoji: MessageReactionEmoji) {
        val target: EmojiNode.EmojiIdAndType = if (emoji.e()) {
            val id = emoji.b()?.toLongOrNull() ?: return
            EmojiNode.EmojiIdAndType.Custom(id, emoji.a(), emoji.d() ?: "_")
        } else {
            val surrogate = emoji.d() ?: return
            val found = try {
                val bySurrogate = StoreStream.getEmojis().unicodeEmojiSurrogateMap
                // Emojis with a variation selector (U+FE0F) are listed without it.
                bySurrogate[surrogate] ?: bySurrogate[surrogate.replace(0xFE0F.toChar().toString(), "")]
            } catch (e: Throwable) {
                logger.warn("Couldn't look the emoji up: $e")
                null
            }
            if (found == null) {
                Utils.showToast("Couldn't find this emoji")
                return
            }
            EmojiNode.EmojiIdAndType.Unicode(found.firstName)
        }
        try {
            // From Kotlin, `WidgetEmojiSheet.Companion` is the class, not its instance, so the field is read.
            val sheets = WidgetEmojiSheet::class.java.getField("Companion").get(null) as WidgetEmojiSheet.Companion
            sheets.show(parentFragmentManager, target)
        } catch (e: Throwable) {
            logger.error("Couldn't open the emoji sheet", e)
        }
    }

    // endregion

    // region people

    /** Fetches the tab's people page by page (100 at a time, Discord's most), adding each page as it comes. */
    private fun load(tab: Tab, asked: Int) {
        val route = "/channels/$channelId/messages/$messageId/reactions/${Uri.encode(key(tab.emoji))}" +
            "?limit=$PAGE&type=${if (tab.isSuper) 1 else 0}"
        Utils.threadPool.execute {
            var after: String? = null
            var total = 0
            while (true) {
                val page = try {
                    val text = Http.Request.newDiscordRNRequest(route + (after?.let { "&after=$it" } ?: ""), "GET")
                        .use { it.execute().text() }
                    JSONArray(text)
                } catch (e: Throwable) {
                    logger.warn("Couldn't load who reacted: $e")
                    Utils.mainThread.post {
                        if (open && asked == generation && list.childCount == 0) status.text = "Couldn't load who reacted"
                    }
                    return@execute
                }
                val people = ArrayList<JSONObject>()
                var i = 0
                while (i < page.length()) page.optJSONObject(i++)?.let { people.add(it) }
                total += people.size
                val last = people.size < PAGE || total >= MAX_PEOPLE
                Utils.mainThread.post { if (open && asked == generation) show(tab, people, last) }
                if (last || people.isEmpty()) return@execute
                after = people[people.size - 1].optString("id")
            }
        }
    }

    private fun show(tab: Tab, people: List<JSONObject>, last: Boolean) {
        keepFromFilling()
        val before = unstyled.size
        for (person in people) row(tab, person)?.let { list.addView(it) }
        if (unstyled.size > before) askForMembers()
        if (list.childCount == 0) {
            if (last) status.text = "No one reacted with this"
        } else {
            status.visibility = View.GONE
        }
    }

    /** One person, as a row of Discord's reactions screen: avatar, name, and ✕ when it can be removed. */
    private fun row(tab: Tab, person: JSONObject): View? {
        val userId = person.optString("id").toLongOrNull() ?: return null
        val context = list.context
        val row = try {
            LayoutInflater.from(context)
                .inflate(Utils.getResId("widget_manage_reactions_result_user", "layout"), list, false)
        } catch (e: Throwable) {
            logger.error("Couldn't build a row", e)
            return null
        }
        val picture = row.findViewById<SimpleDraweeView>(Utils.getResId("manage_reactions_result_user_avatar", "id"))
        picture?.also(AvatarShape::apply)?.let { MGImages.setImage(it, serverAvatarUrl(userId) ?: avatarUrl(userId, person)) }
        val user = userOf(person)
        row.findViewById<TextView>(Utils.getResId("manage_reactions_result_user_name", "id"))?.let { name ->
            name.text = nameOf(userId, person)
            if (!styleName(name, userId, user)) unstyled[userId] = Shown(name, picture, user)
        }
        row.findViewById<ImageView>(Utils.getResId("manage_reactions_result_remove_reaction", "id"))?.apply {
            val mine = userId == StoreStream.getUsers().me?.id
            if (mine || canManage()) {
                visibility = View.VISIBLE
                setOnClickListener { remove(tab, userId, mine, row) }
            } else {
                visibility = View.GONE
            }
        }
        row.isClickable = true
        row.setBackgroundResource(selectableBackground(context))
        row.setOnClickListener { openProfile(userId, user) }
        return row
    }

    /** The person as Discord's API user, which also carries their display name style. */
    private fun userOf(person: JSONObject): User? = try {
        GsonUtils.gsonRestApi.fromJson(person.toString(), User::class.java)
    } catch (e: Throwable) {
        logger.warn("Couldn't read a user: $e")
        null
    }

    /**
     * Their name in their role's color, like Discord's member list, and with Profile effects' style when that's on.
     * Returns false when it's a server member Discord hasn't loaded yet, so it's styled again once they arrive.
     */
    private fun styleName(name: TextView, userId: Long, user: User?): Boolean {
        val server = serverId
        val member = if (server == 0L) {
            null
        } else {
            try {
                StoreStream.getGuilds().members[server]?.get(userId)
            } catch (_: Throwable) {
                null
            }
        }
        if (member != null) {
            member.nick?.takeIf { it.isNotEmpty() }?.let { name.text = it }
            // Opaque black is Discord's "no role color".
            if (member.color != NO_COLOR) name.setTextColor(member.color)
        }
        ProfileStylesFix.paintName(name, user, userId, server)
        return server == 0L || member != null
    }

    /** Asks Discord's gateway for the members whose names are still unstyled, and restyles them as they come. */
    private fun askForMembers() {
        val server = serverId
        if (server == 0L) return
        val ids = unstyled.keys.toList()
        try {
            var at = 0
            while (at < ids.size) {
                StoreStream.getGatewaySocket().requestGuildMembers(server, null, ids.subList(at, Math.min(at + PAGE, ids.size)))
                at += PAGE
            }
        } catch (e: Throwable) {
            logger.warn("Couldn't ask for members: $e")
            return
        }
        if (members != null) return
        members = StoreStream.getGuilds().observeComputed(server).subscribe {
            Utils.mainThread.post { if (open) restyle() }
        }
    }

    private fun restyle() {
        if (unstyled.isEmpty()) return
        val known = try {
            StoreStream.getGuilds().members[serverId] ?: return
        } catch (_: Throwable) {
            return
        }
        val iterator = unstyled.entries.iterator()
        while (iterator.hasNext()) {
            val (userId, shown) = iterator.next()
            if (!known.containsKey(userId)) continue
            styleName(shown.name, userId, shown.user)
            if (shown.picture != null) serverAvatarUrl(userId)?.let { MGImages.setImage(shown.picture, it) }
            iterator.remove()
        }
    }

    /**
     * 126.21's profile sheet waits for the user to be in its user store, and someone known only from this list
     * (not in the chat or member list) isn't, so it loaded forever. They're added to the store first (on its own
     * thread), then the profile opens.
     */
    private fun openProfile(userId: Long, user: User?) {
        val fragments = parentFragmentManager
        val show = Runnable {
            try {
                WidgetUserSheet.show(userId, channelId, fragments, guildId().takeIf { it != 0L })
            } catch (e: Throwable) {
                logger.error("Couldn't open the profile", e)
            }
        }
        if (user == null) {
            show.run()
            return
        }
        try {
            val users = StoreStream.getUsers()
            StoreApplicationInteractions.`access$getDispatcher$p`(StoreStream.getInteractions()).schedule {
                users.handleUserUpdated(user)
                Utils.mainThread.post(show)
            }
        } catch (e: Throwable) {
            logger.warn("Couldn't add the user to Discord's store: $e")
            show.run()
        }
    }

    private fun remove(tab: Tab, userId: Long, mine: Boolean, row: View) {
        val who = if (mine) "@me" else userId.toString()
        val route = "/channels/$channelId/messages/$messageId/reactions/${Uri.encode(key(tab.emoji))}/" +
            "${if (tab.isSuper) 1 else 0}/$who"
        Utils.threadPool.execute {
            val ok = try {
                Http.Request.newDiscordRNRequest(route, "DELETE").use { it.execute().ok() }
            } catch (e: Throwable) {
                logger.warn("Couldn't remove the reaction: $e")
                false
            }
            Utils.mainThread.post {
                if (!ok) {
                    Utils.showToast("Couldn't remove the reaction")
                    return@post
                }
                if (!open) return@post
                list.removeView(row)
                tab.count--
                draw(tab)
            }
        }
    }

    // endregion

    private fun guildId(): Long = try {
        StoreStream.getChannels().getChannel(channelId)?.i() ?: 0L
    } catch (_: Throwable) {
        0L
    }

    /** Manage Messages here: needed to remove other people's reactions. */
    private fun canManage(): Boolean = try {
        val permissions = StoreStream.getPermissions().permissionsByChannel[channelId] ?: 0L
        permissions and MANAGE_MESSAGES != 0L
    } catch (_: Throwable) {
        false
    }

    /** Their name here: server nickname, then display name, then username. */
    private fun nameOf(userId: Long, person: JSONObject): String {
        val nick = try {
            StoreStream.getGuilds().getMember(guildId(), userId)?.nick
        } catch (_: Throwable) {
            null
        }
        return nick?.takeIf { it.isNotEmpty() }
            ?: text(person, "global_name").takeIf { it.isNotEmpty() }
            ?: text(person, "username")
    }

    /** Their avatar for this server, or null when they have none here or Discord hasn't loaded their member yet. */
    private fun serverAvatarUrl(userId: Long): String? = try {
        StoreStream.getGuilds().members[serverId]?.get(userId)
            ?.takeIf { it.hasAvatar() }
            ?.let { IconUtils.INSTANCE.getForGuildMember(it, AVATAR_SIZE, false) }
    } catch (_: Throwable) {
        null
    }

    private fun avatarUrl(userId: Long, person: JSONObject): String {
        val avatar = text(person, "avatar")
        return if (avatar.isEmpty()) {
            "https://cdn.discordapp.com/embed/avatars/${(userId shr 22) % 6}.png"
        } else {
            "https://cdn.discordapp.com/avatars/$userId/$avatar.png?size=$AVATAR_SIZE"
        }
    }

    private fun text(item: JSONObject, key: String): String = if (item.isNull(key)) "" else item.optString(key)

    private fun selectableBackground(context: Context): Int {
        val value = TypedValue()
        context.theme.resolveAttribute(android.R.attr.selectableItemBackground, value, true)
        return value.resourceId
    }

    /** How the API names an emoji in a reaction route: `name:id` for a custom emoji, the emoji itself otherwise. */
    private fun key(emoji: MessageReactionEmoji): String =
        if (emoji.e()) "${emoji.d() ?: "_"}:${emoji.b()}" else emoji.d() ?: ""

    private companion object {
        const val TALL_SHARE = 0.55f
        const val PAGE = 100
        const val AVATAR_SIZE = 64
        const val MAX_PEOPLE = 1000
        const val MANAGE_MESSAGES = 8192L
        const val NO_COLOR = -0x1000000
    }
}
