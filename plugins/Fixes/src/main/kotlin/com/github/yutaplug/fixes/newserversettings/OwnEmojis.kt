package com.github.yutaplug.fixes.newserversettings

import android.view.View
import com.aliucord.Http
import com.aliucord.Logger
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.aliucord.utils.GsonUtils
import com.aliucord.utils.GsonUtils.fromJson
import com.discord.models.domain.emoji.ModelEmojiGuild
import com.discord.restapi.RestAPIParams
import com.discord.stores.StoreEmojiGuild
import com.discord.stores.StoreStream
import com.discord.utilities.permissions.ManageGuildContext
import com.discord.utilities.rest.RestAPI
import com.discord.widgets.servers.WidgetServerSettingsEmojis
import com.discord.widgets.servers.WidgetServerSettingsEmojisEdit
import com.github.yutaplug.fixes.FixPatcher
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.serverlinks.ServerPages
import de.robv.android.xposed.XposedBridge
import org.json.JSONArray
import org.json.JSONObject
import rx.Observable
import java.util.concurrent.Callable

/**
 * Server settings and their Emoji page for people who only have Create Expressions ([ExpressionRights.onlyOwn]): 126.21
 * doesn't know that permission and keeps them out. Nothing changes for anyone else.
 */
internal class OwnEmojis(private val patcher: FixPatcher, private val logger: Logger) {
    /** Whether the open Emoji page is one of a server where only your own emojis can be changed. */
    @Volatile private var onlyOwn = false

    fun start() {
        letIn()
        lockOthers()
        patchRequests()
    }

    private fun letIn() {
        // What server settings show, and whether there's a way into them at all.
        val build = ManageGuildContext.Companion::class.java.declaredMethods.first { it.name == "from" }
        patcher.patch(
            build,
            Hook { call ->
                val rights = call.result as? ManageGuildContext ?: return@Hook
                if (rights.canManageEmojisAndStickers || !isOnlyOwn(call.args[2] as Long?)) return@Hook
                call.result = ManageGuildContext(
                    rights.canManageServer,
                    rights.canManageChannels,
                    rights.canManageRoles,
                    rights.canManageBans,
                    rights.canManageNicknames,
                    true,
                    rights.canViewAuditLogs,
                    rights.canManageEvents,
                    rights.isOwnerWithRequiredMFALevel,
                )
            },
        )

        // Whether the Emoji page closes itself.
        val any = Any::class.java
        patcher.patch(
            Class.forName("com.discord.widgets.servers.WidgetServerSettingsEmojis\$Model\$Companion\$canManageEmojisAndStickers\$1")
                .getDeclaredMethod("call", any, any, any),
            Hook { call ->
                val permission = call.result as? WidgetServerSettingsEmojis.Model.Permission ?: return@Hook
                onlyOwn = isOnlyOwn(call.args[0] as? Long)
                if (onlyOwn && !permission.canManage) call.result = WidgetServerSettingsEmojis.Model.Permission(true, permission.guild)
            },
        )
    }

    /** Other people's emojis can't be opened. */
    private fun lockOthers() {
        patcher.patch(
            WidgetServerSettingsEmojis.Adapter.EmojiItemViewHolder::class.java
                .getDeclaredMethod("onConfigure", Int::class.javaPrimitiveType, WidgetServerSettingsEmojis.Item::class.java),
            Hook { call ->
                val row = (call.thisObject as WidgetServerSettingsEmojis.Adapter.EmojiItemViewHolder).itemView
                val item = call.args[1] as? WidgetServerSettingsEmojis.Item.EmojiItem ?: return@Hook
                val locked = onlyOwn && item.user.id != StoreStream.getUsers().me.id
                row.findViewById<View>(ThemeUi.resourceId("server_settings_emojis_overflow", "id"))?.visibility =
                    if (locked) View.INVISIBLE else View.VISIBLE
                if (locked) row.setOnClickListener(null)
                row.isClickable = !locked
            },
        )
    }

    /**
     * Discord's server only goes by the new permission for apps that say they're new, and 126.21's own requests don't.
     */
    private fun patchRequests() {
        val api = RestAPI::class.java
        val long = java.lang.Long.TYPE
        replace(api.getDeclaredMethod("getGuildEmojis", long)) { args ->
            val all = ServerPages.objects(JSONArray(ServerPages.get("/guilds/${args[0]}/emojis") ?: "[]"))
            // Discord's page can't show one without who uploaded it.
            all.filter { it.optJSONObject("user") != null }.map { emojiOf(it.toString()) }
        }
        replace(api.getDeclaredMethod("postGuildEmoji", long, RestAPIParams.PostGuildEmoji::class.java)) { args ->
            val body = JSONObject().put("name", fieldOf(args[1], "name")).put("image", fieldOf(args[1], "image"))
            emojiOf(send("/guilds/${args[0]}/emojis", "POST", body))
        }
        replace(api.getDeclaredMethod("patchGuildEmoji", long, long, RestAPIParams.PatchGuildEmoji::class.java)) { args ->
            emojiOf(send("/guilds/${args[0]}/emojis/${args[1]}", "PATCH", JSONObject().put("name", fieldOf(args[2], "name"))))
        }
        replace(api.getDeclaredMethod("deleteGuildEmoji", long, long)) { args ->
            send("/guilds/${args[0]}/emojis/${args[1]}", "DELETE", null)
            null
        }

        // Those are short enough for ART to compile them into these, which would skip the hooks.
        val callers = listOf(
            StoreEmojiGuild::class.java to "fetchGuildEmoji",
            WidgetServerSettingsEmojis::class.java to "uploadEmoji",
            WidgetServerSettingsEmojisEdit::class.java to "handleSaveAlias",
            WidgetServerSettingsEmojisEdit::class.java to "deleteEmoji",
        )
        for ((owner, name) in callers) {
            val method = owner.declaredMethods.first { it.name == name }
            if (!XposedBridge.deoptimizeMethod(method)) logger.warn("Could not run $method interpreted")
        }
    }

    private fun replace(method: java.lang.reflect.Method, request: (Array<Any?>) -> Any?) {
        patcher.patch(
            method,
            PreHook { call ->
                val args = call.args
                if (ExpressionRights.of(args[0] as Long).onlyOwn) call.result = Observable.D(Callable { request(args) })
            },
        )
    }

    private fun send(path: String, method: String, body: JSONObject?): String =
        Http.Request.newDiscordRNRequest(path, method).use { request ->
            request.setRequestTimeout(30_000)
            val response = if (body == null) {
                request.execute()
            } else {
                request.setHeader("Content-Type", "application/json").executeWithBody(body.toString())
            }
            response.use {
                if (!it.ok()) throw IllegalStateException("Discord refused it (HTTP ${it.statusCode})")
                if (it.statusCode == 204) "" else it.text()
            }
        }

    private fun emojiOf(json: String) = GsonUtils.gsonRestApi.fromJson(json, ModelEmojiGuild::class.java)

    private fun fieldOf(params: Any?, name: String): Any? =
        params!!.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(params)

    private fun isOnlyOwn(permissions: Long?) = ExpressionRights(permissions, 0L).onlyOwn
}
