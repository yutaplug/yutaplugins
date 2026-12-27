package com.github.yutaplug.fixes.profilepickers

import android.graphics.Color
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.aliucord.Logger
import com.aliucord.Utils
import com.discord.models.guild.Guild
import com.discord.utilities.icon.IconUtils
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.ThemeUi
import com.google.android.material.radiobutton.MaterialRadioButton
import org.json.JSONObject

/** Picks the server whose tag is shown after your name, or none. A tap saves it right away. */
internal class ServerTagSheet : PickerSheet() {
    /** Each row's radio button, by server id (0 is None). */
    private val radios = LinkedHashMap<Long, RadioButton>()
    private var saved = 0L

    override fun onDestroyView() {
        radios.clear()
        super.onDestroyView()
    }

    override fun build(fix: ProfilePickersFix, worn: Worn) {
        val context = requireContext()
        saved = worn.tag?.serverId ?: 0L
        addTitle("Change Server Tag", centered = false)
        addView(row(null, null))
        val servers = ServerTags.servers()
        // In the list's order, with an empty place for each server that still has to be asked for.
        val places = LinkedHashMap<Guild, LinearLayout>()
        for (server in servers) {
            val place = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            addView(place)
            val tag = ServerTags.of(server.id)
            if (tag != null) place.addView(row(server, tag)) else places[server] = place
        }
        val note = PickerViews.note(context)
        addView(note)
        View(context).let {
            it.layoutParams = LinearLayout.LayoutParams(PickerViews.MATCH, ThemeUi.dp(context, 16))
            addView(it)
        }
        mark(saved)
        if (places.isEmpty()) finish(note) else load(places, note)
    }

    private fun finish(note: TextView) {
        note.text = "None of your servers has a tag."
        note.visibility = if (radios.size > 1) View.GONE else View.VISIBLE
    }

    /** Asks for the missing tags one after the other, so Discord doesn't refuse them, until the sheet is closed. */
    private fun load(places: Map<Guild, LinearLayout>, note: TextView) {
        note.text = "Loading…"
        val servers = ArrayList(places.keys)
        Utils.threadPool.execute {
            for (server in servers) {
                if (!open) return@execute
                val tag = try {
                    ServerTags.load(server.id)
                } catch (e: Throwable) {
                    logger.warn("Couldn't load a server's tag: ${e.message}")
                    continue
                }
                if (tag.text == null) continue
                Utils.mainThread.post {
                    if (!open) return@post
                    places[server]?.addView(row(server, tag))
                    mark(saved)
                }
            }
            Utils.mainThread.post { if (open) finish(note) }
        }
    }

    /** A row of Discord's server picker with the server's tag and a radio button at its end, or the None row. */
    private fun row(server: Guild?, tag: ServerTag?): View {
        val context = requireContext()
        val row = LayoutInflater.from(context)
            .inflate(Utils.getResId("widget_guild_selector_item", "layout"), linearLayout, false) as LinearLayout
        val name = row.findViewById<TextView>(Utils.getResId("item_name", "id"))
        name.text = server?.name ?: "None"
        name.layoutParams = LinearLayout.LayoutParams(0, PickerViews.WRAP, 1f)
        if (server == null) {
            row.findViewById<View>(Utils.getResId("item_avatar_wrap", "id")).visibility = View.GONE
            // Lined up with the title, where the pictures of the others are.
            name.setPaddingRelative(0, name.paddingTop, name.paddingEnd, name.paddingBottom)
        } else {
            val letters = row.findViewById<TextView>(Utils.getResId("item_text", "id"))
            val icon = row.findViewById<SimpleDraweeView>(Utils.getResId("item_icon", "id"))
            if (server.icon != null) {
                letters.visibility = View.GONE
                (icon.parent as? ViewGroup)?.background = null
                IconUtils.setIcon(icon, server)
            } else {
                icon.visibility = View.GONE
                letters.text = server.shortName
            }
            val chip = PickerViews.Chip(context).apply { show(tag) }
            val place = LinearLayout.LayoutParams(PickerViews.WRAP, PickerViews.WRAP)
            place.marginEnd = ThemeUi.dp(context, 8)
            row.addView(chip, place)
        }
        val radio = MaterialRadioButton(context).apply {
            isClickable = false
            isFocusable = false
            val color = TypedValue()
            if (context.theme.resolveAttribute(ThemeUi.resourceId("colorCompoundButton", "attr"), color, true) && color.resourceId != 0) {
                buttonTintList = ContextCompat.getColorStateList(context, color.resourceId)
            } else {
                buttonTintList = android.content.res.ColorStateList.valueOf(ThemeUi.color(context, "colorInteractiveNormal", Color.LTGRAY))
            }
        }
        row.addView(radio, LinearLayout.LayoutParams(PickerViews.WRAP, PickerViews.WRAP))
        val id = server?.id ?: 0L
        radios[id] = radio
        row.setOnClickListener { pick(id) }
        return row
    }

    private fun mark(serverId: Long) {
        for ((id, radio) in radios) radio.isChecked = id == serverId
    }

    private fun pick(serverId: Long) {
        if (serverId == saved) {
            dismissAllowingStateLoss()
            return
        }
        if (saving) return
        mark(serverId)
        val value: Any = if (serverId == 0L) JSONObject.NULL else serverId.toString()
        // Server tags were called clans at first. `PATCH /users/@me` with `primary_guild_id` answers fine and does nothing.
        save(JSONObject().put("identity_guild_id", value).put("identity_enabled", serverId != 0L), "PUT", "/users/@me/clan")
    }

    override fun onSaveFailed() = mark(saved)

    private companion object {
        val logger = Logger("Fixes/ServerTagSheet")
    }
}
