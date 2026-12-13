package com.github.yutaplug.fixes.calltime

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.util.TypedValue
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.aliucord.api.GatewayAPI
import com.aliucord.patcher.Hook
import com.aliucord.utils.SerializedName
import com.discord.stores.StoreStream
import com.discord.widgets.channels.list.WidgetChannelsListAdapter
import com.discord.widgets.channels.list.items.ChannelListItem
import com.discord.widgets.channels.list.items.ChannelListItemVoiceChannel
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.voice.GatewaySend
import java.io.File
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap

/**
 * How long a server voice channel's call has been going, in green at the right of its row in the channel list, like
 * newer Discord.
 * The gateway gives the time a channel's voice session started when asked for its channels' info (opcode 43,
 * answered with CHANNEL_INFO; `status` is asked for too, so the voice fix's channel statuses stay right) and pushes
 * changes (VOICE_CHANNEL_START_TIME_UPDATE, null once everyone has left). The rows count up every second.
 */
internal class CallTimeFix :
    Fix(
        "TotalCallTime",
        "Call time",
        "Shows how long the call in a server voice channel has been going, next to it in the channel list.",
    ) {
    class StartTimeUpdate(
        @SerializedName("id") val id: Long = 0,
        @SerializedName("voice_start_time") val voiceStartTime: Long? = null,
    )

    class InfoReply(@SerializedName("channels") val channels: Array<InfoChannel>? = null)

    class InfoChannel(
        @SerializedName("id") val id: Long = 0,
        @SerializedName("voice_start_time") val voiceStartTime: Long? = null,
    )

    /** For READY and RESUMED, whose data isn't needed. */
    class SessionStart

    /** Channel id to the unix time (seconds) its voice session started. */
    private val startedAt = ConcurrentHashMap<Long, Long>()
    private val askedGuilds = ConcurrentHashMap.newKeySet<Long>()

    /** The rows' timer labels on screen, with the start time each counts from. Main thread only. */
    private val timers = WeakHashMap<TextView, Long>()
    private val timerId = View.generateViewId()
    private var list: WeakReference<RecyclerView.Adapter<*>>? = null

    /** Discord's monospace font (ggmono, from its current Android app, shipped with Fixes), once loaded. */
    @Volatile private var mono: Typeface? = null

    @Volatile private var running = false
    private var ticking = false

    private val tick = object : Runnable {
        override fun run() {
            if (!running || timers.isEmpty()) {
                ticking = false
                return
            }
            for ((label, start) in timers) label.text = elapsed(start)
            Utils.mainThread.postDelayed(this, 1000L)
        }
    }

    override fun start(context: Context) {
        running = true
        if (mono == null) {
            val app = context.applicationContext
            Utils.threadPool.execute {
                mono = loadMono(app)
                if (mono != null) Utils.mainThread.post { redrawList() }
            }
        }
        GatewayAPI.onEvent("VOICE_CHANNEL_START_TIME_UPDATE", StartTimeUpdate::class.java) { update ->
            if (!running) return@onEvent
            val start = update.voiceStartTime
            if (start == null || start <= 0L) startedAt.remove(update.id) else startedAt[update.id] = start
            redrawList()
        }
        GatewayAPI.onEvent("CHANNEL_INFO", InfoReply::class.java) { reply ->
            if (!running) return@onEvent
            // A reply to the voice fix's own request (status only) has no start times: nothing is cleared for it.
            reply.channels?.forEach { channel -> channel.voiceStartTime?.takeIf { it > 0L }?.let { startedAt[channel.id] = it } }
            redrawList()
        }
        GatewayAPI.onEvent("READY", SessionStart::class.java) { askedGuilds.clear() }
        GatewayAPI.onEvent("RESUMED", SessionStart::class.java) { askedGuilds.clear() }

        patcher.patch(
            WidgetChannelsListAdapter.ItemChannelVoice::class.java.getDeclaredMethod(
                "onConfigure",
                Int::class.javaPrimitiveType,
                ChannelListItem::class.java,
            ),
            Hook { call ->
                val holder = call.thisObject as WidgetChannelsListAdapter.ItemChannelVoice
                val item = call.args[1] as? ChannelListItemVoiceChannel ?: return@Hook
                list = WeakReference(WidgetChannelsListAdapter.ItemChannelVoice.`access$getAdapter$p`(holder))
                try {
                    configure(holder.itemView, item)
                } catch (e: Throwable) {
                    logger.error("Couldn't show the call time", e)
                }
            },
        )
    }

    private fun configure(row: View, item: ChannelListItemVoiceChannel) {
        val channel = item.channel
        val guildId = channel.i()
        val channelId = channel.k()
        ask(guildId)
        val label = label(row) ?: return
        val start = startedAt[channelId]
        if (start == null || !hasPeople(guildId, channelId)) {
            timers.remove(label)
            label.visibility = View.GONE
            return
        }
        mono?.let { if (label.typeface !== it) label.typeface = it }
        timers[label] = start
        label.text = elapsed(start)
        label.visibility = View.VISIBLE
        if (!ticking) {
            ticking = true
            Utils.mainThread.postDelayed(tick, 1000L)
        }
    }

    /**
     * The row's timer, like newer Discord's: green, at the right end of the row, before the user limit. It's put
     * between the name's column and the views after it, so while it's hidden the row lays out as Discord made it.
     */
    private fun label(row: View): TextView? {
        row.findViewById<TextView>(timerId)?.let { return it }
        val root = row as? ConstraintLayout ?: return null
        val wrapper = row.findViewById<LinearLayout>(Utils.getResId("channels_item_voice_channel_wrapper", "id")) ?: return null
        val model = row.findViewById<TextView>(Utils.getResId("channels_item_voice_channel_event_topic", "id")) ?: return null
        val wrapperParams = wrapper.layoutParams as? ConstraintLayout.LayoutParams ?: return null
        val next = wrapperParams.endToStart
        val context = row.context
        val green = Utils.getResId("status_green_600", "color")
        val label = TextView(context).apply {
            id = timerId
            setTextSize(TypedValue.COMPLEX_UNIT_PX, model.textSize)
            setTextColor(if (green != 0) ContextCompat.getColor(context, green) else Color.rgb(0x3B, 0xA5, 0x5C))
            typeface = model.typeface
            // Digits of one width, so the text doesn't shift every second.
            fontFeatureSettings = "tnum"
            maxLines = 1
            visibility = View.GONE
        }
        val params = ConstraintLayout.LayoutParams(ConstraintLayout.LayoutParams.WRAP_CONTENT, ConstraintLayout.LayoutParams.WRAP_CONTENT).apply {
            topToTop = ConstraintLayout.LayoutParams.PARENT_ID
            bottomToBottom = ConstraintLayout.LayoutParams.PARENT_ID
            if (next != ConstraintLayout.LayoutParams.UNSET) endToStart = next else endToEnd = ConstraintLayout.LayoutParams.PARENT_ID
            marginEnd = wrapperParams.marginEnd
        }
        root.addView(label, params)
        wrapperParams.endToStart = timerId
        wrapperParams.endToEnd = ConstraintLayout.LayoutParams.UNSET
        wrapper.layoutParams = wrapperParams
        return label
    }

    /** A session can outlive the last person by a moment; the time only shows while someone's in the channel. */
    private fun hasPeople(guildId: Long, channelId: Long): Boolean = try {
        StoreStream.getVoiceStates().get()[guildId]?.values?.any { it.a() == channelId } == true
    } catch (_: Throwable) {
        true
    }

    /** Asks for a server's voice channel start times (and statuses) once per session. */
    private fun ask(guildId: Long) {
        if (guildId == 0L || !askedGuilds.add(guildId)) return
        try {
            val payload = HashMap<String, Any>()
            payload["guild_id"] = guildId.toString()
            payload["fields"] = arrayListOf("status", "voice_start_time")
            if (!GatewaySend.send(REQUEST_CHANNEL_INFO, payload)) askedGuilds.remove(guildId)
        } catch (e: Throwable) {
            askedGuilds.remove(guildId)
            logger.error("Couldn't ask for the call start times", e)
        }
    }

    private fun redrawList() {
        Utils.mainThread.post { list?.get()?.notifyDataSetChanged() }
    }

    /** 4:05, or 1:04:05 past an hour. */
    private fun elapsed(startSeconds: Long): String {
        val total = Math.max(0L, System.currentTimeMillis() / 1000L - startSeconds)
        val hours = total / 3600
        val minutes = total / 60 % 60
        val seconds = total % 60
        val clock = if (hours > 0) "$hours:${two(minutes)}:${two(seconds)}" else "$minutes:${two(seconds)}"
        return clock
    }

    private fun two(value: Long): String = if (value < 10) "0$value" else value.toString()

    /**
     * The call time's font, copied from Fixes' own resources to a file once (Android only makes fonts from files or
     * assets), or null when it can't be: the row's own font stays then. Off the main thread.
     */
    private fun loadMono(context: Context): Typeface? = try {
        val file = File(context.filesDir, "fixes-fonts/call_time_mono.ttf")
        if (!file.isFile || file.length() == 0L) {
            val id = resources?.getIdentifier("call_time_mono", "raw", "com.github.yutaplug.fixes") ?: 0
            if (id == 0) throw IllegalStateException("The font isn't in Fixes' resources")
            file.parentFile?.mkdirs()
            val part = File(file.path + ".part")
            resources!!.openRawResource(id).use { input -> part.outputStream().use { input.copyTo(it) } }
            if (!part.renameTo(file)) throw IllegalStateException("Couldn't save the font")
        }
        Typeface.createFromFile(file)
    } catch (e: Throwable) {
        logger.error("Couldn't load the call time's font", e)
        null
    }

    override fun stop(context: Context) {
        running = false
        try {
            val ours = setOf(StartTimeUpdate::class.java, InfoReply::class.java, SessionStart::class.java)
            val listeners = GatewayAPI::class.java.getMethod("getRegisteredEventListeners").invoke(GatewayAPI) as MutableList<*>
            val type = Class.forName("com.aliucord.api.GatewayAPI\$RegisteredEventListener").getMethod("getType")
            listeners.removeAll { it != null && type.invoke(it) in ours }
        } catch (e: Throwable) {
            logger.error("Couldn't remove the gateway listeners", e)
        }
        Utils.mainThread.post {
            for (label in timers.keys) label.visibility = View.GONE
            timers.clear()
        }
        startedAt.clear()
        askedGuilds.clear()
    }

    private companion object {
        const val REQUEST_CHANNEL_INFO = 43
    }
}
