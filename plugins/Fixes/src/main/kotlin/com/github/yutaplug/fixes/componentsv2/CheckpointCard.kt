package com.github.yutaplug.fixes.componentsv2

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.aliucord.Utils
import com.discord.models.domain.emoji.ModelEmojiCustom
import com.discord.stores.StoreStream
import com.discord.utilities.icon.IconUtils
import com.discord.utilities.images.MGImages
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.ThemeUi
import org.json.JSONObject
import java.text.NumberFormat

/**
 * A Checkpoint card (component type 20): someone's yearly recap, shared to a chat. Newer Discord draws it on its own
 * artwork; here it's 126.21's embed card with a yellow bar, Discord's wordmark and a title, then one row per figure
 * with an icon: voice time, messages, the top server, emojis used, the top emoji and the top game.
 *
 * Fields from docs.discord.food (`checkpoint_data`, version 0) and from a real version 1 card (the same figures in
 * `checkpoint_data.stats`, plus `top_guild_num_days_interacted` and `total_days_played`). Rows in newer Discord's
 * order; those whose data is missing are left out, except the game, which says "No games" like newer Discord.
 */
internal class CheckpointCard(private val context: Context) {
    private val inflater = LayoutInflater.from(context)
    private val iconSize = dp(20)
    private val iconTint = ThemeUi.color(context, "colorInteractiveNormal", Color.LTGRAY)

