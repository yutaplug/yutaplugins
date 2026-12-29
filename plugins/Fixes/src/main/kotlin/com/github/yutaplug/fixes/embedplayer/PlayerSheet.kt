package com.github.yutaplug.fixes.embedplayer

import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.widget.NestedScrollView
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.voice.SheetRows
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.lytefast.flexinput.R

/**
 * The player's sheets (quality, download, captions, speed): a title and rows to pick one of, with [selected] marked,
 * or without marks when it's -1. A plain dialog and not one of Discord's fragments, since the full screen player's
 * activity can't hold those.
 */
internal class PlayerSheet(
    context: Context,
    private val title: String,
    private val rows: List<String>,
    private val selected: Int,
    private val onPick: (Int) -> Unit,
) : BottomSheetDialog(context) {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val column = LinearLayout(context)
        column.orientation = LinearLayout.VERTICAL
        column.setPadding(0, 0, 0, ThemeUi.dp(context, 16))
        column.addView(SheetRows.header(context, title))
        for ((index, name) in rows.withIndex()) {
            val row = if (selected < 0) {
                TextView(context, null, 0, R.i.UiKit_Settings_Item_Icon).apply {
                    text = name
                    setOnClickListener { pick(index) }
                }
            } else {
                SheetRows.radio(context, name, null, null, null).apply {
                    isChecked = index == selected
                    e { pick(index) }
                }
            }
            column.addView(row, LinearLayout.LayoutParams(-1, -2))
        }
        val scroll = NestedScrollView(context)
        scroll.setBackgroundColor(ThemeUi.color(context, "colorBackgroundPrimary", Color.DKGRAY))
        scroll.addView(column)
        setContentView(scroll)
        // Open all the way: in landscape, Android would only show its first rows.
        val behavior = behavior
        behavior.setSkipCollapsed(true)
        behavior.setState(BottomSheetBehavior.STATE_EXPANDED)
    }

    private fun pick(index: Int) {
        dismiss()
        onPick(index)
    }
}
