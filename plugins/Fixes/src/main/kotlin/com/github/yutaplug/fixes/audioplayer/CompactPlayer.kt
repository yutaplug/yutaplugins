package com.github.yutaplug.fixes.audioplayer

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewParent
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.aliucord.Utils
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.modernlayout.ModernColors

/**
 * Newer Discord's audio player, in one line: a round play button, then the file's name and size over a thin progress
 * bar (or, for a voice message, its waveform), the time, and a download button. The fix tells it what to show
 * ([show]) and hears the taps through [actions].
 */
@SuppressLint("ViewConstructor")
internal class CompactPlayer(context: Context, private val actions: Actions) : LinearLayout(context) {
    interface Actions {
        fun toggle(player: CompactPlayer)

        fun seek(player: CompactPlayer, fraction: Float)

        fun download(player: CompactPlayer)

        /** The time was held. */
        fun details(player: CompactPlayer)

        /** The speed button of a voice message was tapped. */
        fun speed(player: CompactPlayer)
    }

    /** Whether this shows a voice message, with its waveform. */
    var isVoice = false
        private set

    /** The file this shows, or null while the row holds no audio. */
    var url: String? = null

    /** [url] as the fix tells files apart (without the link's signature). */
    var key: String? = null

    /** The attachment's id, or 0 while the row holds no audio. */
    var fileId = 0L

    /** The message [url] is in, for the floating player. */
    var from: PlayedFrom? = null

    /** What holding the time shows. */
    var track: Track? = null

    private val playIcon = Utils.getResId("exo_icon_play", "drawable").takeIf { it != 0 } ?: Utils.getResId("ic_play_arrow_24dp", "drawable")
    private val pauseIcon = Utils.getResId("exo_icon_pause", "drawable")

    private val icon = ImageView(context).apply {
        imageTintList = ColorStateList.valueOf(Color.WHITE)
        setImageResource(playIcon)
    }
    private var iconPlaying = false

    /** The name is fitted right before it's measured, when the room for it is known. */
    private val fileLines = object : LinearLayout(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            fitName(MeasureSpec.getSize(widthMeasureSpec))
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }.apply { orientation = VERTICAL }
    private val name = line(14f, ThemeUi.color(context, "colorHeaderPrimary", Color.WHITE))
    private val fullNameSize = name.textSize

    /** Whether a name that's too long gets smaller, and the text and width [name] was last fitted for. */
    private var shrinkName = false
    private var fittedName = ""
    private var fittedWidth = -1
    private val size = line(12f, ThemeUi.color(context, "colorHeaderSecondary", Color.LTGRAY))
    private val progress = Strip(context, false)
    private val waveform = Strip(context, true)

