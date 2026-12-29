package com.github.yutaplug.fixes.newserversettings.automod

import android.content.res.Resources
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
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
import com.discord.api.guild.GuildFeature
import com.discord.stores.StoreStream
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.onboarding.PickRow
import com.github.yutaplug.fixes.serverlinks.ServerPages
import com.github.yutaplug.fixes.updater.UpdaterUi
import com.lytefast.flexinput.R
import org.json.JSONArray

/** A server's AutoMod rules, as in newer Discord's app: a row for each rule, and one with a button for each kind left. */
internal class AutoModPage(private val guildId: Long, private val own: Resources?) : SettingsPage() {
    private val logger = Logger("Fixes/NewServerSettings")
    private var open = false

    /** Null until they're loaded. */
    private var rules: ArrayList<AutoModRule>? = null
    private var list: LinearLayout? = null

    override fun onViewBound(view: View) {
        super.onViewBound(view)
        open = true
        val context = linearLayout.context
        ServerPages.prepare(linearLayout)
        setActionBarTitle("AutoMod")
        StoreStream.getGuilds().getGuild(guildId)?.name?.let { setActionBarSubtitle(it) }
        addView(
            ServerPages.note(
                context,
                "Give your mods a break while keeping your server safe! Set up filters to moderate content and automate a " +
                    "custom response when they're found, and AutoMod will make it happen.",
            ),
        )
        val place = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        addView(place)
        list = place
        if (rules != null) return show()
        val status = ServerPages.note(context, "Loading rules…")
        place.addView(status)
        ServerPages.load(
            { ServerPages.objects(JSONArray(ServerPages.get("/guilds/$guildId/auto-moderation/rules") ?: "[]")).map { AutoModRule.read(it) } },
            { found ->
                rules = ArrayList(found)
                if (open) show()
            },
            { e ->
                logger.error("Couldn't load the AutoMod rules", e)
                if (open) status.text = "Couldn't load the rules: ${e.message}"
            },
        )
    }

    override fun onDestroyView() {
        open = false
        list = null
        super.onDestroyView()
    }

    private fun show() {
        val place = list ?: return
        val all = rules ?: return
        place.removeAllViews()
        // Discord only lets community servers look at profiles.
        val members = ArrayList<View>()
        addKind(members, AutoModKind.PROFILES, isCommunity())
        addCard(place, "Members", members)

        val content = ArrayList<View>()
        for (kind in AutoModKind.values()) {
            if (kind != AutoModKind.PROFILES) addKind(content, kind, kind != AutoModKind.SERVER_RULES)
        }
        for (rule in all) if (rule.kind == null) content.add(ruleRow(rule))
        addCard(place, "Content", content)
    }

    private fun isCommunity() = StoreStream.getGuilds().getGuild(guildId)?.hasFeature(GuildFeature.COMMUNITY) == true

    private fun addCard(place: LinearLayout, title: String, rows: List<View>) {
        if (rows.isEmpty()) return
        val context = place.context
        place.addView(ServerPages.header(context, title))
        val card = PickRow.card(context)
        for ((at, row) in rows.withIndex()) {
            if (at > 0) card.addView(line(row))
            card.addView(row)
        }
        place.addView(card)
    }

