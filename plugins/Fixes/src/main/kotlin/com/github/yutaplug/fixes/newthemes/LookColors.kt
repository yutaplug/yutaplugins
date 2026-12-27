package com.github.yutaplug.fixes.newthemes

/**
 * What the app is drawn in: a base theme, or a Nitro theme ([nitro]) drawn over the base it comes in. What the Themes
 * plugin's custom theme sets ([custom]) is left to it.
 */
internal class Look(val base: BaseTheme, val nitro: NitroTheme?, private val custom: CustomTheme? = null) {
    /** Whether Discord's dark theme (rather than its light one) is under it. */
    val dark: Boolean get() = nitro?.dark ?: base.dark

    val key: String = base.name + "/" + (nitro?.key ?: "-1") + (custom?.let { "/" + it.key } ?: "")

    /** Whether the custom theme recolors the color resource [name]. */
    fun leavesColor(name: String): Boolean = custom?.setsColor(name) == true

    /** Whether the theme attribute [name] shows the custom theme's color. */
    fun leavesAttr(name: String): Boolean = custom?.setsAttr(name, this) == true

    /** Whether the custom theme's picture is behind the chat, and only there and in the settings. */
    val chatPicture: Boolean get() = custom?.picture == CustomTheme.Picture.CHAT

    /**
     * The layer drawn over a Nitro theme's gradient behind every window and sheet: the chat's (newer Discord's
     * `background-base-low` layer). Panels only add what their own layer has beyond it ([color]), so where 126.21 puts
     * a panel inside another of the same kind, nothing gets darker; it would if each drew its whole layer.
     */
    fun backdropLayer(): Int {
        return layer(Surface.CHAT)
    }

    /** [surface]'s whole layer over the gradient, for something that draws its own backdrop (0 without a Nitro theme). */
    fun layer(surface: Surface): Int {
        val nitro = nitro ?: return 0
        return alpha(surface.layer(nitro.dark, nitro.fade)) or if (nitro.dark) 0x000000 else 0xffffff
    }

    fun color(surface: Surface): Int {
        val nitro = nitro ?: return OPAQUE or solid(surface)
        val layer = if (nitro.dark) 0x000000 else 0xffffff
        val see = surface.layer(nitro.dark, nitro.fade)
        val under = Surface.CHAT.layer(nitro.dark, nitro.fade)
        return when (surface) {
            // Things inside panels: a light tint of their own, as newer Discord's mobile app draws them.
            Surface.FIELD -> if (nitro.dark) 0x1f000000 else 0x05000000
            Surface.CARD -> 0x1f97979f
            // Popups and bars can't show the gradient: the layer over the gradient's middle color.
            Surface.FLOAT, Surface.NESTED, Surface.BAR -> mix(nitro.colorAt(nitro.midpoint), layer or OPAQUE, see)
            // Material's surface (app bars): nothing of its own, the backdrop shows.
            Surface.MATERIAL -> 0
            // Panels: what their layer adds over the backdrop's (the chat's own is nothing more).
            else -> alpha(1f - (1f - see) / (1f - under)) or layer
        }
    }

    /**
     * What covers a hidden spoiler ([SPOILER_ATTR]), or null to leave Discord's color. Discord's dark theme takes it
     * from `primary_700`, a panel's color: see-through with a Nitro theme, so the image, embed or file under it
     * showed. It gets the same shade, opaque. In Onyx that color is the chat's own black, so hidden spoilers couldn't be
     * seen: it gets newer Discord's `spoiler-hidden-background` for that theme. The light theme's own (`primary_300`)
     * isn't changed by a look.
     */
    fun spoilerCover(): Int? = when {
        nitro != null -> if (nitro.dark) color(Surface.BAR) else null
        base == BaseTheme.ONYX -> OPAQUE or ONYX_SPOILER
        else -> null
    }

    /**
     * The color resource for hidden spoilers in previews and in-app notifications ([SPOILER_PREVIEW_ATTR]), or null to
     * leave Discord's (`primary_600`, black in Onyx like what's under it). A grey no look changes, close to [ONYX_SPOILER].
     */
    fun spoilerPreviewCover(): String? = if (nitro == null && base == BaseTheme.ONYX) "primary_dark_500" else null

    private fun alpha(opacity: Float): Int = Math.round(Math.max(0f, Math.min(1f, opacity)) * 255f) shl 24

    private fun solid(surface: Surface): Int = when (surface) {
        Surface.CHAT -> base.low
        Surface.SIDE -> base.lower
        Surface.TABS -> if (base.dark) base.lowest else base.lower
        Surface.DEEP, Surface.BAR -> base.lowest
        Surface.FIELD -> base.field
        Surface.FLOAT, Surface.MATERIAL -> base.high
        Surface.NESTED -> base.higher
        Surface.CARD -> base.highest
    }
}

