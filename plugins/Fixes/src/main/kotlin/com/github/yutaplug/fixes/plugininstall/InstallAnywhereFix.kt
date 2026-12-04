package com.github.yutaplug.fixes.plugininstall

import android.content.Context
import com.aliucord.PluginManager
import com.aliucord.patcher.PreHook
import com.discord.models.member.GuildMember
import com.discord.models.message.Message
import com.github.yutaplug.fixes.Fix

/**
 * Aliucord offers to install plugins only from its own server's plugin channels (and from its plugin developers and
 * helpers in its support channels). This lifts that: plugin zips and links get Install anywhere, both in Aliucord's
 * message and link menus and on Plugin install buttons. Those buttons ask first for a plugin from elsewhere.
 */
internal class InstallAnywhereFix :
    Fix(
        "PluginDownloaderEverywhere",
        "Install plugins from anywhere",
        "Plugin zips and links can be installed from any server, channel or DM, not only the Aliucord server's " +
            "plugin channels: in the message menu, the link menu and with Plugin install buttons. Plugins from " +
            "outside those channels haven't been checked by anyone, so the buttons ask before installing them.",
    ) {
    override fun start(context: Context) {
        InstallSources.anywhere = true
        // Aliucord's core PluginDownloader decides with this whether a message's menus get its Install entries, and
        // whether its links' long-press menu does.
        try {
            val downloader = Class.forName(
                "com.aliucord.coreplugins.plugindownloader.PluginDownloader",
                false,
                PluginManager::class.java.classLoader,
            )
            val decide = downloader.getDeclaredMethod("shouldScanForPlugins", Message::class.java, GuildMember::class.java)
            patcher.patch(decide, PreHook { call -> call.result = true })
        } catch (e: Throwable) {
            logger.warn("Aliucord's plugin downloader changed; its menus stay limited to the plugin channels: $e")
        }
    }

    override fun stop(context: Context) {
        InstallSources.anywhere = false
    }
}
