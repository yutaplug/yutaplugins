package com.github.yutaplug.fixes.newthemes

import com.aliucord.Logger
import com.discord.models.domain.ModelUserSettings
import com.discord.stores.StoreStream
import com.discord.stores.StoreUserSettingsSystem

/** Sets Discord 126.21's own theme (light, dark or black) on this device, without saving it to the account. */
internal object DiscordTheme {
    /**
     * Discord turns "dark" back into its black "pureEvil" while that's the saved one, so it's set aside first,
     * unpublished.
     */
    fun set(name: String, logger: Logger) {
        val system = StoreStream.getUserSettingsSystem()
        try {
            if (system.theme == ModelUserSettings.THEME_PURE_EVIL && name == ModelUserSettings.THEME_DARK) {
                val field = StoreUserSettingsSystem::class.java.getDeclaredField("settings").apply { isAccessible = true }
                val copy = StoreUserSettingsSystem.Settings::class.java.getDeclaredMethod(
                    "copy\$default",
                    StoreUserSettingsSystem.Settings::class.java, String::class.java, String::class.java,
                    Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Any::class.java,
                )
                // Mask 6: keep the language and font size, change only the theme.
                field.set(system, copy.invoke(null, field.get(system), ModelUserSettings.THEME_LIGHT, null, 0, 6, null))
            }
            system.setTheme(name, false, null)
        } catch (e: Throwable) {
            logger.error("Couldn't set Discord's theme to $name", e)
        }
    }
}
