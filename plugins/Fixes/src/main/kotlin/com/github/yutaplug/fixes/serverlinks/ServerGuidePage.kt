package com.github.yutaplug.fixes.serverlinks

import android.graphics.Color
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.fragments.SettingsPage
import com.aliucord.utils.RxUtils.subscribe
import com.discord.stores.StoreStream
import com.discord.utilities.channel.ChannelSelector
import com.discord.utilities.images.MGImages
import com.github.yutaplug.fixes.CaptchaRequests
import com.github.yutaplug.fixes.OpenActivities
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.channellist.ChannelListParts
import com.github.yutaplug.fixes.markdown.GameSheet
import com.github.yutaplug.fixes.onboarding.PickRow
import com.github.yutaplug.fixes.onboarding.emojiImage
import com.lytefast.flexinput.R
import org.json.JSONObject
import rx.Subscription
import java.util.regex.Matcher
import java.util.regex.Pattern

/**
 * A server's Server Guide (docs.discord.food: New Member Welcome Object): its welcome message, the things it asks new
 * members to do, with those you did ticked, and its resource channels.
 *
 * Run by Aliucord's page proxy, so it keeps its own [open] flag.
 */
internal class ServerGuidePage(private val guildId: Long) : SettingsPage() {
    private val logger = Logger("Fixes/ServerGuide")
    private var open = false

    private class Guide(val welcome: JSONObject?, val done: Set<Long>)

    override fun onViewBound(view: View) {
        super.onViewBound(view)
        open = true
        ServerPages.prepare(linearLayout)
        setActionBarTitle("Server Guide")
        StoreStream.getGuilds().getGuild(guildId)?.name?.let { setActionBarSubtitle(it) }
        val status = ServerPages.note(linearLayout.context, "Loading the guide…")
        addView(status)
        ServerPages.load(
            { load() },
            { guide -> if (open) show(guide, status) },
            { e ->
                logger.error("Couldn't load the guide of server $guildId", e)
                if (open) status.text = "Couldn't load the guide: ${e.message}"
            },
        )
    }

    override fun onDestroyView() {
        open = false
        super.onDestroyView()
    }

    private fun load(): Guide {
        val welcome = ServerPages.get("/guilds/$guildId/new-member-welcome")?.let { JSONObject(it) }
        val done = HashSet<Long>()
        try {
            val progress = ServerPages.get("/guilds/$guildId/new-member-actions")?.let { JSONObject(it) }?.optJSONObject("channel_actions")
            for (id in progress?.keys() ?: emptyList<String>().iterator()) {
                if (progress?.optJSONObject(id)?.optBoolean("completed") == true) id.toLongOrNull()?.let { done.add(it) }
            }
        } catch (e: Exception) {
            // Only the ticks are missing then.
            logger.warn("Couldn't load what's done of server $guildId's guide: ${e.message}")
        }
        return Guide(welcome, done)
    }

    private fun show(guide: Guide, status: TextView) {
        val context = linearLayout.context
        val welcome = guide.welcome
        if (welcome == null || !welcome.optBoolean("enabled")) {
            status.text = "This server doesn't have a Server Guide."
            return
        }
        linearLayout.removeView(status)

        val message = welcome.optJSONObject("welcome_message")
        val words = ServerPages.text(message, "message").trim()
        if (words.isNotEmpty()) {
            val card = PickRow.card(context)
            val pad = ThemeUi.dp(context, 16)
            card.setPadding(pad, pad, pad, pad)
            card.addView(
                TextView(context, null, 0, R.i.UiKit_TextView).apply {
                    text = MEMBER_NAME.matcher(words).replaceAll(Matcher.quoteReplacement(nameOf(StoreStream.getUsers().me.id)))
                    setTextColor(ThemeUi.color(context, "colorTextNormal", Color.LTGRAY))
                },
            )
            val authors = authors(message)
            if (authors.isNotEmpty()) {
                card.addView(
                    TextView(context, null, 0, R.i.UiKit_TextView_Subtext).apply {
                        text = "From $authors"
                        setPadding(0, ThemeUi.dp(context, 8), 0, 0)
                    },
                )
            }
            addView(card)
        }

        val actions = ServerPages.objects(welcome.optJSONArray("new_member_actions"))
        if (actions.isNotEmpty()) {
            addView(ServerPages.header(context, "Get Started"))
            addView(card(actions) { action -> actionRow(action, ServerPages.id(action, "channel_id") in guide.done) })
        }
        val resources = ServerPages.objects(welcome.optJSONArray("resource_channels"))
        if (resources.isNotEmpty()) {
            addView(ServerPages.header(context, "Resources"))
            addView(card(resources) { resource -> row(resource, "resource-channels").also { it.check.visibility = View.GONE } })
        }
    }

