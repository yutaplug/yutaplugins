package com.github.yutaplug.fixes.embedplayer

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Resources
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.TextureView
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import b.i.a.c.d3.o
import com.aliucord.Utils
import com.google.android.exoplayer2.ui.DefaultTimeBar
import com.github.yutaplug.fixes.ThemeUi
import com.lytefast.flexinput.R

/**
 * A video being played, with its controls over it: a bar at the top (quality, download, captions, speed, full
 * screen), a play button in the middle, and the time with a seek bar at the bottom. The same view is used in the chat
 * and in full screen. Nothing in it scrolls, so the chat always can.
 */
@SuppressLint("ViewConstructor")
internal class VideoStage(
    context: Context,
    private val player: StreamPlayer,
    icons: Resources?,
    private val fullscreen: Boolean,
    private val actions: Actions,
) : FrameLayout(context), PlaybackView {
    interface Actions {
        /** Opens the full screen, or closes it when this is it. */
        fun toggleFullscreen(stage: VideoStage)

        /** Opens the video on its site. */
        fun openLink(context: Context, playback: Playback)

        /** The error was tapped away, or the full screen has nothing to show anymore. */
        fun close(stage: VideoStage)

        /** How many seconds a double tap on a side skips, or 0 when it's off. */
        fun skipSeconds(): Int
    }

    val picture = TextureView(context)
    private val shade = View(context)
    private val captions = text(14f)
    private val controls = FrameLayout(context)
    private val top = LinearLayout(context)
    private val bottom = LinearLayout(context)
    private val quality = text(14f)
    private val download = icon(discordIcon("ic_file_download_white_24dp"), "Download")
    private val subtitles = icon(0, "Captions")
    private val speed = icon(discordIcon("exo_ic_speed"), "Speed")
    private val size = icon(
        discordIcon(if (fullscreen) "exo_ic_fullscreen_exit" else "exo_ic_fullscreen_enter"),
        if (fullscreen) "Exit full screen" else "Full screen",
    )
    private val play = ImageView(context)
    private val waiting = ProgressBar(context)
    private val passed = text(12f)
    private val total = text(12f)
    private val seek = DefaultTimeBar(context, null)
    private val error = LinearLayout(context)
    private val errorText = text(14f)
    private val errorLink = text(14f)
    private val errorAgain = text(14f)

    private var seeking = false
    private var shown = true
    private var shownPlaying: Boolean? = null
    private val hideLater = Runnable { if (player.isPlaying && !seeking) showControls(false) }

    private val captionsOn = own(icons, "ic_closed_captions_24dp")
    private val captionsOff = own(icons, "ic_closed_captions_off_24dp")

    private val taps = SkipTaps()

    /** Where the finger went down, or -1 when a tap didn't come from one. */
    private var tapX = -1f
    private val skipped = text(12f)
    private val hideSkipped = Runnable { skipped.visibility = View.GONE }
    private val singleTap = Runnable { showControls(!shown) }

    init {
        // A tap inside never reaches the embed under it.
        isClickable = true
        addView(picture, LayoutParams(-1, -1, Gravity.CENTER))
        shade.setBackgroundColor(0x66000000)
        addView(shade, LayoutParams(-1, -1))

        captions.gravity = Gravity.CENTER
        captions.setBackgroundColor(0xB3000000.toInt())
        val pad = dp(4)
        captions.setPadding(pad, dp(1), pad, dp(1))
        captions.visibility = View.GONE
        addView(captions, LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { setMargins(dp(8), 0, dp(8), dp(8)) })

        buildControls()
        addView(controls, LayoutParams(-1, -1))

        skipped.gravity = Gravity.CENTER
        skipped.setPadding(dp(10), dp(6), dp(10), dp(6))
        skipped.background = GradientDrawable().apply {
            cornerRadius = dp(8).toFloat()
            setColor(0x99000000.toInt())
        }
        skipped.visibility = View.GONE
        addView(skipped, LayoutParams(-2, -2))

        waiting.indeterminateTintList = ColorStateList.valueOf(Color.WHITE)
        addView(waiting, LayoutParams(dp(40), dp(40), Gravity.CENTER))

        error.orientation = LinearLayout.VERTICAL
        error.gravity = Gravity.CENTER
        error.setBackgroundColor(0xCC000000.toInt())
        errorText.gravity = Gravity.CENTER
        errorText.maxLines = 3
        errorAgain.text = "Try again"
        // Side by side: a small embed has no room for three lines.
        val links = LinearLayout(context)
        for (link in arrayOf(errorAgain, errorLink)) {
            link.setTextColor(ThemeUi.color(context, "colorTextLink", Color.rgb(0, 175, 244)))
            link.setPadding(dp(8), dp(8), dp(8), dp(8))
            links.addView(link, LinearLayout.LayoutParams(-2, -2))
        }
        error.setPadding(dp(12), 0, dp(12), 0)
        error.addView(errorText, LinearLayout.LayoutParams(-2, -2))
        error.addView(links, LinearLayout.LayoutParams(-2, -2))
        errorAgain.setOnClickListener { player.retry() }
        error.setOnClickListener { actions.close(this) }
        errorLink.setOnClickListener { player.playback?.let { actions.openLink(context, it) } }
        error.visibility = View.GONE
        addView(error, LayoutParams(-1, -1))

        setOnClickListener { tapped() }
    }

    // region double tap

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) tapX = event.x
        return super.onTouchEvent(event)
    }

    /** On a side, a tap waits a moment for a second one. In the middle it shows or hides the controls at once. */
    private fun tapped() {
        val side = SkipTaps.sideAt(tapX, width)
        tapX = -1f
        removeCallbacks(singleTap)
        val now = player.playback
        val canSkip = side != 0 && now?.stream != null && !now.stream!!.live && now.problem == null && player.length > 0
        val seconds = if (canSkip) actions.skipSeconds() else 0
        if (seconds == 0) {
            showControls(!shown)
            return
        }
        val timeout = ViewConfiguration.getDoubleTapTimeout().toLong()
        if (taps.tap(side, SystemClock.uptimeMillis(), timeout)) skip(side, seconds) else postDelayed(singleTap, timeout)
    }

    private fun skip(side: Int, seconds: Int) {
        player.seekTo(Math.max(0L, Math.min(player.length, player.position + side * seconds * 1000L)))
        if (shown) keepControls()

        val all = taps.skips * seconds
        skipped.text = "$all seconds"
        val arrows = resources.getDrawable(discordIcon(if (side < 0) "exo_icon_rewind" else "exo_icon_fastforward"), null).mutate()
        arrows.setTint(Color.WHITE)
        arrows.setBounds(0, 0, dp(24), dp(24))
        skipped.setCompoundDrawables(null, arrows, null, null)
        val params = skipped.layoutParams as LayoutParams
        // Left is back in every language, like on the seek bar.
        @SuppressLint("RtlHardcoded")
        params.gravity = Gravity.CENTER_VERTICAL or (if (side < 0) Gravity.LEFT else Gravity.RIGHT)
        val margin = width / 16
        params.setMargins(margin, 0, margin, 0)
        skipped.layoutParams = params
        skipped.visibility = View.VISIBLE
        removeCallbacks(hideSkipped)
        postDelayed(hideSkipped, SkipTaps.MORE_MS)
    }

    // endregion

    private fun buildControls() {
        val dark = 0x99000000.toInt()
        top.setBackgroundColor(dark)
        top.gravity = Gravity.CENTER_VERTICAL or Gravity.END
        quality.gravity = Gravity.CENTER
        quality.maxLines = 1
        quality.contentDescription = "Quality"
        for (button in arrayOf(quality, download, subtitles, speed, size)) top.addView(button)
        // The bars themselves aren't the video: a tap next to a button does nothing.
        top.isClickable = true
        controls.addView(top, LayoutParams(-1, -2, Gravity.TOP))

        val circle = GradientDrawable()
        circle.shape = GradientDrawable.OVAL
        circle.setColor(dark)
        play.background = circle
        play.imageTintList = ColorStateList.valueOf(Color.WHITE)
        play.setOnClickListener { player.toggle() }
        controls.addView(play, LayoutParams(dp(48), dp(48), Gravity.CENTER))

        bottom.setBackgroundColor(dark)
        bottom.gravity = Gravity.CENTER_VERTICAL
        bottom.isClickable = true
        bottom.setPadding(dp(8), 0, dp(8), 0)
        seek.setPlayedColor(Color.WHITE)
        seek.setScrubberColor(Color.WHITE)
        seek.setBufferedColor(0x80FFFFFF.toInt())
        seek.setUnplayedColor(0x4DFFFFFF)
        seek.b(Seeking())
        bottom.addView(passed, LinearLayout.LayoutParams(-2, -2))
        bottom.addView(seek, LinearLayout.LayoutParams(0, dp(26), 1f))
        bottom.addView(total, LinearLayout.LayoutParams(-2, -2))
        controls.addView(bottom, LayoutParams(-1, dp(32), Gravity.BOTTOM))

        quality.setOnClickListener { pickQuality() }
        download.setOnClickListener { pickDownload() }
        subtitles.setOnClickListener { pickCaptions() }
        speed.setOnClickListener { pickSpeed() }
        size.setOnClickListener { actions.toggleFullscreen(this) }
    }

    // region sheets

    private fun pickQuality() {
        val now = player.playback ?: return
        val stream = now.stream ?: return
        // A video of plain files has no automatic quality: the phone's screen decides.
        val automatic = stream.hls != null
        val names = ArrayList<String>()
        if (automatic) names.add("Auto")
        for (version in stream.versions) names.add(version.label)
        val before = if (automatic) 1 else 0
        val selected = now.version?.let { stream.versions.indexOf(it) + before } ?: 0
        PlayerSheet(context, "Quality", names, selected) { player.setVersion(stream.versions.getOrNull(it - before)) }.show()
    }

    private fun pickCaptions() {
        val now = player.playback ?: return
        val tracks = now.stream?.captions ?: return
        val selected = now.track?.let { tracks.indexOf(it) + 1 } ?: 0
        PlayerSheet(context, "Captions", listOf("Off") + tracks.map { it.label }, selected) { player.setCaptions(tracks.getOrNull(it - 1)) }.show()
    }

    private fun pickSpeed() {
        val now = player.playback ?: return
        val names = SPEEDS.map { if (it == 1f) "Normal" else it.toString().removeSuffix(".0") + "x" }
        PlayerSheet(context, "Speed", names, SPEEDS.indexOf(now.speed)) { player.setSpeed(SPEEDS[it]) }.show()
    }

    private fun pickDownload() {
        val now = player.playback ?: return
        val stream = now.stream ?: return
        val versions = stream.downloads(VideoDownload.canJoin)
        val names = ArrayList<String>()
        for (version in versions) names.add(version.label)
        if (stream.audio != null) names.add("Audio only")
        val title = stream.title ?: now.title
        PlayerSheet(context, "Download", names, -1) { VideoDownload.start(context.applicationContext, stream, versions.getOrNull(it), title) }.show()
    }

    // endregion

    private inner class Seeking : o.a {
        /** The bar was touched. */
        override fun m(bar: o, position: Long) {
            seeking = true
            removeCallbacks(hideLater)
            passed.text = timeOf(position)
        }

        /** Moved. */
        override fun k(bar: o, position: Long) {
            passed.text = timeOf(position)
        }

        /** Let go. */
        override fun l(bar: o, position: Long, canceled: Boolean) {
            seeking = false
            if (!canceled) player.seekTo(position)
            keepControls()
        }
    }

    private fun showControls(show: Boolean) {
        shown = show
        controls.visibility = if (show) View.VISIBLE else View.GONE
        // The captions stay above the bar.
        (captions.layoutParams as LayoutParams).bottomMargin = dp(if (show) 40 else 8)
        captions.requestLayout()
        if (show) keepControls() else removeCallbacks(hideLater)
    }

    /** They hide by themselves, a while after the last touch and only while it plays. */
    private fun keepControls() {
        removeCallbacks(hideLater)
        if (player.isPlaying) postDelayed(hideLater, HIDE_MS)
    }

    override fun refresh() {
        val now = player.playback
        if (now == null) {
            if (fullscreen) actions.close(this)
            return
        }
        val stream = now.stream
        val problem = now.problem
        error.visibility = if (problem == null) View.GONE else View.VISIBLE
        errorText.text = problem ?: ""
        errorLink.text = "Open in ${now.link.service.title}"
        waiting.visibility = if (player.isWaiting) View.VISIBLE else View.GONE
        // The embed's own picture stays until the video has one.
        setBackgroundColor(if (now.hasPicture || fullscreen) Color.BLACK else Color.TRANSPARENT)
        shade.visibility = if (now.hasPicture) View.GONE else View.VISIBLE

        val live = stream?.live == true
        quality.visibility = if (stream != null && stream.versions.size > 1) View.VISIBLE else View.GONE
        quality.text = now.version?.label ?: "Auto"
        download.visibility = if (stream != null && !live && (stream.audio != null || stream.downloads(VideoDownload.canJoin).isNotEmpty())) View.VISIBLE else View.GONE
        subtitles.visibility = if (stream?.captions?.isNotEmpty() == true) View.VISIBLE else View.GONE
        // Filled while they're on, an outline while they're off.
        val captionIcon = if (now.track != null) captionsOn else captionsOff
        if (subtitles.drawable !== captionIcon) {
            subtitles.setImageDrawable(captionIcon)
            subtitles.contentDescription = if (now.track != null) "Captions, on" else "Captions, off"
        }
        speed.visibility = if (stream != null && !live) View.VISIBLE else View.GONE
        seek.visibility = if (live) View.INVISIBLE else View.VISIBLE
        total.visibility = if (live) View.GONE else View.VISIBLE
        fitButtons()
        fitPicture()

        play.visibility = if (player.isWaiting || problem != null) View.INVISIBLE else View.VISIBLE
        val playing = player.wantsToPlay
        if (playing != shownPlaying) {
            shownPlaying = playing
            play.setImageResource(discordIcon(if (playing) "exo_icon_pause" else "exo_icon_play"))
            play.contentDescription = if (playing) "Pause" else "Play"
            // Paused, they stay; playing again, they go after a while.
            if (playing) keepControls() else showControls(true)
        } else if (shown) {
            keepControlsIfNew()
        }
        keepScreenOn = playing
        progress()
    }

    private var timedFor = false

    /** The first time it really plays (after loading), the wait to hide them starts. */
    private fun keepControlsIfNew() {
        val playing = player.isPlaying
        if (playing && !timedFor) keepControls()
        timedFor = playing
    }

    override fun progress() {
        val now = player.playback ?: return
        val at = player.position
        val line = now.captions?.at(at)
        if (line == null) {
            if (captions.visibility != View.GONE) captions.visibility = View.GONE
        } else {
            if (captions.text?.toString() != line) captions.text = line
            if (captions.visibility != View.VISIBLE) captions.visibility = View.VISIBLE
        }
        if (!shown) return
        if (now.stream?.live == true) {
            if (passed.text?.toString() != "LIVE") passed.text = "LIVE"
            return
        }
        seek.setDuration(player.length)
        seek.setBufferedPosition(player.buffered)
        if (!seeking) {
            seek.setPosition(at)
            setTime(passed, at)
        }
        setTime(total, player.length)
    }

    private fun setTime(view: TextView, time: Long) {
        val text = timeOf(time)
        if (view.text?.toString() != text) view.text = text
    }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        super.onSizeChanged(width, height, oldWidth, oldHeight)
        // Sizes set while Android is laying the view out are ignored.
        post {
            fitButtons()
            fitPicture()
        }
    }

    /** As big as they are in newer Discord, or smaller when the embed is too narrow for all of them. */
    private fun fitButtons() {
        if (width == 0) return
        val buttons = arrayOf(quality, download, subtitles, speed, size)
        var count = 0
        for (button in buttons) if (button.visibility != View.GONE) count++
        if (count == 0) return
        // "1080p60" is wider than an icon, and stays on one line.
        val small = width < dp(40) * count + dp(32)
        quality.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (small) 11f else 14f)
        val hasQuality = quality.visibility != View.GONE
        val name = if (hasQuality) Math.ceil(quality.paint.measureText(quality.text.toString()).toDouble()).toInt() + dp(if (small) 6 else 12) else 0
        val icons = if (hasQuality) count - 1 else count
        val side = if (icons > 0) Math.max(0, Math.min(dp(40), (width - name) / icons)) else dp(40)
        val inset = Math.min(dp(8), side / 5)
        for (button in buttons) {
            val wide = if (button === quality) name else side
            val params = button.layoutParams
            if (params.width != wide || params.height != side) {
                params.width = wide
                params.height = side
                button.layoutParams = params
            }
            if (button !== quality) button.setPadding(inset, inset, inset, inset)
        }
        val round = Math.max(dp(32), Math.min(dp(if (fullscreen) 64 else 48), Math.min(width, height) / 3))
        val pad = round / 5
        val params = play.layoutParams
        if (params.width != round) {
            params.width = round
            params.height = round
            play.layoutParams = params
        }
        play.setPadding(pad, pad, pad, pad)
    }

    /** The whole video, as big as fits. */
    private fun fitPicture() {
        val now = player.playback ?: return
        if (width == 0 || height == 0 || now.width == 0 || now.height == 0) return
        val scale = Math.min(width.toFloat() / now.width, height.toFloat() / now.height)
        val wide = Math.round(now.width * scale)
        val high = Math.round(now.height * scale)
        val params = picture.layoutParams
        // A pixel of difference isn't worth a black line next to the video.
        val fits = Math.abs(wide - width) <= 2 && Math.abs(high - height) <= 2
        val toWidth = if (fits) -1 else wide
        val toHeight = if (fits) -1 else high
        if (params.width == toWidth && params.height == toHeight) return
        params.width = toWidth
        params.height = toHeight
        picture.layoutParams = params
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (fullscreen) player.showFullscreen(this) else player.showIn(this)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(hideLater)
        removeCallbacks(singleTap)
        removeCallbacks(hideSkipped)
        skipped.visibility = View.GONE
        keepScreenOn = false
        player.hide(this)
        super.onDetachedFromWindow()
    }

    private fun dp(value: Int) = ThemeUi.dp(context, value)

    private fun discordIcon(name: String) = Utils.getResId(name, "drawable")

    /** One of Fixes' own icons. */
    private fun own(icons: Resources?, name: String): Drawable? {
        val id = icons?.getIdentifier(name, "drawable", "com.github.yutaplug.fixes") ?: 0
        return if (id != 0) icons!!.getDrawable(id, null) else null
    }

    private fun text(size: Float) = TextView(context, null, 0, R.i.UiKit_TextView_Subtext).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        setTextColor(Color.WHITE)
    }

    private fun icon(id: Int, name: String) = ImageView(context).apply {
        if (id != 0) setImageResource(id)
        imageTintList = ColorStateList.valueOf(Color.WHITE)
        contentDescription = name
    }

    companion object {
        private const val HIDE_MS = 3000L
        private val SPEEDS = listOf(0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)

        /** `01:23`, or `1:02:03`. */
        fun timeOf(ms: Long): String {
            val seconds = ms / 1000
            val hours = seconds / 3600
            val minutes = seconds / 60 % 60
            val rest = two(minutes) + ":" + two(seconds % 60)
            return if (hours > 0) "$hours:$rest" else rest
        }

        private fun two(value: Long) = if (value < 10) "0$value" else value.toString()
    }
}
