package com.github.yutaplug.fixes.voice

import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.api.SettingsAPI
import com.aliucord.fragments.SettingsPage
import com.discord.views.CheckedSetting
import com.github.yutaplug.fixes.ThemeUi
import com.lytefast.flexinput.R

/**
 * The voice changer's settings, in Discord's settings style: the effect (radio rows), then sliders for what that
 * effect does (Discord's own volume slider rows from its Voice settings), its strength and the mic volume. Changes
 * apply right away, also mid-call. [changed] runs after each, so the row that opened this can show the new effect.
 */
class VoiceChangerPage(private val settings: SettingsAPI, private val changed: () -> Unit = {}) : SettingsPage() {
    private val effectRows = LinkedHashMap<String, CheckedSetting>()

    /** The sliders of each effect, shown only while it's picked. */
    private val effectSliders = HashMap<String, MutableList<View>>()
    private val commonSliders = ArrayList<View>()
    private var picking = false

    private val hearing = HearYourself(Logger("Fixes/VoiceChanger"))

    /** Leaving the page stops the test, so the mic isn't left on. */
    override fun onPause() {
        hearing.stop()
        super.onPause()
    }

    private var testSwitch: CheckedSetting? = null

    override fun onResume() {
        super.onResume()
        testSwitch?.isChecked = hearing.isRunning
    }

    override fun onViewBound(view: View) {
        super.onViewBound(view)
        setActionBarTitle("Voice changer")
        setActionBarSubtitle("Voice and video calls")
        val ctx = requireContext()
        linearLayout.setBackgroundColor(ThemeUi.color(ctx, "colorBackgroundPrimary", Color.DKGRAY))
        linearLayout.setPadding(0, 0, 0, ThemeUi.dp(ctx, 16))
        effectRows.clear()
        effectSliders.clear()
        commonSliders.clear()
        VoiceChanger.load(settings)

        val test = Utils.createCheckedSetting(
            ctx,
            CheckedSetting.ViewType.SWITCH,
            "Hear yourself",
            "Plays your mic back to you with the effect, to try it out. Use headphones, or the speaker feeds back.",
        )
        test.isChecked = hearing.isRunning
        test.setOnCheckedListener { on ->
            if (!on) {
                hearing.stop()
            } else if (!hearing.start()) {
                test.isChecked = false
                Utils.showToast("Couldn't open the mic. Discord needs the microphone permission, and no call can be using it.")
            }
        }
        linearLayout.addView(test)
        testSwitch = test
        divider()

        header("Effect")
        for (effect in VoiceChanger.Effect.ALL) {
            val row = Utils.createCheckedSetting(ctx, CheckedSetting.ViewType.RADIO, VoiceChanger.Effect.title(effect), describe(effect))
            row.setOnCheckedListener { on -> if (!picking && on) pick(effect) }
            effectRows[effect] = row
            linearLayout.addView(row)
        }

        commonSliders.add(divider())
        commonSliders.add(header("Adjust"))
        slider(VoiceChanger.Effect.PITCH, "Pitch", VoiceChanger.PITCH_KEY, -12, 12, 5) { (if (it > 0) "+" else "") + "$it semitones" }
        slider(VoiceChanger.Effect.ROBOT, "Robot tone", VoiceChanger.ROBOT_KEY, 20, 200, 50) { "$it Hz" }
        slider(VoiceChanger.Effect.RADIO, "Radio crackle", VoiceChanger.RADIO_KEY, 0, 100, 60) { "$it%" }
        slider(VoiceChanger.Effect.ECHO, "Echo delay", VoiceChanger.ECHO_MS_KEY, 50, 800, 250) { "$it ms" }
        slider(VoiceChanger.Effect.ECHO, "Echo repeats", VoiceChanger.ECHO_REPEAT_KEY, 0, 80, 40) { "$it%" }
        slider(null, "Effect strength", VoiceChanger.STRENGTH_KEY, 0, 100, 100) { "$it%" }
        slider(null, "Mic volume", VoiceChanger.VOLUME_KEY, 0, 200, 100) { "$it%" }
        subtext("Changes apply right away, also during a call. On some phones the first effect needs a restart of the call.")
        show()
    }

    private fun describe(effect: String) = when (effect) {
        VoiceChanger.Effect.PITCH -> "Higher or lower voice."
        VoiceChanger.Effect.ROBOT -> "A metallic, buzzing voice."
        VoiceChanger.Effect.RADIO -> "Like a walkie-talkie."
        VoiceChanger.Effect.ECHO -> "Your voice repeats, like in a big hall."
        else -> "Your own voice."
    }

    private fun pick(effect: String) {
        settings.setString(VoiceChanger.EFFECT_KEY, effect)
        VoiceChanger.load(settings)
        show()
        changed()
    }

    /** Ticks the effect in use and shows only the sliders that do something for it. */
    private fun show() {
        val effect = VoiceChanger.tuning.effect
        picking = true
        for ((name, row) in effectRows) row.isChecked = name == effect
        picking = false
        for ((name, views) in effectSliders) for (v in views) v.visibility = if (name == effect) View.VISIBLE else View.GONE
        for (v in commonSliders) v.visibility = if (effect == VoiceChanger.Effect.OFF) View.GONE else View.VISIBLE
    }

    /**
     * One slider: a copy of Discord's Output Volume row (its label and slider), from [low] to [high], saved under [key].
     * [effect] is the effect it belongs to, or null for all of them.
     */
    private fun slider(effect: String?, label: String, key: String, low: Int, high: Int, standard: Int, value: (Int) -> String) {
        val ctx = requireContext()
        val voice = LayoutInflater.from(ctx).inflate(Utils.getResId("widget_settings_voice", "layout"), linearLayout, false)
        val wrap = voice.findViewById<ViewGroup>(Utils.getResId("settings_voice_output_volume_wrap", "id")) ?: return
        (wrap.parent as ViewGroup).removeView(wrap)
        val title = wrap.getChildAt(0) as? TextView
        val bar = wrap.findViewById<SeekBar>(Utils.getResId("settings_voice_output_volume", "id")) ?: return
        fun showValue(at: Int) {
            title?.text = "$label: ${value(at)}"
        }
        val saved = Math.max(low, Math.min(high, settings.getInt(key, standard)))
        bar.max = high - low
        bar.progress = saved - low
        showValue(saved)
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                showValue(progress + low)
                if (!fromUser) return
                settings.setInt(key, progress + low)
                VoiceChanger.load(settings)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar) {}

            override fun onStopTrackingTouch(seekBar: SeekBar) = changed()
        })
        linearLayout.addView(wrap, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        if (effect == null) commonSliders.add(wrap) else effectSliders.getOrPut(effect) { ArrayList() }.add(wrap)
    }

    private fun header(text: String): View {
        val view = TextView(requireContext(), null, 0, R.i.UiKit_Settings_Item_Header).apply { this.text = text }
        linearLayout.addView(view)
        return view
    }

    private fun subtext(text: String) {
        linearLayout.addView(TextView(requireContext(), null, 0, R.i.UiKit_Settings_Item_SubText).apply { this.text = text })
    }

    private fun divider(): View {
        val line = View(requireContext(), null, 0, R.i.UiKit_Settings_Divider)
        linearLayout.addView(line, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ThemeUi.dp(requireContext(), 1)))
        return line
    }
}
