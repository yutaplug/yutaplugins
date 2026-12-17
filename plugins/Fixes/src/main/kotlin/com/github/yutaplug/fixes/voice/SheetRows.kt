package com.github.yutaplug.fixes.voice

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Resources
import android.graphics.Color
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RelativeLayout
import android.widget.TextView
import com.aliucord.Utils
import com.discord.views.CheckedSetting
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.updater.UpdaterUi
import com.lytefast.flexinput.R

/** The parts the call's sheets ([StreamSettingsSheet], [VoiceChangerSheet]) are made of. */
internal object SheetRows {
    fun header(context: Context, title: String) =
        TextView(context, null, 0, R.i.UiKit_Settings_Item_Header).apply { text = title }

    /** A radio row with an icon: [icon] is the name of one of this plugin's drawables, found in [icons]. */
    fun radio(context: Context, title: String, subtitle: String?, icon: String?, icons: Resources?): CheckedSetting {
        val row = Utils.createCheckedSetting(context, CheckedSetting.ViewType.RADIO, title, subtitle)
        val id = icon?.let { icons?.getIdentifier(it, "drawable", "com.github.yutaplug.fixes") } ?: 0
        if (id == 0) return row
        // Placed by hand: the row has a spot for an icon, but Discord never uses it, and it ignores the row's margin.
        val margin = ThemeUi.dp(context, 16)
        val size = ThemeUi.dp(context, 24)
        val content = row.findViewById<View>(Utils.getResId("setting_container", "id"))
        val start = margin + size + margin
        content.setPaddingRelative(start, content.paddingTop, content.paddingEnd, content.paddingBottom)
        val image = ImageView(context)
        image.setImageDrawable(icons!!.getDrawable(id, null))
        image.imageTintList = ColorStateList.valueOf(ThemeUi.color(context, "colorInteractiveNormal", Color.LTGRAY))
        val place = RelativeLayout.LayoutParams(size, size)
        place.addRule(RelativeLayout.ALIGN_PARENT_START)
        place.addRule(RelativeLayout.CENTER_VERTICAL)
        place.marginStart = margin
        row.addView(image, place)
        return row
    }

    /** The button at the end of a sheet. */
    fun button(context: Context, title: String, onClick: () -> Unit): View {
        val button = UpdaterUi.button(context, title, UpdaterUi.Kind.PRIMARY) { onClick() }
        val side = ThemeUi.dp(context, 16)
        val params = LinearLayout.LayoutParams(-1, ThemeUi.dp(context, 48))
        params.setMargins(side, side, side, side)
        button.layoutParams = params
        return button
    }
}
