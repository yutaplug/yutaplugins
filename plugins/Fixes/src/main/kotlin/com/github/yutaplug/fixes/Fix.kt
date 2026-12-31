package com.github.yutaplug.fixes

import android.content.Context
import android.content.res.Resources
import android.widget.TextView
import com.aliucord.Logger
import com.aliucord.api.PatcherAPI
import com.aliucord.api.SettingsAPI
import com.discord.views.CheckedSetting
import java.util.Collections
import java.util.WeakHashMap

/** The settings' categories, in the order of their tabs. */
internal enum class Category(val title: String, val explanation: String) {
    ESSENTIAL(
        "Essential",
        "Fixes for things that are broken in Discord 126.21 or stopped working with Discord's newer servers. " +
            "They're all on by default.",
    ),
    BACKPORTS(
        "Backports",
        "Features from newer Discord, brought to this version. They're off until you turn them on.",
    ),
    OTHER(
        "Other",
        "Optional changes to how the app works. They're all off until you turn them on.",
    ),
    LAYOUT(
        "Layout",
        "Changes to how the app looks: hide buttons you don't use, and other layouts. They're all off until you " +
            "turn them on.",
    ),
}

/**
 * One independently toggleable fix. [id] is also the name of the standalone plugin it replaces, which is
 * disabled once the fix takes its place (see [Fixes]), and the key of its on/off setting.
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

    /** The group it's listed in on its tab's page, behind one row ([FixGroupPage]), or null to be listed on the tab. */
    var group: FixGroup? = null
        internal set

    /** A second group whose page lists it too, with the same switch. */
    var alsoInGroup: FixGroup? = null
        internal set

    fun isListedIn(which: FixGroup) = group == which || alsoInGroup == which

    /**
     * While true, it's not shown in the settings or logs, and is always as [enabledByDefault], whatever was saved:
     * there's no switch to change it back with.
     */
    open val secret: Boolean get() = false

    /** Whether the fix is on until the user toggles it (only an explicit toggle is saved): Essential only. */
    open val enabledByDefault: Boolean get() = category == Category.ESSENTIAL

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

    /**
     * Plugins that can't run with this fix but do something else, so they aren't replaced (New themes and the
     * Themer plugin): the fix stays off while one is enabled, whatever its switch says, and only turning it on from
     * its switch disables them (after a confirmation). Enabling one later stops the fix again.
     */
    open val conflictsWith: List<String> get() = emptyList()

    /** Every standalone plugin this fix replaces. */
    val replaces: List<String> get() = listOf(id) + alsoReplaces

    /**
     * The plugins shown as replaced in the fix's description ("Replaces X"): [alsoReplaces], and [id] when it's a
     * real plugin's name ([PLUGIN_IDS]). A brand-new fix's id is only its setting's key, so it isn't shown.
     */
    val replacedPlugins: List<String> get() = (if (id in PLUGIN_IDS) listOf(id) else emptyList()) + alsoReplaces

    companion object {
        /**
         * Fix ids that are the names of real standalone plugins, from this repo's history, Fixes' changelog and
         * CLAUDE.md. Add a new fix's id here when it replaces a plugin of the same name.
         */
        val PLUGIN_IDS = setOf(
            "1ClickDelete", "Scout", "NoBurnIn", "Caffeinate", "Clump", "AccountSwitcher", "AudioPlayer", "BetterSilentTyping", "Bio300", "CloseDMs",
            "ComponentsV2", "ConnectionInfo", "CopyUrlInsteadOfShare", "ProfileInHeader", "ImageToClipboard", "CopyWithMarkdown", "DMPins", "DaveVoice",
            "Devices", "BlockCalls", "CopyUserInfo", "HideModActions", "TotalCallTime", "CleanChannels",
            "FavoriteChannels", "FixEditUpdates", "FixEmotes", "FontScaleFix", "ForumTagFix", "ForwardMessages",
            "FriendFix", "FullBio", "GameMentions", "GifDownloadFix", "HideBlockedMessages", "HideCallButtons",
            "ImageDescriptions", "InstantMessages", "KeepChannelScroll", "Logcat", "MarkdownFix", "MessageBookmarks",
            "MessageApps", "MessageLinkFix", "MessageReminders", "MessageWidthFix", "NativeFriendNicknames", "NewEmojis",
            "NewLinks", "NoCopyEmbeds", "NoLinkify", "Notifications", "ProfileIdentity", "QRCodeLogin", "ReportForm",
            "ReportRaid", "SearchHistoryFix", "ServerDiscovery", "ServerNicknameFix", "ServerSettingsFix",
            "ServerSheetFix", "SettingsFix", "StickerPaste", "SuperReactions", "SwipeToReplyAndEdit", "TapTap", "Time",
            "ValidUser", "VoiceChannelMenu", "VoiceMessages", "ReverseImageSearch", "ReadAll", "RecentProfilePictures",
            "PluginDownloaderEverywhere", "SquareServers", "ViewRaw", "ProfileEffects", "BetterStatusIndicators",
            "ViewProfileImages", "UserDetails", "ProfileBoard", "Frecents", "NewThemes", "NewMemberBadge",
            "Onboarding", "CloneChannels", "UncappedTimestamps", "AutoShowSpoilers", "AlwaysAnimate", "NewIcons",
            "SearchPreview", "QuickDownload", "HideMessageChatActions", "EditMessagesLocally", "LetMeRead", "IRC",
            "CopyLinks", "NitroSpoof", "FakeStickers", "UserPFP", "UserBG", "FakeDecor", "Glance", "ReactionNotifier",
            "FixBluetoothAudioQuality", "FriendCodes", "QuickMessageActions", "PlayEmbeds", "SquareAvatars", "NoReactions",
            "ChannelTabs", "SearchScrollSaver", "ShowPerms",
        )
    }

    /** Switches shown on this fix's options page ([FixOptionsPage]), opened from the cog after its switch. */
    open val fixOptions: List<FixOption> get() = emptyList()

    /** Why [option] does nothing right now, or null. It's then shown off and greyed out, and keeps what was saved. */
    open fun blockedReason(option: FixOption): String? = null

    /**
     * Whether the fix is nothing but its [fixOptions], all off by default: the settings show a row that opens them
     * instead of a switch, and it's on while any of them is ([Fixes.setOnlyOption]).
     */
    open val onlyOptions: Boolean get() = false

    /** The values shown on an [onlyOptions] fix's rows, updated as its options change. Weak: the pages own them. */
    private val optionRows: MutableSet<TextView> = Collections.newSetFromMap(WeakHashMap())

    internal fun addOptionRow(value: TextView) {
        optionRows.add(value)
        showOptionCount(value)
    }

    internal fun refreshOptionRows() {
        for (value in ArrayList(optionRows)) showOptionCount(value)
    }

    private fun showOptionCount(value: TextView) {
        val active = plugin.isFixActive(this)
        val on = fixOptions.count { (active || it.sharedFix != null) && isOptionOn(it) }
        value.text = if (on == 0) "Off" else "$on of ${fixOptions.size} on"
    }

    /** This fix's switches in the settings, to follow a change made elsewhere. Weak: the pages own them. */
    private val switches: MutableSet<CheckedSetting> = Collections.newSetFromMap(WeakHashMap())

    /** While its switches are being set to what's saved, so that they don't count as tapped. */
    internal var syncingSwitches = false
        private set

    internal fun addSwitch(switch: CheckedSetting) {
        switches.add(switch)
    }

    internal fun refreshSwitches() {
        if (switches.isEmpty()) return
        val active = disabledReason == null && plugin.isFixActive(this)
        syncingSwitches = true
        try {
            for (switch in ArrayList(switches)) if (switch.isChecked != active) switch.isChecked = active
        } finally {
            syncingSwitches = false
        }
    }

    fun isOptionOn(option: FixOption): Boolean =
        if (option.sharedFix != null && !option.onlyValue) plugin.isSharedOptionOn(option) else settings.getBool(option.key, option.default)

    /** Pick-from-a-list options, shown on the options page after [fixOptions]. */
    open val fixChoices: List<FixChoice> get() = emptyList()

    /** Buttons shown last on the options page. */
    open val fixActions: List<FixAction> get() = emptyList()

    /** Whether the fix has an options page at all. */
    val hasOptionsPage: Boolean get() = fixOptions.isNotEmpty() || fixChoices.isNotEmpty() || fixActions.isNotEmpty()

    /** The page its cog opens right away: its only action, when that's a page and there are no other options. */
    internal val onlyPage: FixAction?
        get() = if (fixOptions.isEmpty() && fixChoices.isEmpty()) fixActions.singleOrNull()?.takeIf { it.isPage } else null

    fun choiceOf(choice: FixChoice): String = settings.getString(choice.key, choice.default)

    /**
     * Whether [value] may be picked for [choice] now. When it returns false nothing is saved, and the fix tells the
     * user why (or leads them to what has to come first) itself.
     */
    open fun canChoose(choice: FixChoice, value: String, context: Context): Boolean = true

    /** The open options page, to show values that changed elsewhere ([refreshOptionsPage]). */
    internal var optionsPage: java.lang.ref.WeakReference<FixOptionsPage>? = null

    /** Shows the current values of [fixChoices] and [fixActions] on the options page, if it's open. */
    fun refreshOptionsPage() {
        optionsPage?.get()?.refreshValues()
    }

    /** Called after one of [fixChoices] changed. Restarts the fix unless it applies the change itself. */
    open fun onChoiceChanged(choice: FixChoice) {
        plugin.restartFix(this)
    }

    /** Called after one of [fixOptions] changed. Restarts the fix unless it applies the change itself. */
    open fun onOptionChanged(option: FixOption) {
        plugin.restartFix(this)
    }

    /**
     * A view shown at the top of the fix's options page, like a preview of what its options change, or null for none.
     * [refreshOptionsPreview] is called on it after any of its options changed.
     */
    open fun optionsPreview(context: Context): android.view.View? = null

    open fun refreshOptionsPreview(preview: android.view.View) {}

    /**
     * Copies the settings of the standalone plugin this fix replaces ([id]'s own settings file) into the
     * Fixes settings. Runs once, before the fix first starts.
     */
    open fun importLegacySettings(legacy: SettingsAPI) {}
}