    private val time = TextView(context, null, 0, com.lytefast.flexinput.R.i.UiKit_TextView_Subtext).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        setTextColor(ThemeUi.color(context, "colorHeaderSecondary", Color.LTGRAY))
        fontFeatureSettings = "tnum"
        maxLines = 1
        gravity = Gravity.END
        // Easier to hold: as tall as the play button.
        val room = ThemeUi.dp(context, 10)
        setPadding(0, room, 0, room)
        setOnLongClickListener {
            actions.details(this@CompactPlayer)
            true
        }
    }

    /** The time's text with its digits as zeros, for which [time]'s width was last set. */
    private var timeShape = ""

    /** The widest digit in [time]'s font, so the time is as wide for every value of the same form. */
    private val widestDigit: Char by lazy {
        var widest = '0'
        var most = 0f
        var digit = '0'
        while (digit <= '9') {
            val width = time.paint.measureText(digit.toString())
            if (width > most) {
                most = width
                widest = digit
            }
            digit++
        }
        widest
    }

    private val download = ImageView(context).apply {
        val attr = Utils.getResId("ic_file_download_opaque", "attr")
        val found = TypedValue()
        if (attr != 0 && context.theme.resolveAttribute(attr, found, true) && found.resourceId != 0) {
            setImageResource(found.resourceId)
        } else {
            Utils.getResId("ic_file_download_white_24dp", "drawable").takeIf { it != 0 }?.let { setImageResource(it) }
        }
        contentDescription = "Download"
        val pad = ThemeUi.dp(context, 4)
        setPadding(pad, pad, pad, pad)
        setOnClickListener { actions.download(this@CompactPlayer) }
    }

    /** Shows the speed voice messages play at. Always as wide, so the waveform doesn't change with it. */
    private val speed = TextView(context, null, 0, com.lytefast.flexinput.R.i.UiKit_TextView_Subtext).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        setTextColor(ThemeUi.color(context, "colorHeaderSecondary", Color.LTGRAY))
        maxLines = 1
        gravity = Gravity.CENTER
        val pill = GradientDrawable().apply {
            cornerRadius = ThemeUi.dp(context, 12).toFloat()
            setColor(ModernColors.button(context))
        }
        // The pill is lower than what can be tapped.
        val inset = ThemeUi.dp(context, 6)
        background = InsetDrawable(pill, 0, inset, 0, inset)
        setPadding(0, 0, 0, 0)
        visibility = View.GONE
        setOnClickListener { actions.speed(this@CompactPlayer) }
    }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        val pad = ThemeUi.dp(context, 10)
        setPadding(pad, pad, ThemeUi.dp(context, 6), pad)

        val buttonSize = ThemeUi.dp(context, 40)
        val button = FrameLayout(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(ThemeUi.color(context, "color_brand", Color.rgb(88, 101, 242)))
            }
            contentDescription = "Play"
            setOnClickListener { actions.toggle(this@CompactPlayer) }
        }
        val iconSize = ThemeUi.dp(context, 24)
        button.addView(icon, FrameLayout.LayoutParams(iconSize, iconSize, Gravity.CENTER))
        addView(button, LayoutParams(buttonSize, buttonSize))

        fileLines.addView(name)
        fileLines.addView(size)
        fileLines.addView(progress, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ThemeUi.dp(context, 14)))
        val middle = FrameLayout(context)
        middle.addView(fileLines, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL))
        middle.addView(waveform, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ThemeUi.dp(context, 32), Gravity.CENTER_VERTICAL))
        addView(middle, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = ThemeUi.dp(context, 12) })

        addView(time, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = ThemeUi.dp(context, 12) })
        addView(speed, LayoutParams(ThemeUi.dp(context, 44), ThemeUi.dp(context, 36)).apply { marginStart = ThemeUi.dp(context, 8) })
        val downloadSize = ThemeUi.dp(context, 32)
        addView(download, LayoutParams(downloadSize, downloadSize).apply { marginStart = ThemeUi.dp(context, 4) })
    }

    private fun line(sp: Float, color: Int) = TextView(context, null, 0, com.lytefast.flexinput.R.i.UiKit_TextView_Subtext).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        setTextColor(color)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.MIDDLE
    }

    /** A file's name and size, or a voice message's waveform in their place. */
    fun showFile(fileName: CharSequence?, fileSize: CharSequence?, levels: ByteArray?) {
        isVoice = levels != null
        if (levels != null) {
            fileLines.visibility = View.GONE
            waveform.visibility = View.VISIBLE
            waveform.setLevels(levels)
        } else {
            fileLines.visibility = View.VISIBLE
            waveform.visibility = View.GONE
            name.text = fileName ?: ""
            // A new name doesn't always make Android measure it again.
            if (shrinkName && fittedName != name.text.toString()) fileLines.requestLayout()
            size.text = fileSize ?: ""
            size.visibility = if (fileSize.isNullOrEmpty()) View.GONE else View.VISIBLE
        }
    }

    /** The speed on a voice message's speed button, or null for no button. Other files never have one. */
    fun showSpeed(text: String?) {
        val shown = isVoice && text != null
        speed.visibility = if (shown) View.VISIBLE else View.GONE
        if (!shown || speed.text?.toString() == text) return
        speed.text = text
        speed.contentDescription = "Speed $text"
    }

    /** A touch that started near [progress], so it's a seek until it ends, and where [progress] is in this view. */
    private var seeking = false
    private val barArea = Rect()

    /** The bar is thin, so a touch in the empty room around it is one on it too. */
    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) seeking = nearBar(event)
        return seeking || super.onInterceptTouchEvent(event)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!seeking) return super.onTouchEvent(event)
        event.offsetLocation(-barArea.left.toFloat(), -barArea.top.toFloat())
        val taken = progress.onTouchEvent(event)
        event.offsetLocation(barArea.left.toFloat(), barArea.top.toFloat())
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) seeking = false
        return taken
    }

    private fun nearBar(event: MotionEvent): Boolean {
        if (fileLines.visibility != View.VISIBLE || progress.width <= 0) return false
        barArea.set(0, 0, progress.width, progress.height)
        offsetDescendantRectToMyCoords(progress, barArea)
        val slack = ThemeUi.dp(context, 6)
        // Down to the player's edge: nothing else is under the bar.
        return event.x >= barArea.left - slack && event.x <= barArea.right + slack && event.y >= barArea.top - slack
    }

    /** The options: whether long names get smaller, the download button shows, and the bar has a circle. */
    fun setLook(shrink: Boolean, showDownload: Boolean, circle: Boolean) {
        progress.circle = circle
        if (shrinkName != shrink) {
            shrinkName = shrink
            fittedWidth = -1
            fileLines.requestLayout()
        }
        val wanted = if (showDownload) View.VISIBLE else View.GONE
        if (download.visibility == wanted) return
        download.visibility = wanted
        setPadding(paddingLeft, paddingTop, ThemeUi.dp(context, if (showDownload) 6 else 14), paddingBottom)
    }

    /** Makes [name] as small as it takes to fit in [width], down to [SMALLEST_NAME] of its size. */
    private fun fitName(width: Int) {
        val text = name.text.toString()
        if (width <= 0 || width == fittedWidth && text == fittedName) return
        fittedWidth = width
        fittedName = text
        var wanted = fullNameSize
        if (shrinkName) {
            val needed = name.paint.measureText(text) * fullNameSize / name.textSize
            val room = width - name.paddingLeft - name.paddingRight
            if (needed > room) wanted = Math.max(fullNameSize * SMALLEST_NAME, Math.floor((fullNameSize * room / needed).toDouble()).toFloat())
        }
        if (name.textSize != wanted) name.setTextSize(TypedValue.COMPLEX_UNIT_PX, wanted)
    }

    /** Playing or not, how far along (0-1), and the time to show. */
    fun show(playing: Boolean, fraction: Float, timeText: CharSequence) {
        if (playing != iconPlaying || icon.drawable == null) {
            iconPlaying = playing
            icon.setImageResource(if (playing && pauseIcon != 0) pauseIcon else playIcon)
            (icon.parent as? View)?.contentDescription = if (playing) "Pause" else "Play"
        }
        progress.fraction = fraction
        waveform.fraction = fraction
        if (time.text?.toString() != timeText.toString()) {
            fitTime(timeText)
            time.text = timeText
        }
    }

    /**
     * Keeps the time as wide as its widest value of the same form (0:05 and 0:04 alike): the waveform gets the room the
     * time leaves, and each change of its width spread the bars over the levels again, so its shape changed as it
     * played.
     */
    private fun fitTime(text: CharSequence) {
        val shape = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val c = text[i++]
            shape.append(if (c >= '0' && c <= '9') '0' else c)
        }
        val form = shape.toString()
        if (form == timeShape) return
        timeShape = form
        val widest = form.replace('0', widestDigit)
        time.minWidth = Math.ceil(time.paint.measureText(widest).toDouble()).toInt() + time.paddingLeft + time.paddingRight
    }

    /**
     * The progress bar, or a voice message's waveform, drawn as bars. Dragging along it seeks; while a drag lasts,
     * the chat's panels and list don't take the touch.
     */
    private inner class Strip(context: Context, private val bars: Boolean) : View(context) {
        var fraction = 0f
            set(value) {
                if (field != value) {
                    field = value
                    if (dragging < 0f) invalidate()
                }
            }

        /** Whether the progress bar's played part ends in a circle. */
        var circle = false
            set(value) {
                if (field != value) {
                    field = value
                    invalidate()
                }
            }

        /** Where a drag is, or -1 when there's none. */
        private var dragging = -1f

        private val played = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (bars) ThemeUi.color(context, "colorHeaderPrimary", Color.WHITE) else ThemeUi.color(context, "color_brand", Color.rgb(88, 101, 242))
        }
        private val unplayed = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            val base = if (bars) ThemeUi.color(context, "colorInteractiveNormal", Color.LTGRAY) else ThemeUi.color(context, "primary_500", Color.GRAY)
            color = Color.argb(if (bars) 110 else 130, Color.red(base), Color.green(base), Color.blue(base))
        }
        private val rect = RectF()

        private var levels: ByteArray? = null

        /** Each bar's height, 0-1, for the current width. */
        private var heights = FloatArray(0)

        fun setLevels(newLevels: ByteArray) {
            // The same waveform comes again in a new array each time the message is read again.
            if (levels === newLevels || java.util.Arrays.equals(levels, newLevels)) return
            levels = newLevels
            measureBars(width)
            invalidate()
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            if (bars) measureBars(w)
        }

        private fun measureBars(w: Int) {
            val source = levels
            if (!bars || source == null || w <= 0) {
                heights = FloatArray(0)
                return
            }
            val step = ThemeUi.dp(context, 3) * 2
            val count = Math.max(1, w / step)
            if (heights.size != count) heights = FloatArray(count)
            var loudest = 1
            for (b in source) loudest = Math.max(loudest, b.toInt() and 0xFF)
            var i = 0
            while (i < count) {
                val from = i * source.size / count
                val to = Math.max(from + 1, (i + 1) * source.size / count)
                var top = 0
                var j = from
                while (j < to && j < source.size) top = Math.max(top, source[j++].toInt() and 0xFF)
                heights[i] = top.toFloat() / loudest
                i++
            }
        }

        override fun onDraw(canvas: Canvas) {
            val at = if (dragging >= 0f) dragging else fraction
            val w = width.toFloat()
            val h = height.toFloat()
            if (!bars) {
                val thick = ThemeUi.dp(context, 6).toFloat()
                val top = (h - thick) / 2
                rect.set(0f, top, w, top + thick)
                canvas.drawRoundRect(rect, thick / 2, thick / 2, unplayed)
                if (at > 0f) {
                    rect.set(0f, top, Math.max(thick, w * at), top + thick)
                    canvas.drawRoundRect(rect, thick / 2, thick / 2, played)
                }
                if (circle) {
                    // Nearly as tall as this view, and whole at both ends of the bar.
                    val radius = ThemeUi.dp(context, 6).toFloat()
                    canvas.drawCircle(Math.max(radius, Math.min(w - radius, w * at)), h / 2, radius, played)
                }
                return
            }
            val count = heights.size
            if (count == 0) return
            val step = w / count
            val barWidth = step / 2
            val least = barWidth
            var i = 0
            while (i < count) {
                val barHeight = Math.max(least, heights[i] * h)
                val left = i * step + (step - barWidth) / 2
                val top = (h - barHeight) / 2
                rect.set(left, top, left + barWidth, top + barHeight)
                canvas.drawRoundRect(rect, barWidth / 2, barWidth / 2, if ((i + 0.5f) / count <= at) played else unplayed)
                i++
            }
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (width <= 0) return false
            val at = Math.max(0f, Math.min(1f, event.x / width))
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                    if (event.actionMasked == MotionEvent.ACTION_DOWN) keepTouch(true)
                    dragging = at
                    invalidate()
                }
                MotionEvent.ACTION_UP -> {
                    keepTouch(false)
                    dragging = -1f
                    fraction = at
                    invalidate()
                    actions.seek(this@CompactPlayer, at)
                }
                MotionEvent.ACTION_CANCEL -> {
                    keepTouch(false)
                    dragging = -1f
                    invalidate()
                }
            }
            return true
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

    private companion object {
        /** 10sp of the name's 14sp: any smaller is hard to read. */
        const val SMALLEST_NAME = 10f / 14f
    }
}
