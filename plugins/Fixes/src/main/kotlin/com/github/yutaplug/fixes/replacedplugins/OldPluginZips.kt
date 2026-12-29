package com.github.yutaplug.fixes.replacedplugins

import com.github.yutaplug.fixes.pluginbrowser.RepoCatalog
import java.util.Locale

/**
 * Where a plugin Fixes replaces can still be downloaded. This repo's own ones are gone from its `builds` branch since
 * Fixes took over from them, but their last zips are still in the branch's history; the others are in Aliucord's
 * plugin repository, unless they were taken down.
 */
internal object OldPluginZips {
    class Zip(val name: String, val url: String)

    /** The last commit of the `builds` branch that had each group of plugins. */
    private val lastBuilds = listOf(
        "a13a195c804853dc5e8a926b04fdd20c9214dd2e" to
            "FontScaleFix FriendRequestFix GifDownloadFix MarkdownFix MessageLinkFix RawGitHubUpdater SearchHistoryFix " +
            "ServerSheetFix SettingsFix",
        "59e73724170217a63794cc6e85c5914ad22f6f17" to
            "Bio300 ConnectionInfo GameMentions ImageDescriptions InstantMessages KeepChannelScroll NewLinks " +
            "Notifications ReportForm ReportRaid StickerPaste Time VoiceChannelMenu",
        "44390f5e502d668892882b0b218856ef8140078e" to "BlockCalls CopyUserInfo HideModActions SwipeToReplyAndEdit",
        "3c3c6219e266a55f4050cdad3a8e697b308cfcb2" to "ProfileIdentity ReadAll RecentProfilePictures",
        "2985dbf20348f2575b6eb26d060f59eea24892ee" to "MessageApps ServerDiscovery SuperReactions",
        "df235ecd79d6fc54ebf9888f96d009550c143148" to "PluginDownloaderEverywhere SquareServers",
        "ac3283374395c8347a417dd85c234ce1a7b59d0e" to "IRC QuickDownload",
        "9ca20c1213fb480eba4521ea537a7141dbc36deb" to "Devices VoiceMessages",
        "9bd0c1b469841b50b3eab2629e5bfce5b54d689d" to "ProfileBoard ProfileEffects",
        "23913b4a35f1c416a70246a32444dbbe826758d7" to "ComponentsV2 ForwardMessages",
        "5539a886795bebcbc000bc1aa4efff86e09f6599" to "NewDiscordBadges",
        "f29eb3fe29dc91c677416c5e7a80e26b19a9af5c" to "FakeDecor",
        "c827cfa9224c7afe28014ebcecfd779f241d91ef" to "GroupMedia",
        "05452c13af8c6589716ebdd25087eb19b715c377" to "Onboarding",
        "f93c210b42e95ddcb71c2f65d78a915462956c34" to "NewThemes",
        "68460864ae54b4f28dd5457093c3c6cdbc527bab" to "MessageReminders",
        "910693230615d0f8315cbdbcca1c467ba3768fcb" to "Logcat",
        "8d00e011561b80977649a9a2fb25ea10cf7d7ad3" to "HideCallButtons",
        "86862af84c935d25106f0530dd0082c12d85c273" to "PlayEmbeds",
    )

    /** The zip of the plugin called [name], or null when it isn't offered anywhere. Blocking; throws when offline. */
    fun find(name: String): Zip? {
        for ((commit, names) in lastBuilds) {
            val own = names.split(' ').firstOrNull { it.equals(name, ignoreCase = true) } ?: continue
            return Zip(own, "https://raw.githubusercontent.com/yutaplug/yutaplugins/$commit/$own.zip")
        }
        val wanted = name.lowercase(Locale.ROOT)
        val listed = (RepoCatalog.loaded ?: RepoCatalog.fetch()).firstOrNull { it.name.lowercase(Locale.ROOT) == wanted }
        return listed?.let { Zip(it.name, it.zipUrl) }
    }
}