/**
 * One on/off option of a fix, stored in the Fixes settings under [key]. With [sharedFix] (a fix's id) it's that fix's
 * option of the same [key], shown in a second place: on while that fix and its option are, and changed with them. With
 * [onlyValue] too, changing it never turns that fix on or off.
 */
internal class FixOption(
    val key: String,
    val title: String,
    val description: String,
    val default: Boolean,
    val sharedFix: String? = null,
    val onlyValue: Boolean = false,
    /** Shown above it on the options page, when a new part of the options starts with it. */
    val header: String? = null,
)

/**
 * One pick-from-a-list option of a fix, stored in the Fixes settings under [key] as the picked entry's value.
 * [choices] are (label, value) pairs, in the order shown.
 */
internal class FixChoice(
    val key: String,
    val title: String,
    val description: String,
    val choices: List<Pair<String, String>>,
    val default: String,
    /** Like [FixOption.header]. */
    val header: String? = null,
) {
    fun labelOf(value: String): String = choices.firstOrNull { it.second == value }?.first ?: value
}

/** A button on a fix's options page, like "Clear cache". [run] gets the page's context; it reports back itself. */
internal class FixAction(
    val title: String,
    val description: String,
    /** The value shown on the button's row, if it has one. */
    val shows: (() -> String)? = null,
    /** Shown right under this one of the fix's options, instead of last on the page. */
    val under: FixOption? = null,
    /** Draws the row's picture (an emoji), shown before its arrow, if it has one. */
    val picture: ((com.facebook.drawee.view.SimpleDraweeView) -> Unit)? = null,
    /** Whether it opens a page of options, which the fix's cog can open directly ([Fix.onlyPage]). */
    val isPage: Boolean = false,
    val run: (android.content.Context) -> Unit,
)

/** Fixes listed together behind one row on their tab, on a page of their own. Search lists both. */
internal enum class FixGroup(
    val title: String,
    val description: String,
    /** Shown before the description, on the group's row and its page. */
    val warning: String? = null,
) {
    HIDE("Hide elements", "Hide buttons and other parts of the app you don't use."),
    MODERN(
        "Modern layout",
        "Gives parts of the app the look they have in newer Discord.",
        "This is experimental: some things may look wrong or change in later updates.",
    ),
    CARDS("Cards", "Puts settings, menus and other parts of the app on rounded cards. Some of these are in Modern layout too."),
    NITRO(
        "Fake Nitro",
        "Use emojis, stickers and profile colors that need Nitro, and see the avatars, banners and decorations people " +
            "set in community databases.",
    ),
    ;

    val explanation: String get() = if (warning == null) description else "⚠ $warning\n\n$description"
}
