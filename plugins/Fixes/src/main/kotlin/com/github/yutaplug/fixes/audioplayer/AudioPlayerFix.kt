package com.github.yutaplug.fixes.audioplayer

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.net.Uri
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewParent
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RelativeLayout
import android.widget.TextView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.api.message.attachment.MessageAttachment
import com.discord.player.AppMediaPlayer
import com.discord.player.MediaSource
import com.discord.player.MediaType
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterItemAttachment
import com.discord.widgets.chat.list.entries.AttachmentEntry
import com.discord.widgets.chat.list.entries.ChatListEntry
import com.github.yutaplug.fixes.AttachmentCardSlots
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.layout.OldAudioLayoutFix
import com.github.yutaplug.fixes.ThemeUi
import com.google.android.exoplayer2.ui.DefaultTimeBar
import com.google.android.exoplayer2.ui.PlayerControlView
import com.google.android.exoplayer2.ui.PlayerView
import java.lang.ref.WeakReference

/**
 * Audio files sent in chat (and voice messages, which are .ogg files) show only as a file card in Discord 126.21;
 * newer Discord plays them in the chat.
 *
 * Under an audio file's card goes a player bar: Discord's own media controls (`exo_player_control_view`, the bar of
 * its video player: play/pause, position, seek bar, length), recolored for the card. Playback goes through Discord's
 * own ExoPlayer setup (`AppMediaPlayer`), which plays Ogg Opus voice messages on every Android version, unlike
 * Android's MediaPlayer. One file plays at a time; it keeps playing while its row is scrolled away, and its bar picks
 * it up again when it comes back.
 */
