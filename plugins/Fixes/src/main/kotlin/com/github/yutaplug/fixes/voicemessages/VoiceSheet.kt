package com.github.yutaplug.fixes.voicemessages

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.aliucord.Utils
import com.aliucord.fragments.SelectDialog
import com.aliucord.widgets.BottomSheet
import com.discord.views.CheckedSetting
import com.discord.views.LoadingButton
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.FixOptionsPage
import com.github.yutaplug.fixes.ThemeUi
import com.lytefast.flexinput.R
import java.io.File

/**
 * The voice message sheet: pick Record or Upload Audio File, then record (with a live level meter and timer) or have
 * the file converted, listen to it ([VoicePreview]), and send. Closing the sheet throws away what isn't sent.
 * [recorded] is a message that was already recorded by holding the button: the sheet opens with it.
 */
internal class VoiceSheet(
    private val fix: VoiceMessagesFix,
    private val channelId: Long,
    private var recorded: VoiceClip? = null,
) : BottomSheet() {
    private val main = Handler(Looper.getMainLooper())
    private var recorder: VoiceRecorder? = null
    private var ready: VoiceClip? = null
    private var preview: VoicePreview? = null
    private var busy = false
    private var gone = false

    override fun onViewCreated(view: View, bundle: Bundle?) {
        super.onViewCreated(view, bundle)
        // Rebuilt by Android after the screen was recreated: what it was doing is gone.
        if (bundle != null) {
            dismissAllowingStateLoss()
            return
        }
        val clip = recorded
        recorded = null
        if (clip == null) showChoices() else showReady(clip)
    }

    override fun onPause() {
        preview?.pause()
        super.onPause()
    }

    override fun onDestroyView() {
        gone = true
        preview = null
        main.removeCallbacksAndMessages(null)
        recorder?.let { active -> Utils.threadPool.execute { active.cancel() } }
        recorder = null
        if (!busy) ready?.file?.delete()
        ready = null
        super.onDestroyView()
    }

    // region states

    private fun showChoices() {
        val context = requireContext()
        clear()
        header(context, "Voice Message")
        row(context, "Record Voice Message", "ic_mic_grey_24dp") { startRecording() }
        row(context, "Upload Audio File", "ic_file_upload_24dp") {
            val activity = activity ?: return@row
            fix.pickAudio(activity) { uri -> if (!gone) convert(uri) }
        }
        addView(View(context, null, 0, R.i.UiKit_Settings_Divider).apply { layoutParams = LinearLayout.LayoutParams(-1, 1) })
        // The fix's options, also on its options page. With the button hidden, /voice opens this sheet.
        toggle(context, fix.previewOption)
        val hold = toggle(context, fix.holdOption)
        val listen = toggle(context, fix.listenOption)
        val inside = toggle(context, fix.insideOption)
        val hidden = toggle(context, fix.hiddenOption)
        val refresh = {
            hold.isEnabled = !hidden.isChecked
            listen.isEnabled = !hidden.isChecked && hold.isChecked
            // Enabling it would undo its greyed out look.
            if (fix.blockedReason(fix.insideOption) == null) inside.isEnabled = !hidden.isChecked
        }
        refresh()
        hold.setOnCheckedListener { on ->
            fix.setOption(fix.holdOption, on)
            refresh()
        }
        hidden.setOnCheckedListener { on ->
            fix.setOption(fix.hiddenOption, on)
            refresh()
        }
        quality(context)
    }

    /** The Quality option: a row that opens Discord's list of its choices. */
    private fun quality(context: Context) {
        val choice = fix.qualityChoice
        val (row, value) = FixOptionsPage.makeValueRow(context, choice.title) { shown ->
            val dialog = SelectDialog()
            dialog.title = choice.title
            dialog.items = choice.choices.map { it.first }.toTypedArray()
            dialog.onResultListener = { which ->
                fix.setChoice(choice, choice.choices[which].second)
                shown.text = choice.choices[which].first
            }
            dialog.show(parentFragmentManager, "FixesVoiceQuality")
        }
        value.text = choice.labelOf(fix.choiceOf(choice))
        addView(row)
        addView(FixOptionsPage.makeSubtext(context, choice.description))
    }

    /** Discord's switch row for one of the fix's options, saved as soon as it's flipped. */
    private fun toggle(context: Context, option: FixOption): CheckedSetting {
        val row = FixOptionsPage.makeSwitch(context, fix, option)
        if (fix.blockedReason(option) == null) row.setOnCheckedListener { on -> fix.setOption(option, on) }
        addView(row)
        return row
    }

    private fun startRecording() {
        val activity = activity ?: return
        fix.withMicrophone(activity) { granted ->
            if (gone) return@withMicrophone
            if (!granted) {
                Utils.showToast("Discord needs the microphone permission to record")
                return@withMicrophone
            }
            val active = VoiceRecorder(newRecordingFile())
            try {
                active.start()
            } catch (e: Throwable) {
                Utils.showToast(e.message ?: "Couldn't start recording")
                return@withMicrophone
            }
            recorder = active
            showRecording(active)
        }
    }

    private fun showRecording(active: VoiceRecorder) {
        val context = requireContext()
        clear()
        header(context, "Recording")
        val time = bigText(context, "0:00")
        val meter = LevelMeter(context)
        addView(meter, ThemeUi.dp(context, 56))
        val (cancel) = buttons(context, "Send", { stopRecording(active, send = false, cancelled = true) }) {
            stopRecording(active, send = true, cancelled = false)
        }
        // Stops and shows it to listen to first.
        if (fix.isOptionOn(fix.previewOption)) {
            val listen = cancelButton(context)
            listen.id = View.generateViewId()
            listen.text = "Preview"
            listen.setOnClickListener { stopRecording(active, send = false, cancelled = false) }
            val bar = cancel.parent as ViewGroup
            bar.addView(listen, bar.indexOfChild(cancel) + 1)
        }
        val tick = object : Runnable {
            override fun run() {
                if (gone || recorder !== active) return
                time.text = clock(active.seconds)
                meter.push(active.level)
                // The length limit (or a microphone error) stopped it: it's kept to check before sending.
                if (active.stoppedEarly) {
                    stopRecording(active, send = false, cancelled = false)
                    return
                }
                main.postDelayed(this, 100L)
            }
        }
        main.post(tick)
    }

    private fun stopRecording(active: VoiceRecorder, send: Boolean, cancelled: Boolean) {
        if (recorder !== active) return
        recorder = null
        if (cancelled) {
            Utils.threadPool.execute { active.cancel() }
            showChoices()
            return
        }
        showWorking(if (send) "Sending…" else "Finishing…")
        Utils.threadPool.execute {
            val result = runCatching { active.finish() }
            main.post {
                if (gone) {
                    result.getOrNull()?.file?.delete()
                    return@post
                }
                result.onSuccess { clip -> if (send) send(clip) else showReady(clip) }
                    .onFailure { error ->
                        Utils.showToast(error.message ?: "Recording failed")
                        showChoices()
                    }
            }
        }
    }

    private fun convert(uri: Uri) {
        showWorking("Converting…")
        val file = newRecordingFile()
        Utils.threadPool.execute {
            val result = runCatching { AudioFileConverter.convert(Utils.appContext, uri, file) }
            main.post {
                if (gone) {
                    file.delete()
                    return@post
                }
                result.onSuccess { showReady(it, picked = true) }
                    .onFailure { error ->
                        Utils.showToast(error.message ?: "Couldn't convert that file")
                        showChoices()
                    }
            }
        }
    }

    /**
     * The finished message, to listen to before sending it. Delete throws a recording away and goes back to the chat;
     * for a [picked] audio file it's Cancel, which goes back to the choices to pick another one.
     */
    private fun showReady(clip: VoiceClip, picked: Boolean = false) {
        ready = clip
        val context = requireContext()
        clear()
        header(context, "Voice Message")
        val time = bigText(context, "")
        val player = VoicePreview(context, clip) { time.text = it }
        preview = player
        addView(player, ThemeUi.dp(context, 56))
        val (cancel) = buttons(context, "Send", {
            clip.file.delete()
            ready = null
            if (picked) showChoices() else dismissAllowingStateLoss()
        }) { send(clip) }
        cancel.text = if (picked) "Cancel" else "Delete"
    }

    private fun send(clip: VoiceClip) {
        if (busy) return
        busy = true
        ready = clip
        showWorking("Sending…")
        Utils.threadPool.execute {
            val error = try {
                VoiceSender.send(channelId, clip)
                null
            } catch (e: Throwable) {
                // The reason and the clip first: the debug log shows only an entry's first line until it's tapped.
                fix.logger.error(
                    "Couldn't send a voice message: ${e.message} (${clip.mime}, ${clip.seconds}s, ${clip.waveform.size} waveform points)",
                    e,
                )
                e.message ?: "unknown error"
            } finally {
                clip.file.delete()
            }
            main.post {
                busy = false
                ready = null
                if (error != null) Utils.showToast("Couldn't send the voice message: $error")
                if (!gone) {
                    if (error == null) dismissAllowingStateLoss() else showChoices()
                }
            }
        }
    }

    private fun showWorking(label: String) {
        val context = requireContext()
        clear()
        header(context, "Voice Message")
        val (_, confirm) = buttons(context, label, null) {}
        confirm.setIsLoading(true)
    }

    // endregion

    // region views

    private fun header(context: Context, text: String) {
        addView(
            TextView(context, null, 0, R.i.UiKit_Settings_Item_Header).apply {
                this.text = text
                setPaddingRelative(paddingStart, paddingTop, paddingEnd, 0)
            },
        )
    }

    private fun bigText(context: Context, text: String): TextView {
        val view = TextView(context, null, 0, R.i.UiKit_TextView_H1_Bold).apply {
            this.text = text
            gravity = Gravity.CENTER
            val pad = ThemeUi.dp(context, 8)
            setPadding(pad, pad, pad, pad)
        }
        addView(view)
        return view
    }

    private fun addView(view: View, height: Int) {
        addView(view)
        view.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height).apply {
            val side = ThemeUi.dp(view.context, 16)
            setMargins(side, 0, side, 0)
        }
    }

    /** A copy of the message menu's Reply row, with one of Discord's icons in the menu's icon color. */
    private fun row(context: Context, label: String, icon: String, click: () -> Unit) {
        val template = LayoutInflater.from(context).inflate(Utils.getResId("widget_chat_list_actions", "layout"), null) as ViewGroup
        val row = template.findViewById<TextView>(Utils.getResId("dialog_chat_actions_reply", "id")) ?: return
        (row.parent as ViewGroup).removeView(row)
        row.id = View.generateViewId()
        row.text = label
        val drawable = Utils.getResId(icon, "drawable").takeIf { it != 0 }?.let { ContextCompat.getDrawable(context, it) }?.mutate()
        drawable?.setTint(ThemeUi.color(context, "colorInteractiveNormal", 0xFFB9BBBE.toInt()))
        row.setCompoundDrawablesRelativeWithIntrinsicBounds(drawable, null, null, null)
        row.setOnClickListener { click() }
        addView(row)
    }

    /** The confirm dialog's own Cancel and confirm buttons (Discord's), at the bottom of the sheet. */
    private fun buttons(context: Context, confirmText: String, onCancel: (() -> Unit)?, onConfirm: () -> Unit): Pair<TextView, LoadingButton> {
        val template = LayoutInflater.from(context).inflate(Utils.getResId("leave_guild_dialog", "layout"), null) as ViewGroup
        val cancel = template.findViewById<TextView>(Utils.getResId("leave_guild_cancel_btn", "id"))
        val confirm = template.findViewById<LoadingButton>(Utils.getResId("leave_guild_confirm_btn", "id"))
        val bar = cancel.parent as ViewGroup
        (bar.parent as ViewGroup).removeView(bar)
        if (onCancel == null) cancel.visibility = View.GONE else cancel.setOnClickListener { onCancel() }
        confirm.setText(confirmText)
        confirm.setIsLoading(false)
        confirm.setBackgroundColor(ContextCompat.getColor(context, R.c.uikit_btn_bg_color_selector_brand))
        confirm.setOnClickListener { onConfirm() }
        addView(bar)
        return cancel to confirm
    }

    /** Another of that bar's Cancel buttons, for a third choice. */
    private fun cancelButton(context: Context): TextView {
        val template = LayoutInflater.from(context).inflate(Utils.getResId("leave_guild_dialog", "layout"), null)
        val button = template.findViewById<TextView>(Utils.getResId("leave_guild_cancel_btn", "id"))
        (button.parent as ViewGroup).removeView(button)
        return button
    }

    // endregion

    /** The live level meter: the last few seconds' loudness as bars, newest on the right. */
    private class LevelMeter(context: Context) : View(context) {
        private val levels = FloatArray(48)
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = brand(context) }
        private val bar = RectF()

        fun push(level: Float) {
            System.arraycopy(levels, 1, levels, 0, levels.size - 1)
            // Speech is quiet on this scale; the square root spreads it out.
            levels[levels.size - 1] = Math.min(1f, Math.sqrt(level.toDouble() * 4).toFloat())
            invalidate()
        }

        override fun onDraw(canvas: Canvas) = drawBars(canvas, this, levels, paint, bar)
    }

    companion object {
        private const val TAG = "FixesVoiceMessage"

        /**
         * Where a recording is written until it's sent. Not in the cache folder: Android deletes cache files by itself
         * when it wants space, sometimes while one was being recorded, and the upload then found no file.
         */
        fun newRecordingFile(): File {
            val dir = File(Utils.appContext.filesDir, "fixes-voice").apply { mkdirs() }
            dir.listFiles()?.forEach { if (System.currentTimeMillis() - it.lastModified() > 60 * 60_000L) it.delete() }
            return File(dir, "voice-${System.currentTimeMillis()}")
        }

        fun clock(seconds: Double): String {
            val whole = seconds.toInt()
            return "${whole / 60}:${(whole % 60).toString().padStart(2, '0')}"
        }

        fun brand(context: Context): Int {
            val id = Utils.getResId("brand_500", "color")
            return if (id != 0) ContextCompat.getColor(context, id) else 0xFF5865F2.toInt()
        }

        fun drawBars(canvas: Canvas, view: View, levels: FloatArray, paint: Paint, bar: RectF) {
            if (levels.isEmpty()) return
            val slot = view.width.toFloat() / levels.size
            val width = Math.max(2f, slot * 0.5f)
            val middle = view.height / 2f
            val radius = width / 2f
            var i = 0
            while (i < levels.size) {
                val half = Math.max(radius, levels[i] * view.height / 2f)
                val left = i * slot + (slot - width) / 2f
                bar.set(left, middle - half, left + width, middle + half)
                canvas.drawRoundRect(bar, radius, radius, paint)
                i++
            }
        }

        /** False when the sheet can't open now: it's already open, or the screen is going away. */
        fun show(fix: VoiceMessagesFix, channelId: Long, activity: FragmentActivity, recorded: VoiceClip? = null): Boolean {
            val manager = activity.supportFragmentManager
            if (manager.isStateSaved || manager.findFragmentByTag(TAG) != null) return false
            VoiceSheet(fix, channelId, recorded).show(manager, TAG)
            return true
        }
    }
}