/** The color of a hidden spoiler's cover. */
internal const val SPOILER_ATTR = "theme_chat_spoiler_bg"

/** The same in forum post and thread previews and in-app notifications. Must stay a resource: Discord loads it as a drawable. */
internal const val SPOILER_PREVIEW_ATTR = "theme_chat_spoiler_inapp_bg"

private const val ONYX_SPOILER = 0x595a63

/**
 * Where 126.21 draws each kind of background: the theme attributes its layouts use ([attrs]), and the colors some
 * layouts and shapes name directly, in its dark ([darkColors]) and light ([lightColors]) themes. Text colors
 * (`primary_100` to `primary_500` and their `_dark`/`_light` copies, `white`) are never changed, so text stays readable
 * whatever the theme. [darkLayer] and [lightLayer] are how opaque the layer over a Nitro gradient is there. The light
 * ones are newer Discord's values for its own custom themes at their most colorful setting; the dark ones let a fifth
 * less of the gradient through than those (1 - 0.8 × (1 - value)), which keeps how much darker each panel is than the
 * chat. Desktop's presets are darker still (0.8 to 0.9), but drawn on a phone that left little of the gradient to see.
 */
internal enum class Surface(
    val attrs: List<String>,
    val darkColors: List<String>,
    val lightColors: List<String>,
    val darkLayer: Float,
    val lightLayer: Float,
) {
    /** The chat and most pages: `background-base-low`. */
    CHAT(
        listOf("colorBackgroundPrimary", "colorBackgroundMobilePrimary", "colorPrimary", "primary_600"),
        listOf("primary_600", "primary_dark_600"),
        emptyList(),
        0.661f, 0.54f,
    ),

    /** The channel list, toolbars and sheets: `background-base-lower`. */
    SIDE(
        listOf("colorBackgroundSecondary", "colorBackgroundMobileSecondary", "toolbarColor", "primary_630"),
        listOf("primary_630", "primary_dark_630"),
        listOf("primary_light_100", "primary_light_130"),
        0.69f, 0.576f,
    ),

    /**
     * The bottom tabs, under the channel list. Like in 126.21's own themes: darker than it in the dark ones, and the
     * same in the light one, where a line divides them.
     */
    TABS(listOf("colorTabsBackground"), emptyList(), emptyList(), 0.718f, 0.576f),

    /** The server list and the darkest panels: `background-base-lowest`. */
    DEEP(
        listOf("colorBackgroundSecondaryAlt", "colorBackgroundTertiary", "primary_660", "primary_700"),
        listOf("primary_660", "primary_700", "primary_dark_660", "primary_dark_700", "primary_dark_730", "primary_dark_760"),
        listOf("primary_light_160", "primary_light_200"),
        0.718f, 0.612f,
    ),

    /** The chat box and text fields ([BaseTheme.field]). */
    FIELD(listOf("primary_560"), listOf("primary_560", "primary_dark_560"), emptyList(), 0f, 0f),

    /** Popups and floating panels: `background-surface-high`. */
    FLOAT(
        listOf("colorBackgroundFloating", "primary_800", "notice_popup_bg"),
        listOf("primary_800", "primary_dark_800", "primary_dark_830", "primary_dark_860"),
        emptyList(),
        0.632f, 0.86f,
    ),

    /** Panels inside popups: `background-surface-higher`. */
    NESTED(listOf("colorBackgroundNestedFloating"), emptyList(), emptyList(), 0.603f, 0.86f),

    /** Material's surface color, which its app bars are filled with (under Discord's toolbars). */
    MATERIAL(listOf("colorSurface"), emptyList(), emptyList(), 0f, 0f),

    /** Cards and raised rows: `background-surface-highest`. */
    CARD(emptyList(), listOf("primary_dark_530"), emptyList(), 0f, 0f),

    /** The status and navigation bars, and the darkest edge 126.21 tints with them. */
    BAR(listOf("colorPrimaryDark"), emptyList(), emptyList(), 0.718f, 0.612f),
    ;

    /**
     * How opaque the layer over a Nitro theme's gradient is here, with [fade] of it hidden: 0 for [darkLayer] or
     * [lightLayer], up to 1 for a custom theme's lowest "Color Intensity". Newer Discord's layers grow with it by
     * 0.72 to 1 (its light popups by 0.86 to 1); the dark ones here still let a fifth less through than those.
     */
    fun layer(dark: Boolean, fade: Float): Float {
        val full = if (dark) darkLayer else lightLayer
        if (fade <= 0f) return full
        if (dark) return 1f - 0.8f * (1f - (1f - (1f - full) / 0.8f) * (1f + fade * 0.28f / 0.72f))
        val popup = this == FLOAT || this == NESTED
        return Math.min(1f, full * (1f + fade * (if (popup) 0.14f / 0.86f else 0.28f / 0.72f)))
    }
}
