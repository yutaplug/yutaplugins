package com.github.yutaplug.fixes.newserversettings.roles

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.content.ContextCompat
import com.aliucord.Utils
import com.discord.widgets.servers.WidgetServerSettingsEditRole
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.modernlayout.ModernColors
import com.github.yutaplug.fixes.onboarding.PickRow

/** What the role pages are made of: newer Discord's rounded cards, with a line between their rows. */
internal object RoleCards {
    /** The space next to the cards, and in a row next to its text, in dp. */
    const val SIDE = 16
    const val RADIUS = 16

    /** An intent extra of a role's page that shows only its permissions. */
    const val PERMISSIONS_ONLY = "FixesRolePermissions"

    /** The lines leave out hidden rows by themselves, and start [lineStart] dp from the card's side. */
    fun card(context: Context, lineStart: Int = SIDE): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            setColor(ModernColors.card(context))
            cornerRadius = ThemeUi.dp(context, RADIUS).toFloat()
        }
        clipToOutline = true
        showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
        dividerDrawable = line(context, lineStart)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            val side = ThemeUi.dp(context, SIDE)
            setMargins(side, 0, side, side)
        }
    }

    private fun line(context: Context, start: Int): Drawable {
        val line = GradientDrawable()
        line.setColor(ModernColors.line(context))
        line.setSize(-1, Math.max(1, ThemeUi.dp(context, 1) / 2))
        val space = ThemeUi.dp(context, start)
        val rtl = context.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
        return InsetDrawable(line, if (rtl) 0 else space, 0, if (rtl) space else 0, 0)
    }

    /** The arrow at the end of a row that opens something. */
    fun arrow(context: Context) = ImageView(context).apply {
        setImageDrawable(themed(context, "ic_navigate_next"))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** One of Discord's icons that each theme has its own of, already in the right color. */
    fun themed(context: Context, attribute: String): Drawable? {
        val icon = TypedValue()
        context.theme.resolveAttribute(ThemeUi.resourceId(attribute, "attr"), icon, true)
        return if (icon.resourceId == 0) null else ContextCompat.getDrawable(context, icon.resourceId)
    }

    fun highlight(view: View) {
        val pressed = TypedValue()
        view.context.theme.resolveAttribute(android.R.attr.selectableItemBackground, pressed, true)
        view.setBackgroundResource(pressed.resourceId)
    }

    /** Puts [end] at the end of a select menu row, on its checkbox. That stays, as the row's texts are placed next to it. */
    fun putAtEnd(row: PickRow, end: ImageView) {
        row.check.visibility = View.INVISIBLE
        end.scaleType = ImageView.ScaleType.CENTER
        val size = ThemeUi.dp(end.context, 40)
        val place = ConstraintLayout.LayoutParams(size, size)
        place.endToEnd = ConstraintLayout.LayoutParams.PARENT_ID
        place.topToTop = ConstraintLayout.LayoutParams.PARENT_ID
        place.bottomToBottom = ConstraintLayout.LayoutParams.PARENT_ID
        place.marginEnd = ThemeUi.dp(end.context, 8)
        (row.view as ConstraintLayout).addView(end, place)
    }

    /** Opens Discord's page for a role, or only its permissions. */
    fun open(context: Context, guildId: Long, roleId: Long, permissionsOnly: Boolean = false) {
        val intent = Intent()
            .putExtra("INTENT_EXTRA_GUILD_ID", guildId)
            .putExtra("INTENT_EXTRA_ROLE_ID", roleId)
        if (permissionsOnly) intent.putExtra(PERMISSIONS_ONLY, true)
        Utils.openPage(context, WidgetServerSettingsEditRole::class.java, intent)
    }

    fun iconColor(context: Context) = ThemeUi.color(context, "colorInteractiveNormal", Color.LTGRAY)

    /** Discord shows roles without a color in this one. */
    const val NO_COLOR = 0x99AAB5
}
