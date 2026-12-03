package com.github.yutaplug.fixes.activities

import android.content.Context
import android.os.Bundle
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.widgets.BottomSheet
import com.aliucord.wrappers.ChannelWrapper
import com.discord.stores.StoreStream
import com.discord.utilities.images.MGImages
import com.discord.views.SearchInputView
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.ThemeUi
import com.lytefast.flexinput.R

/**
 * The activities of a channel (its call, or its chat), like newer Discord's activity launcher: those already running there
 * (tap to join), then every activity that can be started, with a search box. Built from Discord's select menu sheet
 * (its header and rows).
 */
internal class ActivitiesSheet(private val channelId: Long = 0L) : BottomSheet() {
    private val logger = Logger("Fixes/Activities")

    private lateinit var list: LinearLayout
    private lateinit var status: TextView

    @Volatile private var open = false

    private var search: View? = null
    private var query = ""
    private var loaded = false
    private var loadedShelf: List<ActivityApp>? = null
    private var loadedRunning: List<Pair<ActivityApp, ActivityInstance>> = emptyList()

    override fun onViewCreated(view: View, bundle: Bundle?) {
        super.onViewCreated(view, bundle)
        if (channelId == 0L) {
            // Android brought the sheet back without its channel (after the app was closed in the background).
            dismiss()
            return
        }
        open = true
        val context = requireContext()
        val channel = StoreStream.getChannels().getChannel(channelId)
        header(context, channel?.let { ChannelWrapper(it).name } ?: "")?.let { addView(it) }
        search = searchBox(context)?.also { addView(it) }
        status = TextView(context, null, 0, R.i.UiKit_Settings_Item_SubText).apply {
            text = if (!ActivityLauncher.needsCall(channelId) || ActivityLauncher.inCall(channelId)) "Loading activities…" else "Join the call to start or join an activity. Loading activities…"
            background = null
        }
        addView(status)
        list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        addView(list)
        val guildId = channel?.let { ChannelWrapper(it).guildId }?.takeIf { it != 0L }
        Utils.threadPool.execute { load(guildId) }
    }

    override fun onDestroyView() {
        open = false
        super.onDestroyView()
    }

    private fun load(guildId: Long?) {
        val shelf = try {
            ActivityApi.shelf(guildId)
        } catch (e: Throwable) {
            logger.warn("Couldn't load the activities: ${e.message}")
            null
        }
        // Running ones may be apps that aren't on the shelf (like ones still being tested).
        val running = ActivityInstances.inChannel(channelId)
        val known = shelf.orEmpty().associateBy { it.id }
        val runningApps = running.mapNotNull { instance ->
            val app = known[instance.applicationId] ?: ActivityApi.app(instance.applicationId) ?: return@mapNotNull null
            Pair(app, instance)
        }
        Utils.mainThread.post { if (open) show(shelf, runningApps) }
    }

    private fun show(shelf: List<ActivityApp>?, running: List<Pair<ActivityApp, ActivityInstance>>) {
        loadedShelf = shelf
        loadedRunning = running
        loaded = true
        search?.visibility = if (shelf.isNullOrEmpty() && running.isEmpty()) View.GONE else View.VISIBLE
        render()
    }

    /** The lists for the current search: by name, or by description for those that can be started. */
    private fun render() {
        if (!loaded) return
        val context = list.context
        val shelf = loadedShelf
        val wanted = query.lowercase()
        fun matches(app: ActivityApp, more: String = "") =
            wanted.isEmpty() || app.name.lowercase().contains(wanted) || more.lowercase().contains(wanted)
        val running = loadedRunning.filter { matches(it.first) }
        list.removeAllViews()
        val inCall = !ActivityLauncher.needsCall(channelId) || ActivityLauncher.inCall(channelId)
        status.text = when {
            !inCall -> "Join the call to start or join an activity."
            shelf == null -> "Couldn't load the activities. Try again in a moment."
            else -> ""
        }
        status.visibility = if (status.text.isEmpty()) View.GONE else View.VISIBLE
        if (running.isNotEmpty()) {
            list.addView(section(context, "Playing now"))
            for ((app, instance) in running) {
                val players = instance.userIds.size
                row(context, app, if (players == 1) "1 player · Tap to join" else "$players players · Tap to join")?.let { list.addView(it) }
            }
        }
        val others = shelf.orEmpty().filter { app -> loadedRunning.none { it.first.id == app.id } && matches(app, app.description) }
        if (others.isNotEmpty()) {
            list.addView(section(context, "Activities"))
            for (app in others) row(context, app, app.description)?.let { list.addView(it) }
        } else if (shelf != null && running.isEmpty()) {
            status.visibility = View.VISIBLE
            status.text = if (wanted.isEmpty()) "No activities can be started here." else "No activities match \"$query\""
        }
    }

