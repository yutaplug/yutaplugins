package com.github.yutaplug.fixes.discovery

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.aliucord.Utils
import com.discord.utilities.guilds.GuildUtilsKt
import com.discord.utilities.images.MGImages
import com.discord.views.GuildView
import com.discord.views.guilds.ServerMemberCount
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.updater.UpdaterUi
import com.lytefast.flexinput.R
import java.text.NumberFormat
import b.f.g.e.s as CenterCrop

/**
 * The pieces of the Discover page, like newer Discord's: category chips, server cards (picture, icon, badge, name,
 * description, members) and app cards. Texts and the member count are taken from 126.21's own server directory row,
 * so they keep its fonts and colors.
 */
internal object DiscoveryViews {
    /** A row of category chips that scrolls sideways; [onPick] gets the chip's index. */
    class Chips(val view: HorizontalScrollView, private val row: LinearLayout) {
        var selected = -1
            private set

        fun select(index: Int) {
            selected = index
            var i = 0
            while (i < row.childCount) {
                val chip = row.getChildAt(i) as TextView
                val on = i == index
                chip.background = pill(chip.context, on)
                chip.setTextColor(
                    if (on) {
                        ThemeUi.color(chip.context, "colorInteractiveActive", -1)
                    } else {
                        ThemeUi.color(chip.context, "colorInteractiveNormal", -0x4a4745)
                    },
                )
                i++
            }
        }
    }

