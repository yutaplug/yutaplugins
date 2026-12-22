package com.github.yutaplug.fixes.voicemessages

import android.Manifest
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RelativeLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.aliucord.Utils
import com.discord.stores.StoreStream
import com.github.yutaplug.fixes.OpenActivities
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.channellist.ChannelListParts
import com.github.yutaplug.fixes.modernlayout.ChatBoxCard
import com.lytefast.flexinput.R

/**
 * "Hold to record" on the chat box's mic buttons, like Discord's newer apps: holding the button records, letting go
 * sends (or opens it to listen to first, with that option), and sliding the finger left cancels. A short tap still opens the voice message sheet (Upload Audio File and
 * the button's options). While recording, a bar over the chat box and the buttons left of it shows the time and how to
 * cancel.
 */
internal class HoldToRecord(private val fix: VoiceMessagesFix) : View.OnTouchListener {
    private val main = Handler(Looper.getMainLooper())

    /** Waits out [HOLD_DELAY] after the finger goes down; still set when it lifts means it was a tap. */
    private var waiting: Runnable? = null
    private var take: Take? = null
    private var downX = 0f

    override fun onTouch(view: View, event: MotionEvent): Boolean {
        if (!fix.isOptionOn(fix.holdOption)) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                stopWaiting()
                take?.end(send = false)
                take = null
                downX = event.rawX
                view.isPressed = true
                // Keep the gesture: the chat list or a pager would take a sideways slide for itself.
                view.parent?.requestDisallowInterceptTouchEvent(true)
                val begin = Runnable {
                    waiting = null
                    begin(view)
                }
                waiting = begin
                main.postDelayed(begin, HOLD_DELAY)
            }
            MotionEvent.ACTION_MOVE -> {
                val current = take ?: return true
                val slid = downX - event.rawX
                if (slid >= ThemeUi.dp(view.context, CANCEL_DP)) {
                    take = null
                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    current.end(send = false)
                } else {
                    current.slide(Math.max(0f, slid))
                }
            }
            MotionEvent.ACTION_UP -> {
                view.isPressed = false
                if (waiting != null) {
                    stopWaiting()
                    view.performClick()
                } else {
                    take?.end(send = true)
                    take = null
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                view.isPressed = false
                stopWaiting()
                take?.end(send = false)
                take = null
            }
        }
        return true
    }

    /** Throws away a recording in progress (the fix stopped, or the chat box went away). */
    fun abandon() {
        stopWaiting()
        take?.end(send = false)
        take = null
    }

    private fun stopWaiting() {
        waiting?.let { main.removeCallbacks(it) }
        waiting = null
    }

    private fun begin(button: View) {
        val context = button.context
        val channel = StoreStream.getChannelsSelected().selectedChannel?.k() ?: return
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            // The permission prompt takes the screen, so this hold ends here; the next one records.
            val activity = ChannelListParts.activityOf(context) ?: return
            fix.withMicrophone(activity) { granted ->
                Utils.showToast(if (granted) "Hold the button to record" else "Discord needs the microphone permission to record")
            }
            return
        }
        val bar = (button.parent as? ViewGroup)?.let { if (it is RelativeLayout) it else it.parent as? RelativeLayout } ?: return
        val input = bar.findViewById<View>(Utils.getResId("main_input_container", "id")) ?: return
        val recorder = VoiceRecorder(VoiceSheet.newRecordingFile())
        try {
            recorder.start()
        } catch (e: Throwable) {
            Utils.showToast(e.message ?: "Couldn't start recording")
            return
        }
        button.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        take = Take(recorder, channel, bar, input)
    }

    /** One recording while the button is held, with its bar over the chat box. */
    private inner class Take(
        private val recorder: VoiceRecorder,
        private val channel: Long,
        bar: RelativeLayout,
        input: View,
    ) {
        private val overlay: LinearLayout
        private val time: TextView
        private val dot: View
        private val hint: TextView

        /** The chat box's buttons on the left (attachments, apps, gift), away while recording. */
        private val leftButtons: View? = bar.findViewById(Utils.getResId("left_btns_container", "id"))
        private val leftVisibility = leftButtons?.visibility ?: View.VISIBLE
        private var over = false

        /** With Modern chat box its text is hidden instead of covered: the card under this is see-through. */
        private val faded: View? = if (ChatBoxCard.of(bar) != null) input else null

        private val tick = object : Runnable {
            override fun run() {
                if (over) return
                time.text = VoiceSheet.clock(recorder.seconds)
                // Blinks once a second, like a recording light.
                dot.alpha = if ((System.currentTimeMillis() / 500) % 2 == 0L) 1f else 0.3f
                // The length limit (or a microphone error) stopped it: send what there is, like letting go.
                if (recorder.stoppedEarly) {
                    if (take === this@Take) take = null
                    end(send = true)
                    return
                }
                main.postDelayed(this, 100L)
            }
        }

        init {
            val context = bar.context
            overlay = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                if (faded == null) {
                    Utils.getResId("drawable_flex_input_bg", "drawable").takeIf { it != 0 }?.let { setBackgroundResource(it) }
                }
                setPaddingRelative(ThemeUi.dp(context, 16), 0, ThemeUi.dp(context, 16), 0)
                // Only shows: the held button keeps the gesture.
                isClickable = false
            }
            val size = ThemeUi.dp(context, 8)
            dot = ImageView(context).apply {
                Utils.getResId("drawable_circle_red", "drawable").takeIf { it != 0 }?.let { setImageResource(it) }
                val red = Utils.getResId("status_red_500", "color")
                if (red != 0) setColorFilter(ContextCompat.getColor(context, red))
            }
            overlay.addView(dot, LinearLayout.LayoutParams(size, size).apply { marginEnd = ThemeUi.dp(context, 10) })
            time = TextView(context, null, 0, R.i.UiKit_TextView_Semibold).apply { text = VoiceSheet.clock(0.0) }
            overlay.addView(time, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            hint = TextView(context, null, 0, R.i.UiKit_TextView_Subtext_SingleLine).apply { text = "‹ Slide to cancel" }
            overlay.addView(hint, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            bar.addView(
                overlay,
                RelativeLayout.LayoutParams(0, 0).apply {
                    // From the edge, over the place of the buttons on the left: those keep it, so the chat box under
                    // this doesn't change its size.
                    addRule(RelativeLayout.ALIGN_PARENT_LEFT)
                    leftMargin = ThemeUi.dp(context, 12)
                    addRule(RelativeLayout.ALIGN_TOP, input.id)
                    addRule(RelativeLayout.ALIGN_RIGHT, input.id)
                    addRule(RelativeLayout.ALIGN_BOTTOM, input.id)
                },
            )
            if (leftVisibility == View.VISIBLE) leftButtons?.visibility = View.INVISIBLE
            faded?.alpha = 0f
            main.post(tick)
        }

        /** The hint follows the finger, up to the time, and fades as it nears the cancel point. */
        fun slide(distance: Float) {
            val limit = ThemeUi.dp(hint.context, CANCEL_DP).toFloat()
            val room = hint.left - time.left - time.paint.measureText(time.text.toString()) - ThemeUi.dp(hint.context, 12)
            hint.translationX = -Math.max(0f, Math.min(distance, room))
            hint.alpha = 1f - distance / limit * 0.7f
        }

        /** Opens the finished recording in the sheet, where it can be played, sent or deleted. */
        private fun listen(clip: VoiceClip) {
            val activity = ChannelListParts.activityOf(hint.context) ?: OpenActivities.front() as? FragmentActivity
            if (activity == null || !VoiceSheet.show(fix, channel, activity, clip)) clip.file.delete()
        }

        fun end(send: Boolean) {
            if (over) return
            over = true
            main.removeCallbacks(tick)
            (overlay.parent as? ViewGroup)?.removeView(overlay)
            leftButtons?.visibility = leftVisibility
            faded?.alpha = 1f
            if (!send) {
                Utils.threadPool.execute { recorder.cancel() }
                return
            }
            Utils.threadPool.execute {
                var clip: VoiceClip? = null
                try {
                    val finished = recorder.finish()
                    if (fix.isOptionOn(fix.listenOption)) {
                        main.post { listen(finished) }
                        return@execute
                    }
                    clip = finished
                    VoiceSender.send(channel, finished)
                } catch (e: VoiceError) {
                    val message = if (clip == null) e.message ?: "Recording failed" else "Couldn't send the voice message: ${e.message}"
                    main.post { Utils.showToast(message) }
                } catch (e: Throwable) {
                    fix.logger.error("Couldn't send a held voice message: ${e.message}", e)
                    main.post { Utils.showToast("Couldn't send the voice message: ${e.message ?: "unknown error"}") }
                } finally {
                    clip?.file?.delete()
                }
            }
        }
    }

    private companion object {
        /** How long the button has to be held before recording starts; shorter is a tap. */
        const val HOLD_DELAY = 250L

        /** How far left the finger slides to cancel. */
        const val CANCEL_DP = 120
    }
}
