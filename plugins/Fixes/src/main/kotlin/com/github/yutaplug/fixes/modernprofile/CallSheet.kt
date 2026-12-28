package com.github.yutaplug.fixes.modernprofile

import android.content.res.Resources
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.aliucord.Logger
import com.discord.app.AppBottomSheet
import com.discord.widgets.user.usersheet.WidgetUserSheet
import com.discord.widgets.user.usersheet.WidgetUserSheetViewModel
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.modernlayout.CardPiece
import com.github.yutaplug.fixes.modernlayout.ModernColors
import com.github.yutaplug.fixes.modernlayout.ModernShapes
import com.github.yutaplug.fixes.modernlayout.SheetHandle
import com.github.yutaplug.fixes.onboarding.PickRow
import com.lytefast.flexinput.R

/** Opened by a profile's Call button: a voice or a video call. Each does what Discord's own button for it does. */
internal class CallSheet : AppBottomSheet() {
    /** Both null after Android made the sheet again on its own: then it just closes. */
    private var profile: WidgetUserSheet? = null
    private var icons: Resources? = null

    /** Not used: the sheet's view is made in [onCreateView]. */
    override fun getContentViewResId(): Int = 0

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val context = requireContext()
        val behind = ThemeUi.color(context, "colorBackgroundPrimary", 0xFF36393F.toInt())
        val root = LinearLayout(context)
        root.orientation = LinearLayout.VERTICAL
        root.background = LayerDrawable(arrayOf(ColorDrawable(behind), SheetHandle(context)))
        val side = ThemeUi.dp(context, 16)
        root.setPadding(side, ThemeUi.dp(context, 28), side, side)
        root.addView(row("start_voice_call", "new_icon_phonecall", first = true) { it.launchVoiceCall() })
        root.addView(row("start_video_call", "new_icon_video", first = false) { it.launchVideoCall() })
        return root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        (view.parent as? View)?.let { ModernShapes.roundTop(it, ThemeUi.dp(view.context, 16)) }
        if (profile == null) dismiss()
    }

    override fun onDestroyView() {
        profile = null
        super.onDestroyView()
    }

    private fun row(name: String, icon: String, first: Boolean, call: (WidgetUserSheetViewModel) -> Unit): View {
        val context = requireContext()
        val row = TextView(context, null, 0, R.i.UiKit_TextView_Semibold)
        val color = ModernColors.strong(context)
        row.setText(ThemeUi.resourceId(name, "string"))
        row.textSize = 16f
        row.setTextColor(color)
        row.gravity = Gravity.CENTER_VERTICAL
        val side = ThemeUi.dp(context, 16)
        row.setPadding(side, side, side, side)
        val size = ThemeUi.dp(context, 24)
        PickRow.ownIcon(icons, icon, color)?.let {
            it.setBounds(0, 0, size, size)
            row.compoundDrawablePadding = side
            row.setCompoundDrawablesRelative(it, null, null, null)
        }
        val round = side.toFloat()
        val card = CardPiece(ModernColors.card(context), round, first, !first, ModernColors.line(context), side * 2 + size)
        row.background = ModernShapes.pressable(context, card, CardPiece(Color.WHITE, round, first, !first))
        row.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        row.setOnClickListener {
            val from = profile
            dismiss()
            if (from == null || from.view == null) return@setOnClickListener
            try {
                call(viewModel.invoke(null, from) as WidgetUserSheetViewModel)
            } catch (e: Throwable) {
                Logger("Fixes/ModernProfile").error("Couldn't start the call", e)
            }
        }
        return row
    }

    companion object {
        private val viewModel by lazy {
            WidgetUserSheet::class.java.getDeclaredMethod("access\$getViewModel\$p", WidgetUserSheet::class.java)
        }

        fun open(profile: WidgetUserSheet, icons: Resources?) {
            val sheet = CallSheet()
            sheet.profile = profile
            sheet.icons = icons
            sheet.show(profile.parentFragmentManager, "Fixes call")
        }
    }
}
