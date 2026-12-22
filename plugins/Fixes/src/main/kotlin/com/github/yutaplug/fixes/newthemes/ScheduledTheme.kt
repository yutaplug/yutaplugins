package com.github.yutaplug.fixes.newthemes

import com.discord.models.domain.ModelUserSettings

/**
 * A theme the Scheduled theme fix can show: one of New themes' ([look]), or 126.21's own dark theme (null). [value] is
 * how it's saved.
 */
internal class ScheduledTheme private constructor(val value: String, val label: String, val look: Look?) {
    /** The theme Discord itself is given for it. */
    val legacy: String get() = legacyName(look)

    companion object {
        private const val OLD_DARK = "OLD_DARK"
        private const val NITRO = "NITRO_"

        val ONYX = of(BaseTheme.ONYX)

        /** Everything New themes has. */
        val ALL: List<ScheduledTheme> by lazy {
            BaseTheme.values().map { of(it) } +
                ScheduledTheme(OLD_DARK, "Old dark theme", null) +
                NitroTheme.ALL.map {
                    ScheduledTheme(NITRO + it.id, it.name, Look(if (it.dark) BaseTheme.ASH else BaseTheme.LIGHT, it))
                }
        }

        /** What Discord 126.21 has on its own, for when New themes is off. */
        val OWN: List<ScheduledTheme> by lazy {
            listOf(
                of(BaseTheme.LIGHT),
                ScheduledTheme(OLD_DARK, "Dark", null),
                ScheduledTheme(BaseTheme.ONYX.name, "Black (AMOLED)", Look(BaseTheme.ONYX, null)),
            )
        }

        fun byValue(value: String): ScheduledTheme = ALL.firstOrNull { it.value == value } ?: ONYX

        private fun of(base: BaseTheme) = ScheduledTheme(base.name, base.label, Look(base, null))
    }
}

/** The theme Discord 126.21 itself is given under [look]: its light, dark or black one; dark without a look. */
internal fun legacyName(look: Look?): String = when {
    look == null -> ModelUserSettings.THEME_DARK
    look.nitro != null -> if (look.dark) ModelUserSettings.THEME_DARK else ModelUserSettings.THEME_LIGHT
    else -> look.base.legacy
}
