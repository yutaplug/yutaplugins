package com.github.yutaplug.fixes.modernlayout

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import com.aliucord.Utils
import com.discord.utilities.colors.ColorPickerUtils
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixChoice
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.channellist.ChannelListParts
import com.github.yutaplug.fixes.layout.DiscordCardsFix
import com.github.yutaplug.fixes.modernlist.ModernListFix
import com.github.yutaplug.fixes.statusbubble.StatusBubbleFix
import com.lytefast.flexinput.R
import b.k.a.a.f as ColorPicked

/** What [CardColorsFix] has a color for, each with its own choice. */
internal enum class CardPart(key: String, val title: String, description: String) {
    CARD("cardColorsCards", "Cards", "The cards in settings, menus and profiles."),
    BUTTON("cardColorsButtons", "Search button", "The search, invite and events buttons of Modern channel list."),
    CHAT_BOX("cardColorsChatBox", "Chat box", "Modern chat box's card."),
    BUBBLE("cardColorsBubble", "Status bubble", "The bubble with a custom status, in the settings and on Modern profiles."),
    ;

    val choice = FixChoice(
        key,
        title,
        description,
        listOf("Slightly lighter" to SHADE, "From your theme" to THEME, "Custom color" to CUSTOM),
        SHADE,
    )

    /** Where the color picked for it is saved. */
    val colorKey = key + "Picked"
}

private const val SHADE = "shade"
private const val THEME = "theme"
private const val CUSTOM = "custom"

/**
 * The color of cards and what goes with them. While it's off they get a custom theme's own backgrounds
 * ([ThemeBackgrounds]), which some themes have darker than the page: Catppuccin's cards looked like holes in it.
 */
internal class CardColorsFix :
    Fix(
        "CardColors",
        "Card colors",
        "Choose the color of cards, Modern channel list's search button, Modern chat box and the status bubble: slightly " +
            "lighter than what's behind them (darker in light themes), from your custom theme, or any color.",
    ) {
    override val fixChoices get() = CardPart.values().map { it.choice }

    override fun start(context: Context) {
        current = this
    }

    override fun stop(context: Context) {
        current = null
    }

    override fun onToggled() = recolor()

    override fun onChoiceChanged(choice: FixChoice) = recolor()

    /** What's already on screen. Menus, profiles and settings pages get their color each time they open. */
    private fun recolor() {
        for (fix in plugin.fixes) {
            when (fix) {
                is ModernListFix, is ModernChatBoxFix, is DiscordCardsFix -> plugin.restartFix(fix)
                is StatusBubbleFix -> fix.recolor()
                else -> {}
            }
        }
    }

    /** "Custom color" is saved once a color is picked for it. */
    override fun canChoose(choice: FixChoice, value: String, context: Context): Boolean {
        if (value != CUSTOM) return true
        pickColor(CardPart.values().first { it.choice === choice }, context)
        return false
    }

    /** Discord's own color picker, as for role colors. */
    private fun pickColor(part: CardPart, context: Context) {
        val activity = ChannelListParts.activityOf(context) ?: return
        val picker = ColorPickerUtils.INSTANCE.buildColorPickerDialog(
            activity,
            Utils.getResId("cpv_default_title", "string"),
            settings.getInt(part.colorKey, preview(part, context)) or OPAQUE,
        )
        picker.requireArguments().putBoolean("allowReset", false)
        picker.k = object : ColorPicked {
            override fun onColorSelected(dialogId: Int, color: Int) {
                settings.setInt(part.colorKey, color or OPAQUE)
                settings.setString(part.choice.key, CUSTOM)
                if (started) recolor()
                refreshOptionsPage()
            }

            override fun onColorReset(dialogId: Int) {}

            override fun onDialogDismissed(dialogId: Int) {}
        }
        picker.show(activity.supportFragmentManager, "FixesCardColor")
    }

    /** The color chosen for [part], or null for the usual shade. */
    private fun chosen(part: CardPart, context: Context, behind: Array<out String>): Int? = when (choiceOf(part.choice)) {
        THEME -> ThemeBackgrounds.on(context, *behind)
        CUSTOM -> settings.getInt(part.colorKey, 0).takeIf { it != 0 }
        else -> null
    }

    // region Preview

    /** Each part's color on the page, also while this is off. */
    override fun optionsPreview(context: Context): View {
        val list = LinearLayout(context)
        list.orientation = LinearLayout.VERTICAL
        val side = ThemeUi.dp(context, 16)
        val gap = ThemeUi.dp(context, 8)
        list.setPadding(side, gap, side, gap)
        for (part in CardPart.values()) {
            val sample = TextView(context, null, 0, R.i.UiKit_TextView_Semibold)
            sample.text = part.title
            sample.gravity = Gravity.CENTER_VERTICAL
            sample.setTextColor(ModernColors.strong(context))
            sample.setPadding(side, 0, side, 0)
            val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ThemeUi.dp(context, 40))
            params.bottomMargin = gap
            list.addView(sample, params)
        }
        refreshOptionsPreview(list)
        return list
    }

    override fun refreshOptionsPreview(preview: View) {
        val list = preview as LinearLayout
        for (part in CardPart.values()) {
            list.getChildAt(part.ordinal)?.background = GradientDrawable().apply {
                cornerRadius = ThemeUi.dp(list.context, 12).toFloat()
                setColor(preview(part, list.context))
            }
        }
    }

    /** What [part] looks like on a page, solid. */
    private fun preview(part: CardPart, context: Context): Int {
        val color = chosen(part, context, ThemeBackgrounds.pages) ?: when (part) {
            CardPart.CARD -> ModernColors.lift(context)
            CardPart.CHAT_BOX -> ModernColors.chatBoxShade(context)
            else -> ThemeUi.faint(context)
        }
        return ColorUtils.compositeColors(color, ThemeUi.color(context, "colorBackgroundPrimary", Color.DKGRAY) or OPAQUE)
    }

    // endregion

    companion object {
        private const val OPAQUE = 0xFF shl 24

        @Volatile private var current: CardColorsFix? = null

        /**
         * What to fill [part] with when it's on all of [behind] (theme attributes), or null for its usual shade. While
         * this is off, that's a custom theme's own background.
         */
        fun fill(part: CardPart, context: Context, vararg behind: String): Int? {
            val fix = current ?: return ThemeBackgrounds.on(context, *behind)
            return fix.chosen(part, context, behind)
        }

        /** For a card on a page or sheet. */
        fun card(context: Context): Int? = fill(CardPart.CARD, context, *ThemeBackgrounds.pages)
    }
}
