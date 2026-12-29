package com.github.yutaplug.fixes.activitycards

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.text.format.DateUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.aliucord.Utils
import com.discord.utilities.time.ClockFactory
import com.github.yutaplug.fixes.ThemeUi

/** A view that follows an activity's time, once a second and only while it can be seen. */
@SuppressLint("ViewConstructor")
internal abstract class TimingView(context: Context) : LinearLayout(context) {
    private var timing: ActivityTiming? = null
    private val tick = Runnable { refresh() }

    /** Shows [timing] from now on, or hides the view when it's null. */
    fun follow(timing: ActivityTiming?) {
        this.timing = timing
        visibility = if (timing == null) View.GONE else View.VISIBLE
        refresh()
    }

    private fun refresh() {
        removeCallbacks(tick)
        val timing = timing ?: return
        val wait = draw(timing, ClockFactory.get().currentTimeMillis())
        if (isAttachedToWindow && windowVisibility == View.VISIBLE) postDelayed(tick, wait)
    }

    /** Draws the time at [now], and returns how long it stays right. */
    protected abstract fun draw(timing: ActivityTiming, now: Long): Long

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        refresh()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == View.VISIBLE) refresh() else removeCallbacks(tick)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(tick)
        super.onDetachedFromWindow()
    }
}

/** The green icon and time under an activity's text, in the size of the card's other lines ([like]). */
@SuppressLint("ViewConstructor")
internal class TimerRow(context: Context, like: TextView?) : TimingView(context) {
    private val green = ThemeUi.color(
        context,
        "colorTextPositive",
        ContextCompat.getColor(context, ThemeUi.resourceId("status_green_600", "color")),
    )
    private val image = ImageView(context)
    private val text = TextView(context, null, 0, com.lytefast.flexinput.R.i.UiKit_TextView_Semibold)
    private var icon: Drawable? = null
    private var hourglass: Drawable? = null
    private var shown: Drawable? = null
    private val partyImage = ImageView(context)
    private val partyText = TextView(context, null, 0, com.lytefast.flexinput.R.i.UiKit_TextView)

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        val size = ThemeUi.dp(context, 14)
        partyImage.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        partyImage.visibility = View.GONE
        addView(partyImage, LayoutParams(size, size).apply { marginEnd = ThemeUi.dp(context, 4) })
        partyText.visibility = View.GONE
        partyText.setTextColor(partyColor())
        if (like != null) partyText.setTextSize(TypedValue.COMPLEX_UNIT_PX, like.textSize)
        addView(
            partyText,
            LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { marginEnd = ThemeUi.dp(context, 8) },
        )
        image.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        addView(image, LayoutParams(size, size).apply { marginEnd = ThemeUi.dp(context, 4) })
        text.setTextColor(green)
        if (like != null) text.setTextSize(TypedValue.COMPLEX_UNIT_PX, like.textSize)
        addView(text, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    /** The icons to show while counting up and down. Both belong to this row alone. */
    fun setIcons(icon: Drawable?, hourglass: Drawable?) {
        icon?.setTint(green)
        hourglass?.setTint(green)
        this.icon = icon
        this.hourglass = hourglass
    }

    private fun partyColor() = ThemeUi.color(context, "colorHeaderSecondary", green)

    /** How many are in the game's party, in front of the time, or null for none. */
    fun setParty(party: String?, icon: () -> Drawable?) {
        if (party != null && partyImage.drawable == null) partyImage.setImageDrawable(icon()?.apply { setTint(partyColor()) })
        val visible = if (party == null) View.GONE else View.VISIBLE
        partyImage.visibility = visible
        partyText.visibility = visible
        partyText.text = party
    }

    override fun draw(timing: ActivityTiming, now: Long): Long {
        val down = timing.countsDown(now)
        val wanted = if (down) hourglass else icon
        if (shown !== wanted) {
            shown = wanted
            image.setImageDrawable(wanted)
            image.visibility = if (wanted == null) View.GONE else View.VISIBLE
        }
        val time = timing.timer(now)
        text.text = ActivityTiming.text(time)
        return if (down) time % SECOND + 1 else SECOND - time % SECOND
    }
}

/** The bar and times of Discord's own Spotify card, taken out of a new copy of its layout. */
@SuppressLint("ViewConstructor")
internal class ProgressRow(context: Context) : TimingView(context) {
    private val bar: SeekBar
    private val elapsed: TextView
    private val duration: TextView

    init {
        orientation = VERTICAL
        id = View.generateViewId()
        val card = LayoutInflater.from(context)
            .inflate(Utils.getResId("widget_music_rich_presence", "layout"), FrameLayout(context), false)
        restyle(card)
        bar = card.findViewById(ThemeUi.resourceId("rich_presence_seekbar", "id"))
        elapsed = card.findViewById(ThemeUi.resourceId("rich_presence_music_elapsed", "id"))
        duration = card.findViewById(ThemeUi.resourceId("rich_presence_music_duration", "id"))
        val times = elapsed.parent as View
        val barHeight = bar.layoutParams.height
        (bar.parent as ViewGroup).removeView(bar)
        (times.parent as ViewGroup).removeView(times)
        // The sheet looks its own card's views up by these ids.
        for (view in arrayOf(bar, elapsed, duration, times)) view.id = View.NO_ID
        bar.max = STEPS
        addView(bar, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, barHeight))
        addView(times, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    override fun draw(timing: ActivityTiming, now: Long): Long {
        val progress = timing.progress(now)
        bar.progress = (progress * STEPS / timing.length).toInt()
        elapsed.text = DateUtils.formatElapsedTime(progress / SECOND)
        duration.text = DateUtils.formatElapsedTime(timing.length / SECOND)
        return SECOND - progress % SECOND
    }

    companion object {
        private const val STEPS = 1000

        /** Gives the bar and times in [card], a copy of Discord's Spotify card, newer Discord's color and size. */
        @SuppressLint("ClickableViewAccessibility")
        fun restyle(card: View) {
            val brand = ThemeUi.color(card.context, "color_brand", Color.rgb(88, 101, 242))
            card.findViewById<SeekBar>(ThemeUi.resourceId("rich_presence_seekbar", "id"))?.let {
                it.progressTintList = ColorStateList.valueOf(brand)
                // It only shows the time: Discord's could be dragged. Turned off, it would be gray.
                it.setOnTouchListener { _, _ -> true }
                it.isFocusable = false
            }
            for (name in arrayOf("rich_presence_music_elapsed", "rich_presence_music_duration")) {
                card.findViewById<TextView>(ThemeUi.resourceId(name, "id"))?.textSize = 12f
            }
        }
    }
}

private const val SECOND = 1000L