    /** Discord's own search box, which filters the lists as you type. */
    private fun searchBox(context: Context): View? = try {
        val box = SearchInputView(context, null)
        box.setHint("Search activities")
        val field = box.editText as EditText
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}

            override fun afterTextChanged(text: Editable?) {
                val typed = text?.toString() ?: ""
                // Shows or hides the box's clear button.
                box.b(typed)
                val trimmed = typed.trim()
                if (trimmed == query) return
                query = trimmed
                render()
            }
        })
        val side = ThemeUi.dp(context, 16)
        box.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { setMargins(side, ThemeUi.dp(context, 4), side, ThemeUi.dp(context, 8)) }
        // Shown once there are activities to search.
        box.visibility = View.GONE
        box
    } catch (e: Throwable) {
        logger.error("Couldn't add the search box", e)
        null
    }

    /** The select menu sheet's header: "Activities", and the channel. Its Select button isn't needed. */
    private fun header(context: Context, channelName: String): View? = try {
        val sheet = LayoutInflater.from(context)
            .inflate(Utils.getResId("widget_select_component_bottom_sheet", "layout"), null) as ViewGroup
        val header = sheet.findViewById<ViewGroup>(Utils.getResId("widget_sheet_component_bottom_sheet_header", "id"))
        sheet.removeView(header)
        header.findViewById<TextView>(Utils.getResId("widget_sheet_component_bottom_sheet_placeholder", "id"))?.text = "Activities"
        header.findViewById<TextView>(Utils.getResId("widget_sheet_component_bottom_sheet_subtitle", "id"))?.apply {
            text = channelName
            visibility = if (channelName.isEmpty()) View.GONE else View.VISIBLE
        }
        // Kept (invisible) for the header's height.
        header.findViewById<View>(Utils.getResId("widget_sheet_component_bottom_sheet_select", "id"))?.apply {
            visibility = View.INVISIBLE
            isClickable = false
        }
        header
    } catch (e: Throwable) {
        logger.error("Couldn't build the header", e)
        null
    }

    private fun section(context: Context, title: String): View = TextView(context, null, 0, R.i.UiKit_Settings_Item_Header).apply {
        text = title
    }

    /** An activity: a row of Discord's select menu sheet, with its icon, name and a line under it. */
    private fun row(context: Context, app: ActivityApp, line: String): View? {
        val row = try {
            LayoutInflater.from(context).inflate(Utils.getResId("widget_select_component_bottom_sheet_item", "layout"), list, false)
        } catch (e: Throwable) {
            logger.error("Couldn't build a row", e)
            return null
        }
        fun <T : View> part(name: String): T? = row.findViewById(Utils.getResId(name, "id"))
        part<TextView>("select_component_sheet_item_title")?.text = app.name
        part<TextView>("select_component_sheet_item_description")?.apply {
            text = line
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            visibility = if (line.isEmpty()) View.GONE else View.VISIBLE
        }
        part<View>("select_component_sheet_item_selected")?.visibility = View.GONE
        part<View>("select_component_sheet_item_divider")?.visibility = View.GONE
        part<SimpleDraweeView>("select_component_sheet_item_icon")?.let { icon ->
            MGImages.setRoundingParams(icon, ThemeUi.dp(context, 12).toFloat(), true, null, null, null)
            MGImages.setImage(icon, app.iconUrl)
        }
        row.setOnClickListener {
            val screen = activity ?: return@setOnClickListener
            dismiss()
            ActivityLauncher.start(screen, app, channelId)
        }
        return row
    }
}
