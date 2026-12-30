package com.github.yutaplug.fixes.newserversettings.stickers

import android.content.Context
import android.content.res.Resources
import android.graphics.Color
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.fragments.SettingsPage
import com.aliucord.utils.GsonUtils
import com.aliucord.utils.GsonUtils.fromJson
import com.discord.models.user.CoreUser
import com.discord.models.user.User
import com.discord.stores.StoreStream
import com.discord.utilities.icon.IconUtils
import com.discord.utilities.images.MGImages
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.activities.ActivityFiles
import com.github.yutaplug.fixes.channellist.ChannelListParts
import com.github.yutaplug.fixes.newserversettings.ExpressionRights
import com.github.yutaplug.fixes.onboarding.PickRow
import com.github.yutaplug.fixes.serverlinks.ServerPages
import com.github.yutaplug.fixes.serversettings.CommandTargets
import com.github.yutaplug.fixes.squareavatars.AvatarShape
import com.github.yutaplug.fixes.updater.UpdaterUi
import com.lytefast.flexinput.R
import org.json.JSONArray
import org.json.JSONObject

/** A server's stickers, as in newer Discord's app: a button to add one, then a card for each boost level's slots. */
internal class StickersPage(private val guildId: Long, private val own: Resources?) : SettingsPage() {
    private val logger = Logger("Fixes/NewServerSettings")
    private val rights = ExpressionRights.of(guildId)
    private val names = CommandTargets(guildId)
    private var open = false
    private var reading = false

    /** Null until they're loaded. */
    private var stickers: ArrayList<ServerSticker>? = null
    private var list: LinearLayout? = null

    override fun onViewBound(view: View) {
        super.onViewBound(view)
        open = true
        val context = linearLayout.context
        ServerPages.prepare(linearLayout)
        setActionBarTitle(words(context, "guild_settings_stickers", "Stickers"))
        StoreStream.getGuilds().getGuild(guildId)?.name?.let { setActionBarSubtitle(it) }
        if (rights.canCreate) addUpload(context)
        val place = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        addView(place)
        list = place
        if (stickers != null) return show()
        val status = ServerPages.note(context, "Loading stickers…")
        place.addView(status)
        ServerPages.load(
            { ServerPages.objects(JSONArray(ServerPages.get("/guilds/$guildId/stickers") ?: "[]")).map { ServerSticker.read(it) } },
            { found ->
                stickers = ArrayList(found)
                if (open) show()
            },
            { e ->
                logger.error("Couldn't load the stickers", e)
                if (open) status.text = "Couldn't load the stickers: ${e.message}"
            },
        )
    }

    override fun onDestroyView() {
        open = false
        list = null
        super.onDestroyView()
    }