    fun build(component: JSONObject): View? {
        val checkpoint = component.optJSONObject("checkpoint_data") ?: return null
        // Version 0 (docs.discord.food) has the figures in checkpoint_data itself; version 1 in its `stats`.
        val data = checkpoint.optJSONObject("stats") ?: checkpoint

        // Discord's embed card, with its title and description views as the models for this card's text.
        val holder = FrameLayout(context)
        inflater.inflate(Utils.getResId("widget_chat_list_adapter_item_embed", "layout"), holder, true)
        val card = holder.findViewById<ViewGroup>(Utils.getResId("chat_list_item_embed_container_card", "id")) ?: return null
        val title = holder.findViewById<TextView>(Utils.getResId("chat_list_item_embed_title", "id")) ?: return null
        val model = holder.findViewById<TextView>(Utils.getResId("chat_list_item_embed_description", "id")) ?: return null
        val bar = holder.findViewById<View>(Utils.getResId("chat_list_item_embed_divider", "id"))
        detach(card)
        detach(title)
        bar?.let { detach(it) }
        card.removeAllViews()

        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        wordmark()?.let { content.addView(it) }
        title.text = "Checkpoint"
        title.visibility = View.VISIBLE
        title.setOnClickListener(null)
        title.isClickable = false
        content.addView(title, rowParams(dp(4)))

        rows(data, model).forEach { content.addView(it, rowParams(dp(8))) }

        val inside = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        if (bar != null) {
            bar.setBackgroundColor(colorOf("premium_perk_yellow", YELLOW))
            inside.addView(bar, LinearLayout.LayoutParams(dp(3), ViewGroup.LayoutParams.MATCH_PARENT))
        }
        inside.addView(content, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(inside, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        card.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        return card
    }

    private fun rows(data: JSONObject, model: TextView): List<View> {
        val rows = ArrayList<View>(6)
        val numbers = NumberFormat.getIntegerInstance()

        if (data.has("total_voice_minutes")) {
            rows.add(row(model, icon("ic_mic_white_a60_24dp"), voiceTime(data.optDouble("total_voice_minutes", 0.0))))
        }
        if (data.has("num_messages_sent")) {
            rows.add(row(model, icon("ic_chat_message_white_24dp"), numbers.format(data.optLong("num_messages_sent"))))
        }
        data.optJSONObject("top_guild")?.let { guild ->
            val name = guild.optString("guild_name")
            if (name.isNotEmpty()) {
                val id = guild.optString("guild_id").toLongOrNull()
                val url = IconUtils.getForGuild(id, guild.optStringOrNull("guild_icon"), null, false, iconSize)
                rows.add(row(model, picture(url, round = true) ?: icon("ic_guild_folder"), name))
            }
        }
        // Days active in the top server (version 1).
        if (data.has("top_guild_num_days_interacted")) {
            rows.add(row(model, icon("ic_calendar_white_24dp"), numbers.format(data.optLong("top_guild_num_days_interacted")) + "d"))
        }
        if (data.has("num_emojis_sent")) {
            rows.add(row(model, icon("ic_emoji_24dp"), numbers.format(data.optLong("num_emojis_sent"))))
        }
        data.optJSONObject("top_emoji")?.let { emoji ->
            val name = emoji.optString("emoji_name")
            if (name.isNotEmpty()) {
                val id = emoji.optString("emoji_id").toLongOrNull()
                // A custom emoji shows its picture and :name:; a Unicode one its picture and the character itself.
                val url = if (id != null) {
                    // The CDN only serves the sizes Discord's media proxy knows (powers of two), not any pixel size.
                    ModelEmojiCustom.getImageUri(id, false, IconUtils.getMediaProxySize(iconSize))
                } else {
                    unicodeImage(name)
                }
                rows.add(row(model, picture(url, round = false) ?: icon("ic_emoji_24dp"), if (id != null) ":$name:" else name))
            }
        }
        // Games: the top game if there is one, else the days played (version 1), else "No games".
        val game = data.optJSONObject("top_game")
        val gameName = game?.optString("application_name") ?: ""
        val daysPlayed = data.optLong("total_days_played", 0L)
        if (game != null && gameName.isNotEmpty()) {
            val id = game.optString("application_id").toLongOrNull()
            val hash = game.optStringOrNull("application_image_id")
            val url = if (id != null && hash != null) IconUtils.getApplicationIcon(id, hash, iconSize) else null
            rows.add(row(model, picture(url, round = false) ?: icon("ic_controller_24dp"), gameName))
        } else if (daysPlayed > 0) {
            rows.add(row(model, icon("ic_controller_24dp"), numbers.format(daysPlayed) + "d"))
        } else {
            rows.add(row(model, icon("ic_controller_24dp"), "No games"))
        }
        return rows
    }

    /** An icon and a text, in the embed description's font, size and color. */
    private fun row(model: TextView, icon: View?, text: String): View {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        if (icon != null) {
            row.addView(icon, LinearLayout.LayoutParams(iconSize, iconSize).apply { marginEnd = dp(8) })
        } else {
            row.addView(View(context), LinearLayout.LayoutParams(iconSize + dp(8), iconSize))
        }
        val label = TextView(context).apply {
            typeface = model.typeface
            setTextSize(TypedValue.COMPLEX_UNIT_PX, model.textSize)
            setTextColor(model.textColors)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            this.text = text
        }
        row.addView(label, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        return row
    }

    /** One of Discord's icons, in the theme's icon color. */
    private fun icon(name: String): View? {
        val drawable = drawable(name) ?: return null
        drawable.setTint(iconTint)
        return ImageView(context).apply {
            setImageDrawable(drawable)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
    }

    /** A picture from a URL (server icon, emoji, game icon); null without a URL. */
    private fun picture(url: String?, round: Boolean): View? {
        if (url == null || url.isEmpty()) return null
        val image = SimpleDraweeView(context)
        MGImages.setImage(image, url)
        if (round) MGImages.setRoundingParams(image, iconSize / 2f, true, null, null, null)
        return image
    }

    /** A Unicode emoji's picture from Discord's own set; null before Discord has loaded its emojis. */
    private fun unicodeImage(surrogates: String): String? = try {
        StoreStream.getEmojis().unicodeEmojiSurrogateMap[surrogates]?.getImageUri(false, iconSize, context)
    } catch (_: Throwable) {
        null
    }

    /** Discord's wordmark, in the title's color, above the title. */
    private fun wordmark(): View? {
        val drawable = drawable("img_logo_discord") ?: return null
        drawable.setTint(ThemeUi.color(context, "colorHeaderPrimary", Color.WHITE))
        val view = ImageView(context).apply {
            setImageDrawable(drawable)
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.FIT_START
        }
        view.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(14))
        return view
    }

    private fun drawable(name: String): Drawable? {
        val id = Utils.getResId(name, "drawable")
        if (id == 0) return null
        return ContextCompat.getDrawable(context, id)?.mutate()
    }

    private fun colorOf(name: String, fallback: Int): Int {
        val id = Utils.getResId(name, "color")
        return if (id != 0) ContextCompat.getColor(context, id) else fallback
    }

    /** Voice time as newer Discord's card shows it: rounded minutes under an hour ("8m" for 7.8), then hours ("12h"). */
    private fun voiceTime(minutes: Double): String {
        val whole = Math.round(minutes)
        if (whole < 60) return "${whole}m"
        return NumberFormat.getIntegerInstance().format(Math.round(minutes / 60)) + "h"
    }

    private fun rowParams(top: Int) =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = top }

    private fun dp(value: Int): Int = ThemeUi.dp(context, value)

    private fun detach(view: View) {
        (view.parent as? ViewGroup)?.removeView(view)
    }

    private fun JSONObject.optStringOrNull(name: String): String? =
        if (isNull(name)) null else optString(name).takeIf { it.isNotEmpty() }

    private companion object {
        /** 126.21's premium_perk_yellow, if the color can't be found. */
        const val YELLOW = 0xFFFED648.toInt()
    }
}