    private fun card(items: List<JSONObject>, make: (JSONObject) -> PickRow): LinearLayout {
        val card = PickRow.card(linearLayout.context)
        for (item in items) {
            val row = make(item)
            row.lineShown = item !== items.last()
            card.addView(row.view)
        }
        return card
    }

    private fun actionRow(action: JSONObject, done: Boolean): PickRow {
        val row = row(action, "new-member-actions")
        row.check.isChecked = done
        row.check.contentDescription = if (done) "Done" else "Not done yet"
        val channelId = ServerPages.id(action, "channel_id")
        row.view.setOnClickListener {
            if (goTo(channelId) && !done) {
                if (action.optInt("action_type") == ACTION_CHAT) GuideProgress.waitForMessage(guildId, channelId) else GuideProgress.complete(guildId, channelId)
            }
        }
        return row
    }

    /** An action or resource: its icon or emoji, title and description, opening its channel. [images] is its CDN path. */
    private fun row(item: JSONObject, images: String): PickRow {
        val context = linearLayout.context
        val row = PickRow(context, ServerPages.text(item, "title"), ServerPages.text(item, "description"))
        row.title.maxLines = 3
        val channelId = ServerPages.id(item, "channel_id")
        val icon = ServerPages.text(item, "icon")
        val emoji = item.optJSONObject("emoji")
        val image = if (icon.isNotEmpty()) {
            "https://cdn.discordapp.com/$images/$channelId/$icon.png?size=64"
        } else {
            emojiImage(context, ServerPages.id(emoji, "id"), ServerPages.text(emoji, "name"), emoji?.optBoolean("animated") == true)
        }
        if (image != null) {
            MGImages.setImage(row.icon, image)
        } else {
            row.icon.setImageDrawable(
                PickRow.ownIcon(GameSheet.fixResources, "ic_server_guide", ThemeUi.color(context, "colorInteractiveNormal", Color.LTGRAY)),
            )
        }
        row.view.setOnClickListener { goTo(channelId) }
        return row
    }

    /** False when you can't see the channel. */
    private fun goTo(channelId: Long): Boolean {
        val context = linearLayout.context
        if (StoreStream.getChannels().getChannel(channelId) == null) {
            Utils.showToast("You can't see this channel")
            return false
        }
        ChannelSelector.getInstance().findAndSet(context, channelId)
        ChannelListParts.activityOf(context)?.finish()
        return true
    }

    private fun authors(message: JSONObject?): String {
        val ids = message?.optJSONArray("author_ids") ?: return ""
        val names = ArrayList<String>()
        var i = 0
        while (i < ids.length()) ids.optString(i++).toLongOrNull()?.let { id -> nameOf(id).takeIf { it.isNotEmpty() }?.let { names.add(it) } }
        return names.joinToString(", ")
    }

    /** Someone's name in this server, or nothing if the app doesn't know them. */
    private fun nameOf(userId: Long): String =
        StoreStream.getGuilds().getMember(guildId, userId)?.nick ?: StoreStream.getUsers().users[userId]?.username ?: ""

    private companion object {
        const val ACTION_CHAT = 1
        val MEMBER_NAME: Pattern = Pattern.compile("\\[@username]")
    }
}

/**
 * Ticks off a guide's actions, which Discord leaves to the app: opening the channel does one, and sending a message in
 * it the other kind. For that one only the channel you went to from the guide is watched, until you wrote there.
 */
internal object GuideProgress {
    private val logger = Logger("Fixes/ServerGuide")
    private var watch: Subscription? = null

    fun complete(guildId: Long, channelId: Long) {
        CaptchaRequests.send({ OpenActivities.front() }, logger, "/guilds/$guildId/new-member-action/$channelId", "POST", JSONObject()) { _, error ->
            if (error != null) logger.warn("Couldn't tick off the guide's action: $error")
        }
    }

    /** Main thread. */
    fun waitForMessage(guildId: Long, channelId: Long) {
        stop()
        val me = StoreStream.getUsers().me.id
        val newest = StoreStream.getMessagesMostRecent().mostRecentIds[channelId] ?: 0L
        var sent = false
        watch = StoreStream.getMessages().observeMessagesForChannel(channelId).subscribe {
            val messages = this
            if (sent || messages == null || messages.none { it.id > newest && !it.isLocal && it.author?.id == me }) return@subscribe
            sent = true
            complete(guildId, channelId)
            Utils.mainThread.post { stop() }
        }
    }

    fun stop() {
        watch?.unsubscribe()
        watch = null
    }
}