    /** Discord's line between rows, from their titles on. */
    private fun line(row: View) = View(row.context, null, 0, R.i.UiKit_Divider).apply {
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, ThemeUi.dp(context, 1)))
            .apply { marginStart = ThemeUi.dp(context, 56) }
        if (background == null) setBackgroundColor(ThemeUi.faint(context))
    }

    private fun addKind(rows: ArrayList<View>, kind: AutoModKind, canAdd: Boolean) {
        val made = rules?.filter { it.kind == kind } ?: return
        for (rule in made) rows.add(ruleRow(rule))
        if (!canAdd || made.size >= kind.most) return
        val button = UpdaterUi.button(linearLayout.context, if (kind.most > 1) "Create" else "Set Up", UpdaterUi.Kind.SECONDARY) {
            edit(AutoModRule.new(kind, made.size, isCommunity()))
        }
        rows.add(row(kind.icon, kind.title, kind.about, kind.actions, button))
    }

    private fun ruleRow(rule: AutoModRule): View {
        val context = linearLayout.context
        val kind = rule.kind
        val arrow = ImageView(context)
        val next = TypedValue()
        if (kind != null && context.theme.resolveAttribute(ThemeUi.resourceId("ic_navigate_next", "attr"), next, true) && next.resourceId != 0) {
            arrow.setImageDrawable(ContextCompat.getDrawable(context, next.resourceId))
        }
        val row = row(kind?.icon ?: "ic_search_bot", rule.name, if (rule.enabled) "" else "Off", ArrayList(rule.actions.keys), arrow)
        val pressed = TypedValue()
        if (context.theme.resolveAttribute(android.R.attr.selectableItemBackground, pressed, true) && pressed.resourceId != 0) {
            row.background = ContextCompat.getDrawable(context, pressed.resourceId)
        }
        row.setOnClickListener {
            if (kind == null) Utils.showToast("This kind of rule can only be changed in newer Discord") else edit(rule)
        }
        return row
    }

    /** An icon, a title over a description and what's done about it, and [end] on the right. */
    private fun row(icon: String, title: String, about: String, actions: List<Int>, end: View): LinearLayout {
        val context = linearLayout.context
        val side = ThemeUi.dp(context, 16)
        val row = LinearLayout(context)
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(side, ThemeUi.dp(context, 12), ThemeUi.dp(context, 12), ThemeUi.dp(context, 12))
        val picture = ImageView(context)
        picture.setImageDrawable(PickRow.ownIcon(own, icon, ThemeUi.color(context, "colorHeaderPrimary", Color.WHITE)))
        val size = ThemeUi.dp(context, 24)
        row.addView(picture, LinearLayout.LayoutParams(size, size))

        val texts = LinearLayout(context)
        texts.orientation = LinearLayout.VERTICAL
        texts.addView(
            TextView(context, null, 0, R.i.UiKit_TextView_Semibold).apply {
                text = title
                textSize = 16f
            },
        )
        if (about.isNotEmpty()) {
            texts.addView(
                TextView(context, null, 0, R.i.UiKit_TextView_Subtext).apply {
                    text = about
                    setPadding(0, ThemeUi.dp(context, 2), 0, 0)
                },
            )
        }
        for (action in actions) AutoModAction.nameOf(action)?.let { texts.addView(tag(it, AutoModAction.iconOf(action))) }
        row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(side, 0, side, 0) })
        row.addView(end, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return row
    }

    private fun tag(name: String, icon: String): TextView {
        val context = linearLayout.context
        val tag = TextView(context, null, 0, R.i.UiKit_TextView_Subtext)
        tag.text = name.toLowerCase(java.util.Locale.ROOT)
        tag.textSize = 13f
        tag.gravity = Gravity.CENTER_VERTICAL
        val size = ThemeUi.dp(context, 16)
        val picture = PickRow.ownIcon(own, icon, tag.currentTextColor)
        picture?.setBounds(0, 0, size, size)
        tag.setCompoundDrawablesRelative(picture, null, null, null)
        tag.compoundDrawablePadding = ThemeUi.dp(context, 6)
        val side = ThemeUi.dp(context, 8)
        val top = ThemeUi.dp(context, 4)
        tag.setPadding(side, top, side, top)
        tag.background = GradientDrawable().apply {
            cornerRadius = ThemeUi.dp(context, 14).toFloat()
            setColor(ThemeUi.faint(context))
        }
        tag.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = ThemeUi.dp(context, 5) }
        return tag
    }

    private fun edit(rule: AutoModRule) = Utils.openPageWithProxy(
        linearLayout.context,
        AutoModRulePage(guildId, rule.copy(), own) { changed ->
            val all = rules
            if (all != null) {
                val at = all.indexOfFirst { it.id == rule.id && rule.id != 0L }
                when {
                    changed == null -> if (at >= 0) all.removeAt(at)
                    at >= 0 -> all[at] = changed
                    else -> all.add(changed)
                }
                if (open) show()
            }
        },
    )
}
