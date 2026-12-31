package com.github.yutaplug.fixes.fakenitro

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.View
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Http
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.aliucord.utils.ChannelUtils
import com.discord.api.sticker.BaseSticker
import com.discord.api.sticker.StickerFormatType
import com.discord.api.sticker.StickerPartial
import com.discord.utilities.icon.IconUtils
import com.discord.utilities.stickers.StickerUtils
import com.discord.views.sticker.StickerView
import com.discord.widgets.channels.list.items.ChannelListItemPrivate
import com.discord.widgets.channels.memberlist.adapter.ChannelMembersListAdapter
import com.discord.widgets.chat.list.entries.MessageEntry
import com.discord.widgets.user.profile.UserProfileHeaderViewModel
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixAction
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.WeakHashMap
import java.util.regex.Pattern

/**
 * Avatar decorations from Decor (decor.fieryflames.dev) for people without one from Discord.
 *
 * Aliucord draws Discord's: its core plugin puts a view for them over every avatar, and hides it for people who have
 * none. Those views are used here, right after it's done with them. Decor has no list to download, only answers for up
 * to so many people at once, so the people on screen are gathered for a moment and asked for together.
 *
 * Rows are only set up on the main thread, and everything here is only used there.
 */
internal class DecorFix :
    Fix(
        "FakeDecor",
        "Decor avatar decorations",
        "Shows the avatar decorations people picked in Decor, a database made by its community, when they have none " +
            "from Discord. Only people who use Decor see them. Its website gets the user IDs of the people you see, " +
            "and your IP address. You can pick your own in its options. Needs avatar decorations to be on in Aliucord's Decorations plugin, as they are by default.",
    ) {
    override val fixActions
        get() = listOf(
            FixAction("Choose your decoration", "Pick one of Decor's own decorations to wear. Asks you to sign in to Decor the first time.") {
                openDecor(it)
            },
            DatabaseGuide.joinServer("Decor", "dXp2SdxDcP", "News about new decorations, and help."),
        )

    override fun optionsPreview(context: Context): View = DatabaseGuide.view(
        context,
        "How it works" to
            "Decor is a website where people pick an avatar decoration for their Discord account. Fixes asks it about " +
            "the people you see, and shows theirs in chat, the member list, DMs and profiles. Moving ones only move " +
            "in profiles. A decoration from Discord always comes first, and people without Decor don't see these.",
        "How to get your own" to
            "Tap Choose your decoration and sign in with your Discord account. Then pick one of Decor's sets, and it's " +
            "yours right away. Decor also takes pictures of your own, but sending one in isn't possible from here: use " +
            "the Decor plugin in Vencord on a computer. Once it's accepted, it's in the list here too.",
    )

    /** Someone's decoration as Decor answered, or null for none. */
    private class Answer(val asset: String?, val at: Long)

    private val answers = object : LinkedHashMap<Long, Answer>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Answer>?) = size > MOST_KEPT
    }

    /** The people to ask for next. */
    private val wanted = LinkedHashSet<Long>()

    /** The decoration views waiting for an answer, and for whom. */
    private val waiting = WeakHashMap<View, Long>()
    private val handler = Handler(Looper.getMainLooper())
    private val ask = Runnable { askNext() }
    private var asking = false
    private var decorationId = 0

    override fun start(context: Context) {
        current = this
        val folder = "com.aliucord.coreplugins.decorations.avatar"
        decorationId = Class.forName("$folder.AvatarDecoratorKt").getDeclaredField("decoId").apply { isAccessible = true }.getInt(null)
        val decorator = Class.forName("$folder.AvatarDecorator")
        fun after(name: String, inProfile: Boolean = false, userOf: (Any?) -> Long?) {
            patcher.patch(
                decorator.declaredMethods.first { it.name == name },
                Hook { call ->
                    val row = call.args[0]
                    val view = (if (row is RecyclerView.ViewHolder) row.itemView else row as View)
                        .findViewById<View>(decorationId) ?: return@Hook
                    waiting.remove(view)
                    // Shown by Aliucord: they have one from Discord.
                    val hasOwn = view.visibility == View.VISIBLE
                    if (hasOwn && !inProfile) return@Hook
                    val userId = userOf(call.args[1]) ?: return@Hook
                    if (inProfile) decorateProfile(view, userId, hasOwn) else decorate(view, userId)
                },
            )
        }
        after("onMessageConfigure") { entry ->
            val message = (entry as MessageEntry).message
            if (message.webhookId != null) null else message.author?.id
        }
        after("onMembersListConfigure") { (it as ChannelMembersListAdapter.Item.Member).userId }
        after("onDMsListConfigure") { ChannelUtils.getDMRecipient((it as ChannelListItemPrivate).channel)?.id }
        after("onProfileHeaderConfigure", inProfile = true) { (it as UserProfileHeaderViewModel.ViewState.Loaded).user.id }

        patcher.patch(
            StickerUtils::class.java.getDeclaredMethod(
                "getCDNAssetUrl",
                BaseSticker::class.java,
                Int::class.javaObjectType,
                Boolean::class.javaPrimitiveType,
            ),
            PreHook { call -> (call.args[0] as? DecorSticker)?.let { call.result = addressOf(it.asset) } },
        )
    }

    override fun stop(context: Context) {
        current = null
        handler.removeCallbacks(ask)
        wanted.clear()
        waiting.clear()
        answers.clear()
    }

    /** On a profile, the labels ([SourceLabelsFix]) can switch between Discord's decoration and Decor's. */
    private fun decorateProfile(view: View, userId: Long, hasOwn: Boolean) {
        val switched = ProfileSources.isSwitched(ProfilePart.DECORATION, userId)
        if (!hasOwn) {
            if (!switched) decorate(view, userId)
            return
        }
        // Without the labels nobody needs to know whether they have one from Decor too.
        if (!ProfileSources.hasLabels) return
        val answer = known(userId)
        if (answer == null) {
            want(userId)
        } else if (switched && answer.asset != null) {
            view.visibility = View.INVISIBLE
            show(view, answer.asset)
        }
    }

    private fun decorate(view: View, userId: Long) {
        val answer = known(userId)
        if (answer != null) {
            answer.asset?.let { show(view, it) }
            return
        }
        waiting[view] = userId
        want(userId)
    }

    private fun known(userId: Long): Answer? = answers[userId]?.takeIf { System.currentTimeMillis() - it.at < KEPT_MS }

    private fun want(userId: Long) {
        if (wanted.add(userId) && wanted.size == 1 && !asking) handler.postDelayed(ask, GATHER_MS)
    }

    private fun show(view: View, asset: String) {
        // Aliucord leaves an unused one invisible. A gone one was hidden with its avatar (Compact messages).
        if (view.visibility != View.INVISIBLE) return
        try {
            when (view) {
                // Profiles, where it moves. Without the "a_" it's a still picture, which is all the lists show.
                is StickerView -> view.d(DecorSticker(asset), 0)
                is SimpleDraweeView -> IconUtils.setIcon(view, addressOf(asset.removePrefix("a_")))
                else -> return
            }
            view.visibility = View.VISIBLE
        } catch (e: Throwable) {
            logger.error("Couldn't show a decoration from Decor", e)
        }
    }

    private fun askNext() {
        if (!started || wanted.isEmpty()) return
        val people = wanted.take(MOST_AT_ONCE)
        wanted.removeAll(people)
        asking = true
        Utils.threadPool.execute {
            val found = try {
                fetch(people)
            } catch (e: Throwable) {
                logger.warn("Couldn't ask Decor for decorations: $e")
                null
            }
            handler.post { answered(people, found) }
        }
    }

    private fun answered(people: List<Long>, found: Map<Long, String>?) {
        asking = false
        if (!started) return
        // After a failure they count as having none for a few minutes, so a site that's down isn't asked all the time.
        val at = System.currentTimeMillis() - if (found == null) KEPT_MS - RETRY_MS else 0L
        for (id in people) answers[id] = Answer(found?.get(id), at)
        for (entry in ArrayList(waiting.entries)) {
            val view = entry.key ?: continue
            val answer = answers[entry.value] ?: continue
            waiting.remove(view)
            answer.asset?.let { show(view, it) }
        }
        if (found != null) for (id in found.keys) ProfileSources.arrived(id)
        if (wanted.isNotEmpty()) handler.postDelayed(ask, GATHER_MS)
    }

    /** {"user id": "asset" or null, ...}, with only the people it knows. */
    private fun fetch(people: List<Long>): Map<Long, String> {
        val ids = JSONArray()
        for (id in people) ids.put(id.toString())
        val answer = Http.Request("$SITE/api/users?ids=${URLEncoder.encode(ids.toString(), "UTF-8")}").use { request ->
            val response = request.execute()
            if (!response.ok()) throw IllegalStateException("It answered ${response.statusCode}")
            JSONObject(response.text())
        }
        val out = HashMap<Long, String>()
        for (id in people) {
            val asset = answer.opt(id.toString()) as? String ?: continue
            if (ASSET.matcher(asset).matches()) out[id] = asset
        }
        return out
    }

    /** A decoration as a sticker, which is how Aliucord shows them in profiles. Discord keeps its file by [d]. */
    private class DecorSticker(val asset: String) : BaseSticker {
        /** Discord's APNG player shows nothing at all for a picture that doesn't move, as most of Decor's don't. */
        override fun a(): StickerFormatType = if (asset.startsWith("a_")) StickerFormatType.APNG else StickerFormatType.PNG

        override fun b(): String = ".png"

        override fun c(): StickerPartial = StickerPartial(d(), a(), "")

        override fun d(): Long = asset.removePrefix("a_").take(15).toLongOrNull(16) ?: asset.hashCode().toLong()
    }

    companion object {
        const val SITE = "https://decor.fieryflames.dev"
        private const val GATHER_MS = 400L
        private const val KEPT_MS = 4 * 60 * 60_000L
        private const val RETRY_MS = 5 * 60_000L
        private const val MOST_AT_ONCE = 50
        private const val MOST_KEPT = 2000
        val ASSET: Pattern = Pattern.compile("\\w{1,80}")

        private var current: DecorFix? = null

        /** You picked [asset] (main thread): shown the next time a row with you is set up. */
        fun changed(userId: Long, asset: String?) {
            val fix = current ?: return
            fix.answers[userId] = Answer(asset, System.currentTimeMillis())
        }

        /** Shows [userId]'s decoration in [view], an invisible picture, once it's known (main thread). */
        fun wear(view: SimpleDraweeView, userId: Long) {
            current?.decorate(view, userId)
        }

        /** [userId]'s decoration from Decor, if they have one, the fix is on and it was asked for already (main thread). */
        fun decorationOf(userId: Long): String? = current?.known(userId)?.asset

        fun addressOf(asset: String) = "https://ugc.decor.fieryflames.dev/$asset.png"
    }
}
