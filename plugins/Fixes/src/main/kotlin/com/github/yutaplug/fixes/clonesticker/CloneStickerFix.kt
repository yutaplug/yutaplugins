package com.github.yutaplug.fixes.clonesticker

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import com.aliucord.Http
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.api.guild.GuildFeature
import com.discord.api.sticker.Sticker
import com.discord.api.sticker.StickerFormatType
import com.discord.models.guild.Guild
import com.discord.stores.StoreGuildStickers
import com.discord.stores.StoreStream
import com.discord.widgets.stickers.GuildStickerSheetViewModel
import com.discord.widgets.stickers.WidgetGuildStickerSheet
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.clonechannel.ServerRows
import com.github.yutaplug.fixes.newserversettings.ExpressionRights
import com.github.yutaplug.fixes.newserversettings.stickers.ServerSticker
import com.github.yutaplug.fixes.newserversettings.stickers.StickerEditPage
import com.github.yutaplug.fixes.newserversettings.stickers.StickerFile
import com.github.yutaplug.fixes.newserversettings.stickers.StickerRules
import com.github.yutaplug.fixes.serverlinks.ServerPages
import com.github.yutaplug.fixes.updater.UpdaterUi
import java.io.ByteArrayOutputStream
import java.util.regex.Pattern

/**
 * Buttons in the sheet of a server's sticker. Cloning opens the Stickers page's own screen for a new sticker, filled in
 * with this one, so what Discord says about it is shown there.
 */
