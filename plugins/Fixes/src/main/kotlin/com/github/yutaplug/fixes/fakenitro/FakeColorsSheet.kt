package com.github.yutaplug.fixes.fakenitro

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import androidx.fragment.app.DialogFragment
import com.aliucord.Http
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.widgets.BottomSheet
import com.discord.utilities.colors.ColorPickerUtils
import com.github.yutaplug.fixes.CaptchaRequests
import com.github.yutaplug.fixes.FixOptionsPage
import com.github.yutaplug.fixes.OpenActivities
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.voice.SheetRows
import com.google.android.material.bottomsheet.BottomSheetBehavior
import org.json.JSONObject
import b.k.a.a.f as ColorPicked

/** Picks the two colors hidden in your bio ([HiddenColors]). Nothing is sent before Save or Remove. */
internal class FakeColorsSheet : BottomSheet() {
    private var colors = intArrayOf(0x5865F2, 0xEB459E)

    /** Whether [colors] were picked here, so those in the bio don't replace them when they arrive. */
    private var picked = false
    private var rows: LinearLayout? = null
    private var preview: View? = null

    override fun onViewCreated(view: View, bundle: Bundle?) {
        super.onViewCreated(view, bundle)
        // Also what was picked so far, when Android made the sheet again.
        bundle?.getIntArray(COLORS)?.let {
            colors = it
            picked = true
        }
        // A color picker it made again has lost its listener, and would crash on a pick.
        (parentFragmentManager.findFragmentByTag(PICKER) as? DialogFragment)?.dismissAllowingStateLoss()
        setBottomSheetCollapsedStateDisabled()
        setBottomSheetState(BottomSheetBehavior.STATE_EXPANDED)
        val context = requireContext()

        addView(SheetRows.header(context, "Profile colors"))
        val side = ThemeUi.dp(context, 16)
        val box = View(context)
        preview = box
        box.layoutParams = LinearLayout.LayoutParams(-1, ThemeUi.dp(context, 96)).apply { setMargins(side, 0, side, side / 2) }
        addView(box)
        addView(FixOptionsPage.makeSubtext(context, "From top to bottom. On your profile they're dimmed, so text stays readable."))
        rows = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }.also { addView(it) }
        addView(SheetRows.button(context, "Save") { save(colors) })
        val (remove, _) = FixOptionsPage.makeValueRow(context, "Take the colors out") { save(null) }
        remove.layoutParams = LinearLayout.LayoutParams(-1, -2)
        addView(remove)
        draw()
        if (!picked) showCurrent()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putIntArray(COLORS, colors)
    }

    override fun onDestroyView() {
        rows = null
        preview = null
        super.onDestroyView()
    }

    private fun draw() {
        val list = rows ?: return
        val context = list.context
        preview?.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(OPAQUE or colors[0], OPAQUE or colors[1]),
        ).apply { cornerRadius = ThemeUi.dp(context, 8).toFloat() }
        list.removeAllViews()
        addColor(list, "First color", 0)
        addColor(list, "Second color", 1)
    }

    private fun addColor(list: LinearLayout, title: String, index: Int) {
        val context = list.context
        val (row, value) = FixOptionsPage.makeValueRow(context, title) { pick(index) }
        val color = colors[index]
        value.text = String.format("#%06X", color and 0xFFFFFF)
        val size = ThemeUi.dp(context, 20)
        val dot = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(OPAQUE or color)
            setStroke(ThemeUi.dp(context, 1), ThemeUi.color(context, "colorTextMuted", Color.LTGRAY))
            setSize(size, size)
        }
        value.setCompoundDrawablesRelativeWithIntrinsicBounds(dot, null, value.compoundDrawablesRelative[2], null)
        value.compoundDrawablePadding = ThemeUi.dp(context, 8)
        list.addView(row, LinearLayout.LayoutParams(-1, -2))
    }

    /** Discord's own color picker, as for role colors. */
    private fun pick(index: Int) {
        val picker = ColorPickerUtils.INSTANCE.buildColorPickerDialog(
            requireContext(),
            Utils.getResId("cpv_default_title", "string"),
            OPAQUE or colors[index],
        )
        picker.requireArguments().putBoolean("allowReset", false)
        picker.k = object : ColorPicked {
            override fun onColorSelected(dialogId: Int, color: Int) {
                colors = colors.copyOf().also { it[index] = color and 0xFFFFFF }
                picked = true
                draw()
            }

            override fun onColorReset(dialogId: Int) {}

            override fun onDialogDismissed(dialogId: Int) {}
        }
        picker.show(parentFragmentManager, PICKER)
    }

    /** The colors your bio already has, to start from. */
    private fun showCurrent() {
        Utils.threadPool.execute {
            val found = try {
                HiddenColors.read(currentBio())
            } catch (e: Throwable) {
                logger.warn("Couldn't read your bio: $e")
                null
            } ?: return@execute
            Utils.mainThread.post {
                if (picked || rows == null) return@post
                colors = found
                draw()
            }
        }
    }

    private fun save(wanted: IntArray?) {
        dismissAllowingStateLoss()
        Utils.threadPool.execute {
            // Always the bio as it is now, so nothing written elsewhere in the meantime is lost.
            val bio = try {
                currentBio()
            } catch (e: Throwable) {
                logger.error("Couldn't read your bio", e)
                Utils.showToast("Couldn't load your About Me. Nothing was changed")
                return@execute
            }
            val changed = HiddenColors.write(bio, wanted)
            if (changed == bio) {
                Utils.showToast(if (wanted == null) "Your About Me has no hidden colors" else "Those are your colors already")
                return@execute
            }
            val body = JSONObject().put("bio", changed)
            CaptchaRequests.send({ OpenActivities.front() }, logger, "/users/@me", "PATCH", body) { response, problem ->
                Utils.showToast(
                    when {
                        response == null -> problem ?: "Couldn't save your colors"
                        wanted == null -> "Colors taken out of your About Me"
                        else -> "Saved. Open your profile to see your colors"
                    },
                    response == null,
                )
            }
        }
    }

    companion object {
        const val TAG = "FixesFakeColors"
        private const val PICKER = "FixesFakeColorsPicker"
        private const val COLORS = "colors"
        private const val OPAQUE = 0xFF shl 24
        private val logger = Logger("Fixes/FakeColors")

        /** Your account's bio. Blocking, and throws when Discord doesn't tell it: a guess would overwrite it. */
        private fun currentBio(): String =
            Http.Request.newDiscordRNRequest("/users/@me", "GET").use { request ->
                val response = request.setRequestTimeout(15_000).execute()
                if (!response.ok()) throw IllegalStateException("HTTP ${response.statusCode}")
                val user = JSONObject(response.text())
                if (!user.has("bio")) throw IllegalStateException("No bio in the answer")
                if (user.isNull("bio")) "" else user.getString("bio")
            }
    }
}
