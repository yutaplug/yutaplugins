package com.github.yutaplug.fixes.accounts

import android.content.Context
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.fragment.app.DialogFragment
import com.aliucord.PluginManager
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.utils.DimenUtils
import com.aliucord.widgets.BottomSheet
import com.discord.stores.StoreStream
import com.discord.widgets.user.WidgetUserStatusSheet
import com.github.yutaplug.fixes.FixPatcher
import com.lytefast.flexinput.R

/**
 * "Switch Accounts" in the status picker (hold your avatar in the bottom bar), under Set a custom status. Also in
 * StatusSheetPlus' picker, which replaces Discord's: it only offers the standalone AccountSwitcher plugin, which
 * this fix turns off, so the row is added to its sheet too.
 */
internal class StatusSheetRows(private val fix: AccountSwitcherFix, private val patcher: FixPatcher) {
    private val rowId = View.generateViewId()

    /** StatusSheetPlus' sheet class that's patched, so a reloaded plugin (new class loader) is patched again. */
    private var patchedPlusSheet: Class<*>? = null

    fun patch() {
        patcher.patch(
            WidgetUserStatusSheet::class.java.getDeclaredMethod("onViewCreated", View::class.java, Bundle::class.java),
            Hook { call ->
                // Before StatusSheetPlus' own sheet (shown from its hook on this same method) creates its view.
                patchPlusSheet()
                addNativeRow(call.thisObject as WidgetUserStatusSheet, call.args[0] as View)
            },
        )
    }

    // region Discord's sheet

    /** A copy of the sheet's own status row, with the theme's swap icon and no subtitle. */
    private fun addNativeRow(sheet: WidgetUserStatusSheet, root: View) {
        if (root.findViewById<View>(rowId) != null) return
        val custom = root.findViewById<View>(Utils.getResId("user_status_update_custom", "id")) ?: return
        val list = custom.parent as? ViewGroup ?: return
        val context = root.context
        val row = LayoutInflater.from(context)
            .inflate(Utils.getResId("view_user_status_presence", "layout"), list, false)
        row.id = rowId
        row.findViewById<ImageView>(Utils.getResId("user_status_presence_dot", "id"))?.apply {
            // The status dots are 16dp with a 4dp margin; a 24dp icon without one lines up with them.
            val size = DimenUtils.dpToPx(24)
            layoutParams = (layoutParams as ViewGroup.MarginLayoutParams).apply {
                width = size
                height = size
                setMargins(0, 0, 0, 0)
            }
            setImageDrawable(swapIcon(context))
        }
        row.findViewById<TextView>(Utils.getResId("user_status_presence_title", "id"))?.text = "Switch Accounts"
        row.findViewById<View>(Utils.getResId("user_status_presence_subtitle", "id"))?.visibility = View.GONE
        row.setOnClickListener { openAccounts(sheet) }
        list.addView(row, list.indexOfChild(custom) + 1)
    }

    // endregion

    // region StatusSheetPlus

    private fun patchPlusSheet() {
        val plugin = PluginManager.plugins["StatusSheetPlus"] ?: return
        if (!PluginManager.isPluginEnabled("StatusSheetPlus")) return
        val sheetClass = try {
            plugin.javaClass.classLoader!!.loadClass("me.nyako.aliuplugins.StatusSheet")
        } catch (_: Throwable) {
            return
        }
        if (sheetClass == patchedPlusSheet) return
        patchedPlusSheet = sheetClass
        try {
            patcher.patch(
                sheetClass.getDeclaredMethod("onViewCreated", View::class.java, Bundle::class.java),
                Hook { call -> addPlusRow(call.thisObject as BottomSheet) },
            )
        } catch (e: Throwable) {
            fix.logger.error("Couldn't add Switch Accounts to StatusSheetPlus", e)
        }
    }

    /** A row like StatusSheetPlus' own (an icon and a settings text), at the end of its sheet. */
    private fun addPlusRow(sheet: BottomSheet) {
        val context = sheet.context ?: return
        val root = sheet.view
        if (root?.findViewById<View>(rowId) != null) return
        // It shows its own Switch Accounts only for the standalone plugin, which never runs together with this fix.
        if (root != null && hasText(root, "Switch Accounts")) return
        val padding = DimenUtils.defaultPadding
        sheet.addView(
            LinearLayout(context).apply {
                id = rowId
                gravity = Gravity.CENTER_VERTICAL
                setOnClickListener { openAccounts(sheet) }
                addView(
                    ImageView(context).apply {
                        setImageDrawable(swapIcon(context))
                        scaleType = ImageView.ScaleType.FIT_CENTER
                    },
                    LinearLayout.LayoutParams(64, 64),
                )
                addView(
                    TextView(context, null, 0, R.i.UiKit_Settings_Item_Icon).apply {
                        text = "Switch Accounts"
                        setPadding(padding, padding, padding, padding)
                    },
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                )
            },
        )
    }

    private fun hasText(view: View, text: String): Boolean {
        if (view is TextView) return view.text?.toString() == text
        if (view !is ViewGroup) return false
        var i = 0
        while (i < view.childCount) {
            if (hasText(view.getChildAt(i++), text)) return true
        }
        return false
    }

    // endregion

    private fun openAccounts(sheet: DialogFragment) {
        if (!sheet.isAdded) return
        val manager = sheet.parentFragmentManager
        sheet.dismiss()
        AccountsSheet.show(fix, manager, false)
    }

    /** Discord's swap icon for the theme (`?attr/ic_swap_vertical_circle`: white or grey at 60%). */
    private fun swapIcon(context: Context): Drawable? {
        val value = TypedValue()
        val attr = Utils.getResId("ic_swap_vertical_circle", "attr")
        if (attr != 0 && context.theme.resolveAttribute(attr, value, true) && value.resourceId != 0) {
            return ContextCompat.getDrawable(context, value.resourceId)
        }
        val light = StoreStream.getUserSettingsSystem().theme == "light"
        val fallback = Utils.getResId(
            if (light) "ic_swap_vertical_circle_grey_a60_24dp" else "ic_swap_vertical_circle_white_a60_24dp",
            "drawable",
        )
        return if (fallback != 0) ContextCompat.getDrawable(context, fallback) else null
    }
}
