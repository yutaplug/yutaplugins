package com.github.yutaplug.fixes

import android.content.Context
import android.content.res.Resources
import com.aliucord.Logger
import com.aliucord.api.PatcherAPI
import com.aliucord.api.SettingsAPI

/** The settings' categories, in the order of their tabs. */
internal enum class Category(val title: String, val explanation: String) {
    ESSENTIAL(
        "Essential",
        "Fixes for things that are broken in Discord 126.21 or stopped working with Discord's newer servers. " +
            "They're all on by default.",
    ),
    BACKPORTS(
        "Backports",
        "Features from newer Discord, brought to this version. They're all on by default.",
    ),
    OTHER(
        "Other",
        "Optional changes to how the app works. They're all off until you turn them on.",
    ),
}

/**
 * One independently toggleable fix. [id] is also the name of the standalone plugin it replaces, which is
 * uninstalled once the fix takes its place (see [Fixes]), and the key of its on/off setting.
 */
internal abstract class Fix(
    val id: String,
    val title: String,
    val description: String,
    /** Hooks that only take effect for newly created activities or after Discord caches them. */
    val requiresRestart: Boolean = false,
    /** Shown in the settings, and confirmed before turning the fix on, e.g. while it's still being tested. */
    val warning: String? = null,
    /**
     * When set, the fix is always off whatever was saved, and its switch is greyed out; tapping it shows
     * this reason. For fixes that are broken until further notice.
     */
    val disabledReason: String? = null,
) {
    lateinit var plugin: Fixes
        private set
    lateinit var patcher: FixPatcher
        private set
    lateinit var logger: Logger
        private set

    /** Set by [Fixes] from the list the fix is in. */
    var category = Category.ESSENTIAL
        internal set

    /** Whether the fix is on until the user toggles it (only an explicit toggle is saved): all but [Category.OTHER]. */
    val enabledByDefault: Boolean get() = category != Category.OTHER

    val settings: SettingsAPI get() = plugin.settings
    val resources: Resources? get() = plugin.resources

    internal var started = false

    internal fun attach(plugin: Fixes, api: PatcherAPI) {
        if (::patcher.isInitialized) return
        this.plugin = plugin
        patcher = FixPatcher(api)
        logger = Logger("Fixes/$id")
    }

    abstract fun start(context: Context)

    abstract fun stop(context: Context)

    /** Called after the user turns this fix on or off in the settings, once it has started or stopped. */
    open fun onToggled() {}

    /** Other standalone plugins (or old fix ids) this fix also replaces. */
    open val alsoReplaces: List<String> get() = emptyList()

    /** Every standalone plugin this fix replaces. */
    val replaces: List<String> get() = listOf(id) + alsoReplaces

    /** Switches shown on this fix's options page ([FixOptionsPage]), opened from its row in the settings. */
    open val fixOptions: List<FixOption> get() = emptyList()

    fun isOptionOn(option: FixOption): Boolean = settings.getBool(option.key, option.default)

    /** Called after one of [fixOptions] changed. Restarts the fix unless it applies the change itself. */
    open fun onOptionChanged(option: FixOption) {
        plugin.restartFix(this)
    }

    /**
     * Copies the settings of the standalone plugin this fix replaces ([id]'s own settings file) into the
     * Fixes settings. Runs once, before the fix first starts.
     */
    open fun importLegacySettings(legacy: SettingsAPI) {}
}

/** One on/off option of a fix, stored in the Fixes settings under [key]. */
internal class FixOption(val key: String, val title: String, val description: String, val default: Boolean)
