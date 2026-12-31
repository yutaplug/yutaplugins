package com.github.yutaplug.fixes.newserversettings.stickers

import android.content.Context
import android.content.res.Resources
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.fragments.SettingsPage
import com.discord.stores.StoreStream
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.activities.ActivityFiles
import com.github.yutaplug.fixes.channellist.ChannelListParts
import com.github.yutaplug.fixes.newserversettings.ExpressionRights
import com.github.yutaplug.fixes.newserversettings.ExpressionRows
import com.github.yutaplug.fixes.onboarding.PickRow
import com.github.yutaplug.fixes.serverlinks.ServerPages
import com.github.yutaplug.fixes.serversettings.CommandTargets
import com.github.yutaplug.fixes.updater.UpdaterUi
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
        val line = ExpressionRows.line(context, 0)
        (line.layoutParams as LinearLayout.LayoutParams).bottomMargin = ThemeUi.dp(context, 16)
        addView(line)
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
                if (row > 0) card.addView(ExpressionRows.line(card.context, TEXT_START))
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
        row.addView(ExpressionRows.texts(context, title, about), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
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

    private fun stickerRow(sticker: ServerSticker, locked: Boolean): View {
        val context = linearLayout.context
        val side = ThemeUi.dp(context, 16)
        val author = ExpressionRows.authorOf(sticker.authorId, sticker.author, logger)
        val row = LinearLayout(context)
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(side, ThemeUi.dp(context, 8), ThemeUi.dp(context, 12), ThemeUi.dp(context, 8))
        val size = ThemeUi.dp(context, PICTURE)
        val picture = StickerBox(context)
        row.addView(picture, LinearLayout.LayoutParams(size, size).apply { marginEnd = side })
        picture.show(sticker)
        val texts = ExpressionRows.texts(context, sticker.name, author) { names.nameOf(it) }
        row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (locked || !sticker.available) {
            picture.alpha = FADED
            texts.alpha = FADED
        }
        if (rights.canChange(sticker.authorId)) ExpressionRows.makeOpen(row) { edit(sticker, null) }
        return row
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

        /** For a sticker or sound you just made, when Discord's answer doesn't say who did. */
        fun me(): JSONObject = JSONObject().put("id", StoreStream.getUsers().me.id.toString())

        private const val PICTURE = 64

        /** Where the names in the rows start: their margin, the picture and the space after it. */
        private const val TEXT_START = 16 + PICTURE + 16
        private const val FADED = 0.4f

        /** Discord's `guild_boosting_pink`. */
        private const val BOOST_PINK = 0xFFFF73FA.toInt()
    }
}