internal class CloneStickerFix :
    Fix(
        "CloneStickers",
        "Clone stickers",
        "Tap a server's sticker in a message to add it to another server where you can create stickers, save its picture " +
            "or copy its link. You can change its name, emoji and description before it's added.",
    ) {
    override val alsoReplaces get() = listOf("ShittyDownloadStickers")

    private val boxId = View.generateViewId()

    /** Whether a sticker's picture is loading, so a second tap doesn't open a second page. */
    private var loading = false

    /** Kept up to date by Discord, unlike the stickers in its [Guild]s. */
    private val serverStickers by lazy {
        val stores = StoreStream::class.java.getField("Companion").get(null)!!
        stores.javaClass.getMethod("getGuildStickers").invoke(stores) as StoreGuildStickers
    }

    override fun start(context: Context) {
        patcher.patch(
            WidgetGuildStickerSheet::class.java
                .getDeclaredMethod("configureUI", GuildStickerSheetViewModel.ViewState.Loaded::class.java),
            Hook { call ->
                val sticker = (call.args[0] as GuildStickerSheetViewModel.ViewState.Loaded).component1()
                try {
                    addButtons(call.thisObject as Fragment, sticker)
                } catch (e: Throwable) {
                    logger.error("Couldn't add the buttons to a sticker's sheet", e)
                }
            },
        )
    }

    override fun stop(context: Context) {}

    private fun addButtons(sheet: Fragment, sticker: Sticker) {
        // These are drawings without a picture, and Discord doesn't take them from people.
        if (sticker.a() == StickerFormatType.LOTTIE) return
        val root = sheet.view ?: return
        if (root.findViewById<View>(boxId) != null) return
        val above = root.findViewById<View>(Utils.getResId("guild_sticker_sheet_button_container", "id")) ?: return
        val column = above.parent as? LinearLayout ?: return
        val context = column.context
        val box = LinearLayout(context)
        box.id = boxId
        box.orientation = LinearLayout.VERTICAL
        box.addView(
            UpdaterUi.button(context, "Clone to Server", UpdaterUi.Kind.SECONDARY) {
                sheet.activity?.let { pickServer(it, sticker) }
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ThemeUi.dp(context, 40))
                .apply { bottomMargin = ThemeUi.dp(context, 8) },
        )
        val save = UpdaterUi.button(context, "Save", UpdaterUi.Kind.SECONDARY) { save(it.context.applicationContext, sticker) }
        val copy = UpdaterUi.button(context, "Copy Link", UpdaterUi.Kind.SECONDARY) {
            Utils.setClipboard("Sticker", linkOf(sticker))
            Utils.showToast("Copied to clipboard")
        }
        box.addView(UpdaterUi.buttonRow(context, listOf(save, copy)))
        val side = ThemeUi.dp(context, 16)
        val place = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        place.setMargins(side, 0, side, side)
        // Under the favorite button of Synced favorites and recents, whichever of the two comes first.
        val favorite = column.findViewById<View>(Utils.getResId("favorite_container", "id"))
        column.addView(box, column.indexOfChild(favorite ?: above) + 1, place)
    }

    // region cloning

    private class Target(val guild: Guild, val free: Int)

    /** The other servers where you can make stickers, by name. Full ones too, so nobody wonders where they are. */
    private fun targetsFor(sticker: Sticker): List<Target> {
        val targets = ArrayList<Target>()
        for (guild in StoreStream.getGuilds().guilds.values) {
            if (guild.id == sticker.g() || GuildFeature.HUB in guild.features) continue
            if (!ExpressionRights.of(guild.id).canCreate) continue
            val used = serverStickers.getStickersForGuild(guild.id).size
            targets.add(Target(guild, Math.max(0, StickerRules.slotsAt(guild.premiumTier) - used)))
        }
        targets.sortBy { it.guild.name.lowercase() }
        return targets
    }

    private fun pickServer(activity: FragmentActivity, sticker: Sticker) {
        val targets = targetsFor(sticker)
        if (targets.isEmpty()) {
            Utils.showToast("There's no other server where you can create stickers")
            return
        }
        val free = HashMap<Long, Int>()
        for (target in targets) free[target.guild.id] = target.free
        ServerRows.show(
            activity.supportFragmentManager,
            "Clone into",
            targets.map { it.guild },
            { if (free[it.id] == 0) "${it.name} (full)" else "${it.name} (${free[it.id]} free)" },
        ) { guild ->
            if (free[guild.id] == 0) {
                Utils.showToast("${guild.name} has no free sticker slots")
            } else {
                open(activity, sticker, guild.id)
            }
        }
    }

    private fun open(activity: FragmentActivity, sticker: Sticker, guildId: Long) {
        if (loading) return
        loading = true
        ServerPages.load(
            { StickerFile.of(download(linkOf(sticker))) },
            { file ->
                loading = false
                if (!activity.isFinishing) Utils.openPageWithProxy(activity, StickerEditPage(guildId, null, file, draftOf(sticker)) {})
            },
            { e ->
                loading = false
                logger.warn("Couldn't load a sticker to clone", e)
                Utils.showToast("Couldn't load the sticker: ${e.message}", true)
            },
        )
    }

    private fun draftOf(sticker: Sticker): ServerSticker {
        // A custom emoji's id: that emoji isn't in the other server.
        val tags = sticker.j() ?: ""
        val emoji = if (tags.toLongOrNull() != null) "" else tags
        return ServerSticker(0L, sticker.h() ?: "", sticker.f() ?: "", emoji, 0, true, null)
    }

    private fun download(link: String): ByteArray = Http.Request(link).use { request ->
        request.setRequestTimeout(30_000)
        request.execute().use { response ->
            if (!response.ok()) throw IllegalStateException("HTTP ${response.statusCode}")
            val bytes = ByteArrayOutputStream()
            response.pipe(bytes)
            bytes.toByteArray()
        }
    }

    // endregion

    /** The file as it was uploaded, so animated ones still move. Discord only has GIFs at its media address. */
    private fun linkOf(sticker: Sticker): String {
        val id = sticker.id
        return if (sticker.b() == GIF) "https://media.discordapp.net/stickers/$id.gif" else "https://cdn.discordapp.com/stickers/$id.png"
    }

    private fun save(context: Context, sticker: Sticker) {
        try {
            val stem = UNSAFE.matcher(sticker.h() ?: "").replaceAll("").trim()
            val name = (if (stem.isEmpty()) "sticker" else stem) + if (sticker.b() == GIF) GIF else ".png"
            val request = DownloadManager.Request(Uri.parse(linkOf(sticker)))
                .setTitle(name)
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
            (context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(request)
            Utils.showToast("Downloading to Downloads/$name")
        } catch (e: Throwable) {
            logger.error("Couldn't save a sticker", e)
            Utils.showToast("Couldn't save the sticker")
        }
    }

    private companion object {
        /** What Aliucord gives as the extension of GIF stickers, which 126.21 doesn't know. */
        const val GIF = ".gif"

        /** What a file's name can't have. */
        val UNSAFE: Pattern = Pattern.compile("[\\\\/:*?\"<>|%\\p{Cntrl}]")
    }
}
