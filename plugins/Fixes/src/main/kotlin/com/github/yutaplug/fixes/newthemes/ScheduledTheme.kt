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

        /** The user's own gradient, whatever it is by then. */
        const val OWN_GRADIENT = "NITRO_OWN"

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

        /** [ALL], with the user's [gradient] first among the Nitro themes when there is one. */
        fun all(gradient: OwnGradient?): List<ScheduledTheme> {
            if (gradient == null) return ALL
            val out = ArrayList(ALL)
            out.add(ALL.size - NitroTheme.ALL.size, of(gradient))
            return out
        }

        /** The theme saved as [value]; [gradient] is the user's own now. */
        fun byValue(value: String, gradient: OwnGradient?): ScheduledTheme {
            if (value == OWN_GRADIENT && gradient != null) return of(gradient)
            return ALL.firstOrNull { it.value == value } ?: ONYX
        }

        private fun of(gradient: OwnGradient) = ScheduledTheme(
            OWN_GRADIENT,
            "Custom gradient",
            Look(if (gradient.dark) BaseTheme.ASH else BaseTheme.LIGHT, gradient.theme),
        )

        private fun of(base: BaseTheme) = ScheduledTheme(base.name, base.label, Look(base, null))
    }
}

/** The theme Discord 126.21 itself is given under [look]: its light, dark or black one; dark without a look. */
internal fun legacyName(look: Look?): String = when {
    look == null -> ModelUserSettings.THEME_DARK
    look.nitro != null -> if (look.dark) ModelUserSettings.THEME_DARK else ModelUserSettings.THEME_LIGHT
    else -> look.base.legacy
}