    fun chips(context: Context, titles: List<String>, onPick: (Int) -> Unit): Chips {
        val side = ThemeUi.dp(context, 12)
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(side, ThemeUi.dp(context, 4), side - ThemeUi.dp(context, 8), ThemeUi.dp(context, 8))
        }
        val strip = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            clipToPadding = false
            addView(row)
        }
        val chips = Chips(strip, row)
        titles.forEachIndexed { index, title ->
            val chip = TextView(context, null, 0, R.i.UiKit_TextView_Semibold).apply {
                text = title
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                maxLines = 1
                val across = ThemeUi.dp(context, 16)
                val down = ThemeUi.dp(context, 8)
                setPadding(across, down, across, down)
                setOnClickListener {
                    if (chips.selected == index) return@setOnClickListener
                    chips.select(index)
                    onPick(index)
                }
            }
            row.addView(
                chip,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { marginEnd = ThemeUi.dp(context, 8) },
            )
        }
        chips.select(0)
        return chips
    }

    /** A chip's rounded background: the selected one lighter, like the segmented control's picked tab. */
    private fun pill(context: Context, on: Boolean) = GradientDrawable().apply {
        cornerRadius = ThemeUi.dp(context, 20).toFloat()
        setColor(
            if (on) {
                ThemeUi.color(context, "colorBackgroundAccent", -0xb0aba4)
            } else {
                ThemeUi.color(context, "colorBackgroundSecondaryAlt", -0xd6d4d1)
            },
        )
    }

    /** A section's title, like "Featured Servers". */
    fun sectionTitle(context: Context, text: String): TextView =
        TextView(context, null, 0, R.i.UiKit_TextView_H2_Bold).apply {
            this.text = text
            val side = ThemeUi.dp(context, 16)
            setPadding(side, ThemeUi.dp(context, 16), side, ThemeUi.dp(context, 8))
        }

    /** A line under the list: loading, nothing found, or an error. */
    fun status(context: Context): TextView = TextView(context, null, 0, R.i.UiKit_Settings_Item_SubText).apply {
        gravity = Gravity.CENTER_HORIZONTAL
    }

    /** "Load more", under a list. */
    fun moreButton(context: Context, onClick: () -> Unit) =
        UpdaterUi.button(context, "Load more", UpdaterUi.Kind.SECONDARY) { onClick() }.apply {
            visibility = View.GONE
            val side = ThemeUi.dp(context, 16)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ThemeUi.dp(context, 40))
                .apply { setMargins(side, side / 2, side, side) }
        }

    /** The parts of 126.21's server directory row: its icon, title, description and member count. */
    private class RowParts(val icon: GuildView, val title: TextView, val description: TextView, val count: ServerMemberCount)

    private fun rowParts(context: Context): RowParts {
        val row = LayoutInflater.from(context)
            .inflate(Utils.getResId("directory_entry_list_item", "layout"), null, false) as ViewGroup
        fun <T : View> take(name: String): T {
            val view = row.findViewById<T>(Utils.getResId(name, "id"))
            row.removeView(view)
            return view
        }
        return RowParts(
            take("server_discovery_item_image"),
            take("server_discovery_item_title"),
            take("server_discovery_item_description"),
            take("server_discovery_item_count_container"),
        )
    }

    /**
     * 126.21's count strings put the bare number in ("4614663 Members"): its digits are grouped the way the phone's
     * language writes them (4,614,663 or 4.614.663).
     */
    private fun groupDigits(count: ServerMemberCount, idName: String, value: Int) {
        val text = count.findViewById<TextView>(Utils.getResId(idName, "id")) ?: return
        val shown = text.text?.toString() ?: return
        val bare = value.toString()
        val at = shown.indexOf(bare)
        if (at < 0) return
        text.text = shown.substring(0, at) + NumberFormat.getIntegerInstance().format(value) + shown.substring(at + bare.length)
    }

    /** A Featured server: its picture across the top, its icon over the picture's edge, then its name and the rest. */
    fun serverCard(context: Context, server: DiscoverableServer, onTap: () -> Unit): View {
        val card = card(context, LinearLayout.VERTICAL, onTap)
        val parts = rowParts(context)
        val pictureHeight = ThemeUi.dp(context, PICTURE_DP)
        val iconSize = ThemeUi.dp(context, ICON_DP)
        val ring = ThemeUi.dp(context, 4)

        val top = FrameLayout(context)
        val picture = SimpleDraweeView(context)
        picture.setBackgroundColor(ThemeUi.color(context, "colorBackgroundAccent", -0xb0aba4))
        MGImages.setScaleType(picture, CenterCrop.l)
        server.pictureUrl?.let { MGImages.setImage(picture, it) }
        top.addView(picture, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, pictureHeight))

        // The icon on a frame of the card's color, half over the picture.
        val frame = FrameLayout(context).apply {
            background = GradientDrawable().apply {
                cornerRadius = ThemeUi.dp(context, 20).toFloat()
                setColor(cardColor(context))
            }
            setPadding(ring, ring, ring, ring)
        }
        parts.icon.a(server.icon?.let { "https://cdn.discordapp.com/icons/${server.id}/$it.png?size=128" }, GuildUtilsKt.computeShortName(server.name))
        parts.icon.b()
        frame.addView(parts.icon, FrameLayout.LayoutParams(iconSize, iconSize))
        top.addView(
            frame,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = pictureHeight - iconSize / 2 - ring
                marginStart = ThemeUi.dp(context, 12)
            },
        )
        card.addView(top)

        val side = ThemeUi.dp(context, 16)
        parts.title.text = server.name
        parts.title.maxLines = 2
        parts.title.ellipsize = TextUtils.TruncateAt.END
        val badge = when {
            server.verified -> "ic_verified_badge"
            server.partnered -> "ic_partnered_badge"
            else -> null
        }
        badge?.let { ContextCompat.getDrawable(context, Utils.getResId(it, "drawable")) }?.let {
            parts.title.setCompoundDrawablesRelativeWithIntrinsicBounds(it, null, null, null)
            parts.title.compoundDrawablePadding = ThemeUi.dp(context, 6)
        }
        card.addView(parts.title, lineParams(context, side, ThemeUi.dp(context, 8)))
        if (server.description.isNotEmpty()) {
            parts.description.text = server.description
            parts.description.maxLines = 4
            parts.description.ellipsize = TextUtils.TruncateAt.END
            card.addView(parts.description, lineParams(context, side, ThemeUi.dp(context, 4)))
        }
        parts.count.setOnline(server.online)
        parts.count.setMembers(server.members)
        groupDigits(parts.count, "item_invite_online_text", server.online)
        groupDigits(parts.count, "item_invite_total_member_text", server.members)
        card.addView(parts.count, lineParams(context, side, ThemeUi.dp(context, 10)).apply { bottomMargin = side })
        return card
    }

    /** An app: its icon beside its name, two lines of its description, and its category. */
    fun appCard(context: Context, app: ListedApp, onTap: () -> Unit): View {
        val card = card(context, LinearLayout.HORIZONTAL, onTap)
        val pad = ThemeUi.dp(context, 14)
        card.setPadding(pad, pad, pad, pad)
        val parts = rowParts(context)

        val icon = SimpleDraweeView(context)
        MGImages.setRoundingParams(icon, ThemeUi.dp(context, 16).toFloat(), false, null, null, null)
        app.iconUrl?.let { MGImages.setImage(icon, it) }
        val size = ThemeUi.dp(context, 64)
        card.addView(icon, LinearLayout.LayoutParams(size, size))

        val texts = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        parts.title.text = app.name
        parts.title.maxLines = 1
        parts.title.ellipsize = TextUtils.TruncateAt.END
        texts.addView(parts.title, wrapParams())
        if (app.description.isNotEmpty()) {
            parts.description.text = app.description
            parts.description.maxLines = 2
            parts.description.ellipsize = TextUtils.TruncateAt.END
            texts.addView(parts.description, wrapParams().apply { topMargin = ThemeUi.dp(context, 2) })
        }
        app.category?.let { name ->
            texts.addView(
                TextView(context, null, 0, R.i.UiKit_TextView_Subtext).apply { text = name },
                wrapParams().apply { topMargin = ThemeUi.dp(context, 6) },
            )
        }
        card.addView(
            texts,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = ThemeUi.dp(context, 14) },
        )
        return card
    }

    private fun card(context: Context, direction: Int, onTap: () -> Unit) = LinearLayout(context).apply {
        orientation = direction
        background = GradientDrawable().apply {
            cornerRadius = ThemeUi.dp(context, 8).toFloat()
            setColor(cardColor(context))
        }
        clipToOutline = true
        pressable(this)
        setOnClickListener { onTap() }
        val side = ThemeUi.dp(context, 16)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { setMargins(side, 0, side, ThemeUi.dp(context, 12)) }
    }

    private fun cardColor(context: Context) = ThemeUi.color(context, "colorBackgroundSecondaryAlt", -0xd6d4d1)

    /** Discord's pressed highlight over a card (foregrounds need Android 6). */
    private fun pressable(view: View) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        val value = TypedValue()
        if (view.context.theme.resolveAttribute(Utils.getResId("bg_pressed_highlight", "attr"), value, true) && value.resourceId != 0) {
            view.foreground = view.context.getDrawable(value.resourceId)
        }
    }

    private fun lineParams(context: Context, side: Int, top: Int) =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            setMargins(side, top, side, 0)
        }

    private fun wrapParams() =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

    private const val PICTURE_DP = 136
    private const val ICON_DP = 64
}