internal class AudioPlayerFix :
    Fix(
        "AudioPlayer",
        "Audio player",
        "Play audio files and voice messages sent in chat right in the chat, with a seek bar, like newer Discord.",
    ) {
    private val cardId by lazy { Utils.getResId("chat_list_item_attachment_card", "id") }

    @Volatile private var running = false

    private var player: AppMediaPlayer? = null

    /** AppMediaPlayer needs a video view to prepare; audio has nothing to show, so it's one that's never attached. */
    private var silentView: PlayerView? = null

    /** The file being played (or paused), and the bar showing it, if one's on screen. */
    private var current: String? = null
    private var shownIn: WeakReference<PlayerBar>? = null

    /** Lengths seen while playing, as the controls wrote them, so a bar shows its file's length before it's played. */
    private val lengths = HashMap<String, CharSequence>()

    override fun start(context: Context) {
        running = true
        patcher.patch(
            WidgetChatListAdapterItemAttachment::class.java.getDeclaredMethod("onConfigure", Integer.TYPE, ChatListEntry::class.java),
            Hook { call ->
                try {
                    val item = call.thisObject as WidgetChatListAdapterItemAttachment
                    bind(item.itemView, (call.args[1] as AttachmentEntry).attachment)
                } catch (e: Throwable) {
                    logger.error("Could not show an audio player", e)
                }
            },
        )
    }

    override fun stop(context: Context) {
        running = false
        shownIn?.get()?.let { showIdle(it) }
        shownIn = null
        current = null
        player?.let {
            try {
                it.c()
            } catch (_: Throwable) {
            }
        }
        player = null
        silentView = null
        lengths.clear()
    }

    private fun bind(row: View, file: MessageAttachment) {
        val card = row.findViewById<ViewGroup>(cardId) ?: return
        // Newer Discord's look (a round play button, seek bar and time, the name under it) unless the Layout tab's
        // "Old audio player layout" is on.
        val newer = !OldAudioLayoutFix.active
        // The other layout's bar, from before the option changed (rows are reused), goes away.
        (card.findViewWithTag<View>(if (newer) SLOT_TAG else NEWER_SLOT_TAG) as? PlayerBar)?.let { hide(it) }
        val bar = AttachmentCardSlots.slot(card, if (newer) NEWER_SLOT_TAG else SLOT_TAG) { PlayerBar(card.context, newer) } as? PlayerBar ?: return
        // Discord's own card contents (icon, name, size, download), which the newer layout shows its own way.
        val details = (card.getChildAt(0) as? ViewGroup)?.getChildAt(0)
        val url = file.f()
        if (card.visibility != View.VISIBLE || url == null || !isAudioName(file.a() ?: "")) {
            hide(bar)
            details?.visibility = View.VISIBLE
            return
        }
        details?.visibility = if (newer) View.GONE else View.VISIBLE
        if (newer) {
            val name = card.findViewById<TextView>(Utils.getResId("chat_list_item_attachment_name", "id"))?.text
            val size = card.findViewById<TextView>(Utils.getResId("chat_list_item_attachment_description", "id"))?.text
            bar.showDetails(listOfNotNull(name, size).filter { it.isNotEmpty() }.joinToString(" • "), card.findViewById(Utils.getResId("chat_list_item_attachment_download", "id")))
        }
        bar.url = url
        bar.visibility = View.VISIBLE
        if (url == current && player != null) showPlaying(bar) else showIdle(bar)
    }

    private fun hide(bar: PlayerBar) {
        if (shownIn?.get() === bar) showIdle(bar)
        bar.url = null
        bar.visibility = View.GONE
    }

    /** Plays [bar]'s file from the start, in place of whatever was playing. */
    private fun play(bar: PlayerBar) {
        if (!running) return
        val url = bar.url ?: return
        val context = bar.context
        val appPlayer = player ?: createPlayer(context) ?: run {
            Utils.showToast("Couldn't start the audio player")
            return
        }
        player = appPlayer
        val view = silentView ?: PlayerView(context, null).also { silentView = it }
        current = url
        try {
            appPlayer.a(MediaSource(Uri.parse(url), FEATURE_TAG, MediaType.VIDEO), true, false, 0L, view, null)
            appPlayer.d(1f)
        } catch (e: Throwable) {
            logger.error("Couldn't play $url", e)
            current = null
            Utils.showToast("Couldn't play this file")
            return
        }
        showPlaying(bar)
    }

    /** `AppMediaPlayerFactory.create(Context)`, obfuscated as `b.a.p.i.a`. */
    private fun createPlayer(context: Context): AppMediaPlayer? = try {
        Class.forName("b.a.p.i").getMethod("a", Context::class.java).invoke(null, context) as? AppMediaPlayer
    } catch (e: Throwable) {
        logger.error("Couldn't make a player", e)
        null
    }

    /** [bar] takes over the controls of what's playing (from the bar that had them, which goes idle). */
    private fun showPlaying(bar: PlayerBar) {
        val previous = shownIn?.get()
        if (previous != null && previous !== bar) showIdle(previous)
        // Shown before it gets the player: the controls only pick play or pause (and update the rest) while they're
        // visible and attached, so given the player while hidden, both icons showed on top of each other until the
        // audio started playing.
        bar.controls.visibility = View.VISIBLE
        bar.idle.visibility = View.GONE
        bar.controls.setPlayer(player?.f)
        bar.controls.j()
        // A row being drawn again (scrolled back) isn't attached yet: once more when it is.
        bar.controls.post { if (shownIn?.get() === bar) bar.controls.j() }
        shownIn = WeakReference(bar)
    }

    /** [bar] stops showing playback (which goes on) and shows a play button and its file's length, if known. */
    private fun showIdle(bar: PlayerBar) {
        if (shownIn?.get() === bar) {
            val playedUrl = current
            val length = bar.controls.findViewById<TextView>(Utils.getResId("exo_duration", "id"))?.text
            if (playedUrl != null && length != null && length.isNotEmpty() && length.toString() != "00:00") {
                lengths[playedUrl] = length
            }
            shownIn = null
        }
        bar.controls.setPlayer(null)
        bar.controls.visibility = View.GONE
        bar.idle.visibility = View.VISIBLE
        bar.idle.findViewById<TextView>(Utils.getResId("exo_duration", "id"))?.text =
            bar.url?.let { lengths[it] } ?: "--:--"
    }

    /**
     * The bar under an audio file's card: an idle copy of Discord's control layout (tap to play), and the live
     * controls, one of them shown. While a drag starts on the seek bar, the chat's panels and list don't take it.
     */
    private inner class PlayerBar(context: Context, private val newer: Boolean) : LinearLayout(context) {
        var url: String? = null
        val controls = PlayerControlView(context, null)
        val idle: View

        /** The newer layout's line under the player: name • size, and a download button. */
        private var details: TextView? = null
        private var download: View? = null

        private var seeking = false

        init {
            orientation = VERTICAL
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            val stack = FrameLayout(context)
            addView(stack, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

            controls.setShowTimeoutMs(0)
            restyle(controls.getChildAt(0))
            if (newer) {
                // The controls keep updating their own views wherever they are, so they're moved into the newer row.
                val layout = controls.getChildAt(0)
                controls.addView(newerRow(layout), FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
                layout.visibility = View.GONE
            }
            stack.addView(controls, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
            controls.visibility = View.GONE

            val inflated = LayoutInflater.from(context).inflate(Utils.getResId("exo_player_control_view", "layout"), stack, false)
            restyle(inflated)
            idle = if (newer) newerRow(inflated) else inflated
            idle.findViewById<View>(Utils.getResId("exo_pause", "id"))?.visibility = View.GONE
            idle.findViewById<TextView>(Utils.getResId("exo_position", "id"))?.text = "0:00"
            idle.findViewById<DefaultTimeBar>(Utils.getResId("exo_progress", "id"))?.isEnabled = false
            val start = View.OnClickListener { play(this) }
            idle.findViewById<View>(Utils.getResId("exo_play", "id"))?.setOnClickListener(start)
            if (newer) idle.findViewWithTag<View>(BUTTON_TAG)?.setOnClickListener(start) else (idle as? ViewGroup)?.getChildAt(0)?.setOnClickListener(start)
            stack.addView(idle, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))

            if (newer) addDetails(context)
        }

        /**
         * The newer layout's row, from Discord's control layout's own views (play, pause, position, seek bar,
         * length): a round brand-colored button with play/pause, the seek bar, then "position / length".
         */
        private fun newerRow(layout: View): View {
            fun take(name: String): View? = layout.findViewById<View>(Utils.getResId(name, "id"))?.also { (it.parent as? ViewGroup)?.removeView(it) }
            val play = take("exo_play")
            val pause = take("exo_pause")
            val position = take("exo_position")
            val progress = take("exo_progress")
            val length = take("exo_duration")
            val context = layout.context
            val brand = ThemeUi.color(context, "color_brand", Color.rgb(88, 101, 242))

            val row = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                val pad = ThemeUi.dp(context, 12)
                setPadding(pad, pad, pad, ThemeUi.dp(context, 4))
            }
            val size = ThemeUi.dp(context, 40)
            val button = FrameLayout(context).apply {
                tag = BUTTON_TAG
                background = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL
                    setColor(brand)
                }
            }
            for (icon in listOfNotNull(play, pause)) {
                (icon as? ImageView)?.imageTintList = ColorStateList.valueOf(Color.WHITE)
                icon.background = null
                button.addView(icon, FrameLayout.LayoutParams(size, size, android.view.Gravity.CENTER))
            }
            row.addView(button, LayoutParams(size, size))
            if (progress != null) {
                row.addView(progress, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = ThemeUi.dp(context, 8) })
            }
            val time = LinearLayout(context).apply { orientation = HORIZONTAL }
            if (position != null) time.addView(position)
            time.addView(
                TextView(context).apply {
                    text = " / "
                    setTextColor(ThemeUi.color(context, "colorHeaderSecondary", Color.LTGRAY))
                    textSize = (position as? TextView)?.textSize?.let { it / resources.displayMetrics.scaledDensity } ?: 14f
                },
            )
            if (length != null) time.addView(length)
            row.addView(time, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = ThemeUi.dp(context, 8) })
            return row
        }

        private fun addDetails(context: Context) {
            val line = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                val pad = ThemeUi.dp(context, 12)
                setPadding(pad, 0, pad, ThemeUi.dp(context, 10))
            }
            val muted = ThemeUi.color(context, "colorHeaderSecondary", Color.LTGRAY)
            val text = TextView(context, null, 0, com.lytefast.flexinput.R.i.UiKit_TextView_Subtext).apply {
                setTextColor(muted)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
            }
            line.addView(text, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { weight = 0f; width = ViewGroup.LayoutParams.WRAP_CONTENT })
            val icon = ImageView(context).apply {
                Utils.getResId("ic_file_download_white_24dp", "drawable").takeIf { it != 0 }?.let { setImageResource(it) }
                imageTintList = ColorStateList.valueOf(muted)
                contentDescription = "Download"
                val pad = ThemeUi.dp(context, 2)
                setPadding(pad, pad, pad, pad)
                setOnClickListener { download?.performClick() }
            }
            val iconSize = ThemeUi.dp(context, 20)
            line.addView(icon, LayoutParams(iconSize, iconSize).apply { marginStart = ThemeUi.dp(context, 6) })
            addView(line, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            details = text
        }

        /** The file's "name • size" and Discord's (hidden) download button, whose download this line's button starts. */
        fun showDetails(text: String, downloadButton: View?) {
            details?.text = if (text.isEmpty()) "" else "$text •"
            download = downloadButton
        }

        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_DOWN) seeking = onSeekBar(event)
            if (seeking) {
                val done = event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL
                keepTouch(!done)
                if (done) seeking = false
            }
            return super.dispatchTouchEvent(event)
        }

        private fun onSeekBar(event: MotionEvent): Boolean {
            if (controls.visibility != View.VISIBLE) return false
            val bar = controls.findViewById<View>(Utils.getResId("exo_progress", "id")) ?: return false
            val where = IntArray(2)
            bar.getLocationOnScreen(where)
            val slack = ThemeUi.dp(context, 12)
            return event.rawX >= where[0] && event.rawX <= where[0] + bar.width &&
                event.rawY >= where[1] - slack && event.rawY <= where[1] + bar.height + slack
        }

        /** Some of Discord's containers don't pass a disallow-intercept up, so it's asked of every ancestor. */
        private fun keepTouch(keep: Boolean) {
            var ancestor: ViewParent? = parent
            while (ancestor != null) {
                ancestor.requestDisallowInterceptTouchEvent(keep)
                ancestor = ancestor.parent
            }
        }
    }

    /**
     * Fits Discord's control layout (made for over a video: a dark translucent bar, white text, pinned to the bottom of
     * a full-height frame) into the card: no background, the theme's text and icon colors, only as tall as its row.
     */
    private fun restyle(root: View?) {
        val layout = root as? RelativeLayout ?: return
        val context = layout.context
        layout.layoutParams = (layout.layoutParams ?: ViewGroup.LayoutParams(0, 0)).apply {
            width = ViewGroup.LayoutParams.MATCH_PARENT
            height = ViewGroup.LayoutParams.WRAP_CONTENT
        }
        val row = layout.getChildAt(0) ?: return
        (row.layoutParams as? RelativeLayout.LayoutParams)?.removeRule(RelativeLayout.ALIGN_PARENT_BOTTOM)
        row.background = null
        val pad = ThemeUi.dp(context, 8)
        row.setPadding(pad, 0, pad, pad)

        val text = ThemeUi.color(context, "colorHeaderSecondary", Color.LTGRAY)
        val icon = ColorStateList.valueOf(ThemeUi.color(context, "colorInteractiveNormal", Color.LTGRAY))
        for (name in arrayOf("exo_position", "exo_duration")) {
            layout.findViewById<TextView>(Utils.getResId(name, "id"))?.setTextColor(text)
        }
        for (name in arrayOf("exo_play", "exo_pause")) {
            layout.findViewById<ImageView>(Utils.getResId(name, "id"))?.imageTintList = icon
        }
        layout.findViewById<DefaultTimeBar>(Utils.getResId("exo_progress", "id"))?.apply {
            val brand = ThemeUi.color(context, "color_brand", Color.rgb(88, 101, 242))
            val track = ThemeUi.color(context, "primary_500", Color.GRAY)
            setPlayedColor(brand)
            setScrubberColor(brand)
            setBufferedColor(Color.argb(160, Color.red(track), Color.green(track), Color.blue(track)))
            setUnplayedColor(Color.argb(90, Color.red(track), Color.green(track), Color.blue(track)))
        }
    }

    private fun isAudioName(name: String): Boolean {
        val dot = name.lastIndexOf('.')
        return dot >= 0 && AUDIO_EXTENSIONS.contains(name.substring(dot + 1).lowercase())
    }

    private companion object {
        const val SLOT_TAG = "fixes.audioPlayer"
        const val NEWER_SLOT_TAG = "fixes.audioPlayerNewer"
        const val BUTTON_TAG = "fixes.audioPlayerButton"
        const val FEATURE_TAG = "FixesAudioPlayer"

        val AUDIO_EXTENSIONS = hashSetOf("mp3", "ogg", "oga", "opus", "wav", "m4a", "m4b", "aac", "flac", "mka", "weba", "amr")
    }
}