    private fun addUpload(context: Context) {
        addView(ServerPages.header(context, words(context, "guild_sticker_upload_title", "Upload a file")))
        addView(ServerPages.note(context, "File should be APNG, JPG, PNG, or GIF (512KB max)"))
        val side = ThemeUi.dp(context, 12)
        val button = UpdaterUi.button(
            context,
            words(context, "guild_settings_action_filter_sticker_create", "Create Sticker"),
            UpdaterUi.Kind.PRIMARY,
        ) { pickFile() }
        addView(button)
        button.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ThemeUi.dp(context, 44))
            .apply { setMargins(side, 0, side, ThemeUi.dp(context, 16)) }
        addView(line(context, 0).apply { (layoutParams as LinearLayout.LayoutParams).bottomMargin = ThemeUi.dp(context, 16) })
    }

    /** The picture comes first, then the page for its name and the rest. */
    private fun pickFile() {
        val context = linearLayout.context
        val screen = ChannelListParts.activityOf(context) ?: return
        if (reading) return
        ActivityFiles.pick(screen, "image/*") { uri ->
            if (uri == null || !open) return@pick
            reading = true
            ServerPages.load(
                { StickerFile.read(context.applicationContext, uri) },
                { file ->
                    reading = false
                    if (open) edit(null, file)
                },
                { e ->
                    reading = false
                    logger.warn("Couldn't read a sticker's file", e)
                    Utils.showToast(e.message ?: "Couldn't read the file", true)
                },
            )
        }
    }

    private fun show() {
        val place = list ?: return
        val all = stickers ?: return
        place.removeAllViews()
        val tier = StoreStream.getGuilds().getGuild(guildId)?.premiumTier ?: 0
        for ((at, shown) in StickerRules.byLevel(all).withIndex()) {
            val level = StickerRules.LEVELS[at]
            val locked = level.tier > tier
            val card = PickRow.card(place.context)
            card.addView(levelRow(level, shown.size, locked))
            for ((row, sticker) in shown.withIndex()) {
                if (row > 0) card.addView(line(card.context, TEXT_START))
                card.addView(stickerRow(sticker, locked))
            }
            place.addView(card)
        }
    }

    private fun levelRow(level: StickerRules.Level, used: Int, locked: Boolean): View {
        val context = linearLayout.context
        val side = ThemeUi.dp(context, 16)
        val row = LinearLayout(context)
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(side, ThemeUi.dp(context, 12), side, ThemeUi.dp(context, 12))
        val grey = ThemeUi.color(context, "colorInteractiveNormal", Color.LTGRAY)
        if (level.tier > 0) addIcon(row, "new_icon_boosttier${level.tier}", if (locked) grey else BOOST_PINK).marginEnd = side
        val title = if (level.tier == 0) "Free Slots" else words(context, "premium_guild_tier_${level.tier}", "Level ${level.tier}")
        val about = if (locked) "${level.boosts} Boosts" else "${Math.max(0, level.slots - used)} of ${level.slots} slots available"
        row.addView(texts(context, title, about), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (locked) addIcon(row, "new_icon_lock", grey).marginStart = side
        return row
    }

    private fun addIcon(row: LinearLayout, name: String, color: Int): LinearLayout.LayoutParams {
        val size = ThemeUi.dp(row.context, 24)
        val icon = ImageView(row.context)
        icon.setImageDrawable(PickRow.ownIcon(own, name, color))
        val place = LinearLayout.LayoutParams(size, size)
        row.addView(icon, place)
        return place
    }

    private fun texts(context: Context, title: String, about: String): LinearLayout {
        val texts = LinearLayout(context)
        texts.orientation = LinearLayout.VERTICAL
        texts.addView(
            TextView(context, null, 0, R.i.UiKit_TextView_Semibold).apply {
                text = title
                textSize = 16f
            },
        )
        texts.addView(
            TextView(context, null, 0, R.i.UiKit_TextView_Subtext).apply {
                text = about
                setPadding(0, ThemeUi.dp(context, 2), 0, 0)
            },
        )
        return texts
    }

    private fun stickerRow(sticker: ServerSticker, locked: Boolean): View {
        val context = linearLayout.context
        val side = ThemeUi.dp(context, 16)
        val author = authorOf(sticker)
        val row = LinearLayout(context)
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(side, ThemeUi.dp(context, 8), ThemeUi.dp(context, 12), ThemeUi.dp(context, 8))
        val size = ThemeUi.dp(context, PICTURE)
        val picture = StickerBox(context)
        row.addView(picture, LinearLayout.LayoutParams(size, size).apply { marginEnd = side })
        picture.show(sticker)
        val texts = texts(context, sticker.name, author?.let { names.nameOf(it) } ?: "")
        if (author != null) addAvatar(texts, author) else texts.getChildAt(1).visibility = View.GONE
        row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (locked || !sticker.available) {
            picture.alpha = FADED
            texts.alpha = FADED
        }
        if (!rights.canChange(sticker.authorId)) return row

        drawableOf(context, ThemeUi.resourceId("ic_navigate_next", "attr"))?.let { arrow ->
            row.addView(
                ImageView(context).apply { setImageDrawable(arrow) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { marginStart = ThemeUi.dp(context, 8) },
            )
        }
        row.background = drawableOf(context, android.R.attr.selectableItemBackground)
        row.setOnClickListener { edit(sticker, null) }
        return row
    }

    /** Puts the uploader's name in a row with their picture. */
    private fun addAvatar(texts: LinearLayout, author: User) {
        val context = texts.context
        val name = texts.getChildAt(1) as TextView
        texts.removeView(name)
        name.setPadding(0, 0, 0, 0)
        name.maxLines = 1
        val row = LinearLayout(context)
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(0, ThemeUi.dp(context, 4), 0, 0)
        val size = ThemeUi.dp(context, AVATAR)
        val avatar = SimpleDraweeView(context)
        AvatarShape.applyOrRound(avatar)
        MGImages.setImage(avatar, IconUtils.getForUser(author, false, AVATAR_PIXELS))
        row.addView(avatar, LinearLayout.LayoutParams(size, size).apply { marginEnd = ThemeUi.dp(context, 6) })
        row.addView(name)
        texts.addView(row)
    }

    private fun authorOf(sticker: ServerSticker): User? {
        val users = StoreStream.getUsers()
        val id = sticker.authorId
        if (id == 0L) return null
        if (id == users.me.id) return users.me
        return users.users[id] ?: try {
            CoreUser(GsonUtils.gsonRestApi.fromJson(sticker.author.toString(), com.discord.api.user.User::class.java))
        } catch (e: Throwable) {
            logger.warn("Couldn't read who made a sticker", e)
            null
        }
    }

    private fun drawableOf(context: Context, attribute: Int) = TypedValue().let { value ->
        if (attribute == 0 || !context.theme.resolveAttribute(attribute, value, true) || value.resourceId == 0) {
            null
        } else {
            ContextCompat.getDrawable(context, value.resourceId)
        }
    }

    private fun line(context: Context, start: Int) = View(context, null, 0, R.i.UiKit_Divider).apply {
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, ThemeUi.dp(context, 1)))
            .apply { marginStart = ThemeUi.dp(context, start) }
        if (background == null) setBackgroundColor(ThemeUi.faint(context))
    }

    private fun edit(sticker: ServerSticker?, file: StickerFile?) = Utils.openPageWithProxy(
        linearLayout.context,
        StickerEditPage(guildId, sticker, file) { changed ->
            val all = stickers
            if (all != null) {
                val at = all.indexOfFirst { it.id == sticker?.id }
                when {
                    changed == null -> if (at >= 0) all.removeAt(at)
                    at >= 0 -> all[at] = changed
                    else -> all.add(changed)
                }
                if (open) show()
            }
        },
    )

    companion object {
        /** Discord's own word for it, in the app's language. */
        fun words(context: Context, name: String, fallback: String): String {
            val id = ThemeUi.resourceId(name, "string")
            return if (id == 0) fallback else context.getString(id)
        }

        /** For a sticker you just made, when Discord's answer doesn't say who did. */
        fun me(): JSONObject = JSONObject().put("id", StoreStream.getUsers().me.id.toString())

        private const val PICTURE = 64
        private const val AVATAR = 16
        private const val AVATAR_PIXELS = 64

        /** Where the names in the rows start: their margin, the picture and the space after it. */
        private const val TEXT_START = 16 + PICTURE + 16
        private const val FADED = 0.4f

        /** Discord's `guild_boosting_pink`. */
        private const val BOOST_PINK = 0xFFFF73FA.toInt()
    }
}
