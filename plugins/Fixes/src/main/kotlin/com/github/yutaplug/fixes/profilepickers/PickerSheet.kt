package com.github.yutaplug.fixes.profilepickers

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import com.aliucord.Utils
import com.aliucord.fragments.ConfirmDialog
import com.aliucord.widgets.BottomSheet
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.updater.UpdaterUi
import com.google.android.material.bottomsheet.BottomSheetBehavior
import org.json.JSONObject
import java.lang.ref.WeakReference

/** What the four sheets share: the title, an Apply button that stays under the list, and saving. */
internal abstract class PickerSheet : BottomSheet() {
    /** Whether the sheet's views are there, for answers that come after it was closed. */
    @Volatile protected var open = false
        private set
    protected var saving = false
        private set
    private var apply: Button? = null

    /** Fills the sheet. Not called when it was made again by Android without anything to show. */
    protected abstract fun build(fix: ProfilePickersFix, worn: Worn)

    override fun onViewCreated(view: View, bundle: Bundle?) {
        super.onViewCreated(view, bundle)
        val fix = ProfilePickersFix.active
        val worn = fix?.worn
        if (fix == null || worn == null) {
            dismissAllowingStateLoss()
            return
        }
        open = true
        setBottomSheetCollapsedStateDisabled()
        build(fix, worn)
        setBottomSheetState(BottomSheetBehavior.STATE_EXPANDED)
    }

    override fun onDestroyView() {
        open = false
        apply = null
        super.onDestroyView()
    }

    protected fun addTitle(text: String, centered: Boolean) {
        val context = requireContext()
        val title = UpdaterUi.title(context, text)
        if (centered) title.gravity = Gravity.CENTER
        val side = ThemeUi.dp(context, 16)
        title.setPadding(side, ThemeUi.dp(context, 20), side, ThemeUi.dp(context, 12))
        addView(title.apply { layoutParams = LinearLayout.LayoutParams(PickerViews.MATCH, PickerViews.WRAP) })
    }

    /** The Apply button, outside of what scrolls, so it's in reach however long the list is. */
    protected fun addApply(root: View, onClick: () -> Unit) {
        val context = requireContext()
        val button = UpdaterUi.button(context, "Apply", UpdaterUi.Kind.PRIMARY) { onClick() }
        apply = button
        canApply(false)
        root.post {
            if (!open) return@post
            val container = root.parent as? ViewGroup ?: return@post
            val index = container.indexOfChild(root)
            val params = root.layoutParams
            container.removeView(root)
            val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            column.addView(root, LinearLayout.LayoutParams(PickerViews.MATCH, PickerViews.WRAP, 1f))
            val side = ThemeUi.dp(context, 16)
            val place = LinearLayout.LayoutParams(PickerViews.MATCH, ThemeUi.dp(context, 48)).apply { setMargins(side, side / 2, side, side) }
            column.addView(button, place)
            container.addView(column, index, params)
        }
    }

    protected fun canApply(can: Boolean) {
        val button = apply ?: return
        button.isEnabled = can && !saving
        button.alpha = if (button.isEnabled) 1f else 0.5f
    }

    /** Shows again what can be picked, after Discord refused a change. */
    protected abstract fun onSaveFailed()

    /** Saves [change] and closes the sheet; when that fails, says why. One at a time. */
    protected fun save(change: JSONObject, method: String = "PATCH", route: String = "/users/@me") {
        val fix = ProfilePickersFix.active ?: return
        if (saving) return
        saving = true
        apply?.text = "Saving…"
        canApply(false)
        // Weak: the request outlives a closed sheet, and must not keep its screen.
        val screen = WeakReference<Activity>(requireActivity())
        val sheet = WeakReference(this)
        fix.save({ screen.get()?.takeIf { !it.isFinishing } }, method, route, change) { error ->
            if (error == null) Utils.showToast("Profile saved")
            val shown = sheet.get()?.takeIf { it.open }
            if (shown == null) {
                if (error != null) Utils.showToast(error, true)
            } else {
                shown.saved(error)
            }
        }
    }

    private fun saved(error: String?) {
        saving = false
        if (error == null) {
            dismissAllowingStateLoss()
            return
        }
        apply?.text = "Apply"
        onSaveFailed()
        val dialog = ConfirmDialog()
        dialog
            .setTitle("Couldn't save your profile")
            .setDescription(error)
            .setOnOkListener { dialog.dismiss() }
            .show(parentFragmentManager, "FixesProfileError")
    }
}
