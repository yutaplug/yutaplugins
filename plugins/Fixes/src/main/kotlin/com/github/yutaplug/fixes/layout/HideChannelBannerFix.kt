package com.github.yutaplug.fixes.layout

import android.content.Context
import com.aliucord.patcher.PreHook
import com.discord.models.guild.Guild
import com.discord.widgets.channels.list.WidgetChannelListModel
import com.discord.widgets.channels.list.WidgetChannelsList
import com.github.yutaplug.fixes.Fix
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/**
 * Hides a server's banner at the top of its channel list. Discord checks the selected server's banner in several
 * places there (the banner itself, the header's text and icon colors, the shade over it, its collapse callback), so
 * `WidgetChannelsList.configureUI` gets the model with a copy of the server that has no banner, and draws the list
 * the way it does for a server without one. The server in Discord's store isn't changed.
 */
internal class HideChannelBannerFix :
    Fix(
        "HideChannelBanner",
        "Hide server banners in the channel list",
        "Hides the server's banner at the top of its channel list.",
    ) {
    override val alsoReplaces get() = listOf("HideServerBanner")

    /** The last server copied and its copy: the model comes again on every list update, the server rarely changes. */
    private var lastServer: Guild? = null
    private var lastCopy: Guild? = null

    override fun start(context: Context) {
        patcher.patch(
            WidgetChannelsList::class.java.getDeclaredMethod("configureUI", WidgetChannelListModel::class.java),
            PreHook { call ->
                val model = call.args[0] as? WidgetChannelListModel ?: return@PreHook
                val server = model.selectedGuild ?: return@PreHook
                if (server.banner == null) return@PreHook
                try {
                    val plain = if (server === lastServer) lastCopy!! else withoutBanner(server)
                    lastServer = server
                    lastCopy = plain
                    call.args[0] = model.copy(
                        plain,
                        model.items,
                        model.isGuildSelected,
                        model.showPremiumGuildHint,
                        model.showEmptyState,
                        model.guildScheduledEvents,
                    )
                } catch (e: Throwable) {
                    logger.error("Couldn't hide the server banner", e)
                }
            },
        )
    }

    override fun stop(context: Context) {
        lastServer = null
        lastCopy = null
    }

    /** A field-by-field copy of [server] without its banner (Guild has dozens of fields, Aliucord's included). */
    private fun withoutBanner(server: Guild): Guild {
        val copy = ALLOCATE.invoke(UNSAFE, Guild::class.java) as Guild
        for (field in SERVER_FIELDS) field.set(copy, if (field.name == "banner") null else field.get(server))
        return copy
    }

    private companion object {
        val UNSAFE: Any by lazy {
            Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null)!!
        }
        val ALLOCATE: Method by lazy { Class.forName("sun.misc.Unsafe").getMethod("allocateInstance", Class::class.java) }
        val SERVER_FIELDS: List<Field> by lazy {
            Guild::class.java.declaredFields.filter { !Modifier.isStatic(it.modifiers) }.onEach { it.isAccessible = true }
        }
    }
}
