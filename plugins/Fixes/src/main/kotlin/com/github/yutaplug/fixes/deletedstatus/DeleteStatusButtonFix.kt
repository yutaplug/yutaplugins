package com.github.yutaplug.fixes.deletedstatus

import android.content.Context
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.stores.StoreStream
import com.discord.utilities.presence.PresenceUtils
import com.discord.widgets.user.WidgetUserSetCustomStatus
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.onboarding.PickRow

/**
 * Newer Discord's red "Delete status" under the times on the custom status screen, while you have a status. Discord
 * deletes it itself when an empty one is saved, says so and closes the screen, so the button only does those two steps.
 */
internal class DeleteStatusButtonFix :
    Fix(
        "DeleteStatusButton",
        "Delete status button",
        "Adds newer Discord's Delete status button to the custom status screen.",
    ) {
    override fun start(context: Context) {
        patcher.patch(
            WidgetUserSetCustomStatus::class.java.getDeclaredMethod("onViewBound", View::class.java),
            Hook { call ->
                try {
                    addTo(call.thisObject as WidgetUserSetCustomStatus, call.args[0] as View)
                } catch (e: Throwable) {
                    logger.error("Couldn't add the Delete status button", e)
                }
            },
        )
    }

    override fun stop(context: Context) {}

    private fun addTo(screen: WidgetUserSetCustomStatus, root: View) {
        // The same status the screen starts with.
        val own = StoreStream.getPresences().localPresence ?: return
        if (PresenceUtils.INSTANCE.getCustomStatusActivity(own) == null) return
        val times = root.findViewById<View>(Utils.getResId("set_custom_status_expiration", "id")) ?: return
        val time = root.findViewById<TextView>(Utils.getResId("set_custom_status_expiration_never", "id")) ?: return
        val page = times.parent as? ViewGroup ?: return
        val row = LayoutInflater.from(page.context)
            .inflate(Utils.getResId("icon_list_item_text_view", "layout"), page, false) as TextView
        val red = ContextCompat.getColor(row.context, Utils.getResId("status_red", "color"))
        // Discord's own text is translated, but newer Discord calls it this in English.
        val text = row.context.getString(Utils.getResId("custom_status_clear_custom_status", "string"))
        row.text = if (text == "Clear Status") "Delete status" else text
        row.setTextColor(red)
        row.typeface = time.typeface
        row.setTextSize(TypedValue.COMPLEX_UNIT_PX, time.textSize)
        row.setCompoundDrawablesRelativeWithIntrinsicBounds(PickRow.discordIcon(row.context, "ic_delete_24dp", red), null, null, null)
        // The times' own margin, so the icon starts where their texts do.
        (row.layoutParams as ViewGroup.MarginLayoutParams).apply {
            marginStart = ThemeUi.dp(row.context, 8)
            marginEnd = marginStart
        }
        row.setOnClickListener {
            try {
                val model = WidgetUserSetCustomStatus.`access$getViewModel$p`(screen)
                model.clearStatusTextAndEmoji()
                model.saveStatus()
            } catch (e: Throwable) {
                logger.error("Couldn't delete the status", e)
            }
        }
        page.addView(row, page.indexOfChild(times) + 1)
    }
}
