package com.github.yutaplug.fixes.voice

import android.content.res.Resources
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.SeekBar
import android.widget.TextView
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.api.SettingsAPI
import com.aliucord.widgets.BottomSheet
import com.discord.views.CheckedSetting
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.lytefast.flexinput.R

/**
 * The voice changer, as a sheet over the call or the settings: pick a voice, change how strong it is, and try it.
 * Only the picked voice's main slider is shown; the rest is behind More Options. Everything applies right away, also
 * mid-call. [changed] runs after each change, so the row that opened this can show the new voice.
 */
internal class VoiceChangerSheet(
    private val settings: SettingsAPI? = null,
    private val icons: Resources? = null,
    private val changed: () -> Unit = {},
) : BottomSheet() {
    /** A voice to pick. Higher and deeper are both the pitch effect, told apart by [direction]. */
    private enum class Voice(
        val title: String,
        val about: String,
        val icon: String,
        val effect: String,
        val direction: Int = 0,
    ) {
        OWN("Your Own Voice", "No effect", "ic_voice_own", VoiceChanger.Effect.OFF),
        HIGHER("Higher Voice", "Lighter and brighter", "ic_voice_higher", VoiceChanger.Effect.PITCH, 1),
        DEEPER("Deeper Voice", "Lower and heavier", "ic_voice_deeper", VoiceChanger.Effect.PITCH, -1),
        ROBOT("Robot", "Metallic and buzzing", "ic_voice_robot", VoiceChanger.Effect.ROBOT),
        RADIO("Radio", "Like a walkie-talkie", "ic_voice_radio", VoiceChanger.Effect.RADIO),
        ECHO("Echo", "Like in a big hall", "ic_voice_echo", VoiceChanger.Effect.ECHO),
    }

    /** A slider: its row, the voices it's for (null for every one with an effect), and whether it's a main one. */
    private class Slider(val row: View, val voices: List<Voice>?, val main: Boolean, val show: () -> Unit)

    private val sliders = ArrayList<Slider>()
    private val hearing = HearYourself(Logger("Fixes/VoiceChanger"))
    private var test: CheckedSetting? = null
    private var adjust: View? = null
    private var more: TextView? = null
    private var expanded = false

    override fun onViewCreated(view: View, bundle: Bundle?) {
        super.onViewCreated(view, bundle)
        val settings = settings
        if (settings == null) {
            // Android brought the sheet back without its settings (after turning the phone, for example).
            dismiss()
            return
        }
        val context = requireContext()
        setBottomSheetCollapsedStateDisabled()
        setBottomSheetState(BottomSheetBehavior.STATE_EXPANDED)
        VoiceChanger.load(settings)

        addView(SheetRows.header(context, "Voice Changer"))
        val rows = Voice.values().map { SheetRows.radio(context, it.title, it.about, it.icon, icons) }
        for ((index, row) in rows.withIndex()) {
            val voice = Voice.values()[index]
            row.isChecked = voice == current()
            row.e {
                pick(settings, voice)
                for ((other, each) in rows.withIndex()) each.isChecked = other == index
            }
            addView(row)
        }

        adjust = SheetRows.header(context, "Adjust").also { addView(it) }
        pitchSlider(settings)
        slider(settings, listOf(Voice.ROBOT), true, "Tone", VoiceChanger.ROBOT_KEY, 20, 200, 50, " Hz")
        slider(settings, listOf(Voice.RADIO), true, "Crackle", VoiceChanger.RADIO_KEY, 0, 100, 60, "%")
        slider(settings, listOf(Voice.ECHO), true, "Delay", VoiceChanger.ECHO_MS_KEY, 50, 800, 250, " ms")
        more = moreRow().also { addView(it) }
        slider(settings, listOf(Voice.ECHO), false, "Repeats", VoiceChanger.ECHO_REPEAT_KEY, 0, 80, 40, "%")
        slider(settings, null, false, "Effect Strength", VoiceChanger.STRENGTH_KEY, 0, 100, 100, "%")
        slider(settings, null, false, "Mic Volume", VoiceChanger.VOLUME_KEY, 0, 200, 100, "%")

        addView(SheetRows.header(context, "Try It"))
        addView(testRow().also { test = it })
        addView(SheetRows.button(context, "Done") { dismiss() })
        showSliders()
    }

    /** Leaving the sheet stops the test, so the mic isn't left on. */
    override fun onPause() {
        hearing.stop()
        test?.isChecked = false
        super.onPause()
    }

    override fun onDestroyView() {
        sliders.clear()
        test = null
        adjust = null
        more = null
        super.onDestroyView()
    }

    /** The voice in use, read back from what's saved. */
    private fun current(): Voice {
        val now = VoiceChanger.tuning
        if (now.effect == VoiceChanger.Effect.PITCH) return if (now.pitch < 0) Voice.DEEPER else Voice.HIGHER
        return Voice.values().first { it.effect == now.effect }
    }

    private fun pick(settings: SettingsAPI, voice: Voice) {
        if (voice.direction != 0) {
            // The same distance from your own voice, the other way.
            val amount = Math.max(1, Math.abs(settings.getInt(VoiceChanger.PITCH_KEY, DEFAULT_PITCH)))
            settings.setInt(VoiceChanger.PITCH_KEY, amount * voice.direction)
        }
        settings.setString(VoiceChanger.EFFECT_KEY, voice.effect)
        VoiceChanger.load(settings)
        showSliders()
        changed()
    }

    /** Shows only the sliders that do something for the voice in use. */
    private fun showSliders() {
        val voice = current()
        val any = voice != Voice.OWN
        adjust?.visibility = if (any) View.VISIBLE else View.GONE
        more?.visibility = if (any) View.VISIBLE else View.GONE
        more?.text = if (expanded) "Fewer Options" else "More Options"
        for (slider in sliders) {
            val fits = any && (slider.voices == null || voice in slider.voices)
            slider.row.visibility = if (fits && (slider.main || expanded)) View.VISIBLE else View.GONE
            if (fits) slider.show()
        }
    }

    // region rows

    private fun testRow(): CheckedSetting {
        val row = Utils.createCheckedSetting(
            requireContext(),
            CheckedSetting.ViewType.SWITCH,
            "Hear Yourself",
            "Plays your voice back to you. Use headphones, or it echoes.",
        )
        row.setOnCheckedListener { on ->
            if (!on) {
                hearing.stop()
            } else if (!hearing.start()) {
                row.isChecked = false
                Utils.showToast("Couldn't open the mic. Discord needs the microphone permission, and no call can be using it.")
            }
        }
        return row
    }

    private fun moreRow(): TextView {
        val context = requireContext()
        val row = TextView(context, null, 0, R.i.UiKit_Settings_Item_Icon)
        val ripple = android.util.TypedValue()
        if (context.theme.resolveAttribute(android.R.attr.selectableItemBackground, ripple, true) && ripple.resourceId != 0) {
            row.background = context.getDrawable(ripple.resourceId)
        }
        row.setOnClickListener {
            expanded = !expanded
            showSliders()
        }
        return row
    }

    /** How far from your own voice the pitch goes. Which way is up to the picked voice. */
    private fun pitchSlider(settings: SettingsAPI) {
        addSlider(
            listOf(Voice.HIGHER, Voice.DEEPER),
            true,
            1,
            12,
            { Math.abs(settings.getInt(VoiceChanger.PITCH_KEY, DEFAULT_PITCH)) },
            { amount -> if (current() == Voice.DEEPER) "How Deep: $amount" else "How High: $amount" },
            { amount -> settings.setInt(VoiceChanger.PITCH_KEY, if (current() == Voice.DEEPER) -amount else amount) },
        )
    }

    private fun slider(
        settings: SettingsAPI,
        voices: List<Voice>?,
        main: Boolean,
        label: String,
        key: String,
        low: Int,
        high: Int,
        standard: Int,
        unit: String,
    ) {
        addSlider(voices, main, low, high, { settings.getInt(key, standard) }, { "$label: $it$unit" }, { settings.setInt(key, it) })
    }

    /** A copy of the Output Volume row (its label and slider) of Discord's own Voice settings. */
    private fun addSlider(
        voices: List<Voice>?,
        main: Boolean,
        low: Int,
        high: Int,
        read: () -> Int,
        label: (Int) -> String,
        save: (Int) -> Unit,
    ) {
        val page = LayoutInflater.from(requireContext())
            .inflate(Utils.getResId("widget_settings_voice", "layout"), linearLayout, false)
        val row = page.findViewById<ViewGroup>(Utils.getResId("settings_voice_output_volume_wrap", "id")) ?: return
        (row.parent as ViewGroup).removeView(row)
        val title = row.getChildAt(0) as TextView
        val bar = row.findViewById<SeekBar>(Utils.getResId("settings_voice_output_volume", "id"))
        bar.max = high - low
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                title.text = label(progress + low)
                if (!fromUser) return
                save(progress + low)
                VoiceChanger.load(settings!!)
            }

            override fun onStartTrackingTouch(bar: SeekBar) {}

            override fun onStopTrackingTouch(bar: SeekBar) = changed()
        })
        sliders.add(
            Slider(row, voices, main) {
                val value = Math.max(low, Math.min(high, read()))
                bar.progress = value - low
                title.text = label(value)
            },
        )
        addView(row)
    }

    // endregion

    companion object {
        private const val DEFAULT_PITCH = 5

        fun show(
            manager: androidx.fragment.app.FragmentManager,
            settings: SettingsAPI,
            icons: Resources?,
            changed: () -> Unit,
        ) = VoiceChangerSheet(settings, icons, changed).show(manager, "FixesVoiceChanger")
    }
}
