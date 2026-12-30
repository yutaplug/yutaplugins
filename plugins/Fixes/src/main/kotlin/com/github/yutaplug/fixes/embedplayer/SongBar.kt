package com.github.yutaplug.fixes.embedplayer

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import b.i.a.c.d3.o
import com.aliucord.Utils
import com.github.yutaplug.fixes.ThemeUi
import com.google.android.exoplayer2.ui.DefaultTimeBar
import com.lytefast.flexinput.R

/**
 * The player under a SoundCloud or Spotify embed, whose cover and title are the embed's own: a play button, what's
 * playing, and a seek bar. An album or set also has buttons for the next and previous song.
 */
@SuppressLint("ViewConstructor")
internal class SongBar(context: Context, private val actions: Actions) :
    LinearLayout(context),
    PlaybackView {
    interface Actions {
        /** What plays the embed [key], if it's being played. */
        fun playerOf(key: String): StreamPlayer?

        fun play(bar: SongBar)

        fun openLink(context: Context, link: ServiceLink)
    }

    /** The embed it's under. */
    var key = ""
        private set
    private var link: ServiceLink? = null

    private val play = ImageView(context)
    private val waiting = ProgressBar(context)
    private val state = text(13f)
    private val open = text(13f)
    private val passed = text(12f)
    private val total = text(12f)
    private val seek = DefaultTimeBar(context, null)
    private val previous = icon("exo_icon_previous", "Previous")
    private val next = icon("exo_icon_next", "Next")
    private var seeking = false
    private var shownPlaying: Boolean? = null

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        val brand = ThemeUi.color(context, "color_brand", Color.rgb(88, 101, 242))
        val button = FrameLayout(context)
        val circle = GradientDrawable()
        circle.shape = GradientDrawable.OVAL
        circle.setColor(brand)
        play.background = circle
        play.imageTintList = ColorStateList.valueOf(Color.WHITE)
        val pad = dp(8)
        play.setPadding(pad, pad, pad, pad)
        play.setOnClickListener { toggle() }
        button.addView(play, FrameLayout.LayoutParams(dp(40), dp(40)))
        waiting.indeterminateTintList = ColorStateList.valueOf(Color.WHITE)
        button.addView(waiting, FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
        addView(button, LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(8) })

        val column = LinearLayout(context)
        column.orientation = VERTICAL
        val line = LinearLayout(context)
        line.gravity = Gravity.CENTER_VERTICAL
        state.maxLines = 1
        state.ellipsize = TextUtils.TruncateAt.END
        open.setTextColor(ThemeUi.color(context, "colorTextLink", Color.rgb(0, 175, 244)))
        open.setPadding(dp(8), 0, 0, 0)
        open.setOnClickListener { link?.let { actions.openLink(context, it) } }
        line.addView(state, LayoutParams(0, -2, 1f))
        line.addView(open, LayoutParams(-2, -2))
        column.addView(line, LayoutParams(-1, -2))

        val times = LinearLayout(context)
        times.gravity = Gravity.CENTER_VERTICAL
        val track = ThemeUi.color(context, "colorInteractiveNormal", Color.LTGRAY) and 0xFFFFFF
        seek.setPlayedColor(brand)
        seek.setScrubberColor(brand)
        seek.setBufferedColor(track or (0x66 shl 24))
        seek.setUnplayedColor(track or (0x33 shl 24))
        seek.b(Seeking())
        times.addView(passed, LayoutParams(-2, -2))
        times.addView(seek, LayoutParams(0, dp(26), 1f))
        times.addView(total, LayoutParams(-2, -2))
        previous.setOnClickListener { move(-1) }
        next.setOnClickListener { move(1) }
        times.addView(previous, LayoutParams(dp(28), dp(28)).apply { marginStart = dp(4) })
        times.addView(next, LayoutParams(dp(28), dp(28)))
        column.addView(times, LayoutParams(-1, -2))
        addView(column, LayoutParams(0, -2, 1f))
    }

    /** Null while this embed isn't played. */
    private val player: StreamPlayer? get() = actions.playerOf(key)

    /** What its play button does. */
    fun toggle() {
        val player = player
        if (player != null && player.playback?.problem == null) player.toggle() else actions.play(this)
    }

    private fun move(songs: Int) {
        val player = player ?: return
        player.playback?.let { player.playSong(it.songIndex + songs) }
    }

    /** The play button on the embed's cover, which does the same as this bar's, if it has one. */
    var coverIcon: ImageView? = null
        set(icon) {
            if (field !== icon) coverPlaying = false
            field = icon
        }
    private var coverPlaying = false

    /** As wide as it looks good, or as the embed has room for: Discord's own widths don't count the embed's padding. */
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val room = MeasureSpec.getSize(widthMeasureSpec)
        val width = when (MeasureSpec.getMode(widthMeasureSpec)) {
            MeasureSpec.EXACTLY -> room
            MeasureSpec.AT_MOST -> Math.min(room, dp(340))
            else -> dp(340)
        }
        super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), heightMeasureSpec)
    }

    fun show(key: String, link: ServiceLink) {
        this.key = key
        this.link = link
        val player = player
        if (player != null && isAttachedToWindow) player.showIn(this) else refresh()
    }

    private inner class Seeking : o.a {
        override fun m(bar: o, position: Long) {
            seeking = true
            passed.text = VideoStage.timeOf(position)
        }

        override fun k(bar: o, position: Long) {
            passed.text = VideoStage.timeOf(position)
        }

        override fun l(bar: o, position: Long, canceled: Boolean) {
            seeking = false
            if (!canceled) player?.seekTo(position)
        }
    }

    override fun refresh() {
        val link = link ?: return
        val player = player
        val now = player?.playback
        val problem = now?.problem
        val busy = player?.isWaiting == true
        waiting.visibility = if (busy) View.VISIBLE else View.GONE
        play.imageAlpha = if (busy) 0 else 255
        val playing = player?.wantsToPlay == true
        if (playing != shownPlaying) {
            shownPlaying = playing
            play.setImageResource(Utils.getResId(if (playing) "exo_icon_pause" else "exo_icon_play", "drawable"))
            play.contentDescription = if (playing) "Pause" else "Play"
        }
        // It has no loading circle of its own, so it changes as soon as it's tapped.
        val started = playing || (now != null && now.loading)
        if (started != coverPlaying) {
            coverPlaying = started
            coverIcon?.setImageResource(Utils.getResId(if (started) "exo_icon_pause" else "ic_play_arrow_24dp", "drawable"))
        }
        val songs = now?.songs ?: emptyList()
        val song = now?.stream?.title ?: songs.getOrNull(now?.songIndex ?: 0)?.title?.takeIf { it.isNotEmpty() }
        val preview = link.service == Service.SPOTIFY || now?.stream?.preview == true
        state.maxLines = if (problem != null) 2 else 1
        state.text = when {
            problem != null -> problem
            songs.isNotEmpty() && song != null -> "${now!!.songIndex + 1}. $song"
            preview -> "Preview"
            else -> link.service.title
        }
        // Spotify only gives a part of the song: the rest is there.
        open.visibility = if (problem != null || preview) View.VISIBLE else View.GONE
        open.text = "Open in ${link.service.title}"
        previous.visibility = if (songs.size > 1) View.VISIBLE else View.GONE
        next.visibility = previous.visibility
        previous.alpha = if (now != null && now.songIndex > 0) 1f else 0.4f
        next.alpha = if (now != null && now.songIndex + 1 < songs.size) 1f else 0.4f
        seek.isEnabled = now?.stream != null
        progress()
    }

    override fun progress() {
        val player = player?.takeIf { it.playback?.stream != null }
        val length = player?.length ?: 0L
        seek.setDuration(length)
        seek.setBufferedPosition(player?.buffered ?: 0L)
        if (!seeking) {
            val at = player?.position ?: 0L
            seek.setPosition(at)
            setTime(passed, VideoStage.timeOf(at))
        }
        setTime(total, if (length > 0) VideoStage.timeOf(length) else "--:--")
    }

    private fun setTime(view: TextView, text: String) {
        if (view.text?.toString() != text) view.text = text
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        val player = player
        if (player != null) player.showIn(this) else refresh()
    }

    override fun onDetachedFromWindow() {
        player?.hide(this)
        super.onDetachedFromWindow()
    }

    private fun dp(value: Int) = ThemeUi.dp(context, value)

    private fun text(size: Float) = TextView(context, null, 0, R.i.UiKit_TextView_Subtext).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        setTextColor(ThemeUi.color(context, "colorHeaderSecondary", Color.LTGRAY))
    }

    private fun icon(name: String, label: String) = ImageView(context).apply {
        setImageResource(Utils.getResId(name, "drawable"))
        imageTintList = ColorStateList.valueOf(ThemeUi.color(context, "colorInteractiveNormal", Color.LTGRAY))
        contentDescription = label
        val pad = dp(4)
        setPadding(pad, pad, pad, pad)
    }
}
