package com.github.yutaplug.fixes.rolecolors

import android.content.Context
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.restapi.RestAPIParams
import com.discord.utilities.colors.ColorPickerUtils
import com.discord.utilities.rest.RestAPI
import com.discord.widgets.servers.WidgetServerSettingsEditRole
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixAction
import com.github.yutaplug.fixes.FixChoice
import com.github.yutaplug.fixes.GsonFields
import com.github.yutaplug.fixes.channellist.ChannelListParts
import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.internal.bind.ReflectiveTypeAdapterFactory
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter
import java.util.Locale
import java.util.WeakHashMap
import b.k.a.a.f as ColorPicked

/**
 * Newer Discord's enhanced role colors (docs.discord.food, Role Colors): in a server that has them, a role's color can
 * be a gradient of two colors or Holographic. 126.21's role editor gets Style and Second color rows
 * ([RoleStyleRows]), and when it saves a role (its name, its first color, ...) the role's gradient goes with it, so
 * 126.21's one-color request can't turn it back into a solid color.
 *
 * Its local style draws every colored role of the servers picked in the settings as a gradient or Holographic, on this
 * phone only ([LocalRoleStyle], drawn by Profile effects).
 */
internal class EnhancedRoleColorsFix :
    Fix(
        "EnhancedRoleColors",
        "Enhanced role colors",
        "Give a role a gradient or Holographic color in Server Settings > Roles, like newer Discord, in servers that " +
            "can use them. Also shows roles in these styles in servers you pick, on your phone only.",
    ) {
    private val localStyle = FixChoice(
        "roleColorsLocalStyle",
        "Local style",
        "Shows every colored role in the servers you pick in this style, only on your phone: nobody else sees it, " +
            "and the roles don't change. Pick at least one server for it. Drawn by Profile effects, so that has to " +
            "be on too.",
        listOf("Off" to STYLE_OFF, "Gradient" to STYLE_GRADIENT, "Holographic" to STYLE_HOLOGRAPHIC),
        STYLE_OFF,
    )
    private val secondSource = FixChoice(
        "roleColorsLocalSecond",
        "Gradient's second color",
        "For the local Gradient: a lighter or darker shade of each role's own color, or one color you pick for " +
            "every role.",
        listOf("Automatic shade" to SECOND_SHADE, "Color I pick" to SECOND_PICKED),
        SECOND_SHADE,
    )

    override val fixChoices get() = listOf(localStyle, secondSource)

    override val fixActions
        get() = listOf(
            FixAction(
                "Servers",
                "The servers the local style is shown in.",
                { localServers().size.let { if (it == 1) "1 server" else "$it servers" } },
            ) { context -> Utils.openPageWithProxy(context, LocalServersPage(this)) },
            FixAction(
                "Second color",
                "The color you pick for the local Gradient, with \"Color I pick\".",
                { String.format(Locale.ROOT, "#%06X", pickedColor()) },
            ) { context -> pickColor(context) },
        )

    /** Role edit request bodies of 126.21's own, with the `colors` to send along (JSON). The values hold no keys. */
    private val outgoing = WeakHashMap<Any, String>()
    private val gson = Gson()
    private var requestJson: GsonFields? = null

    override fun start(context: Context) {
        applyLocal()

        // 126.21's role edits send `color` only: the request body learns `colors` (written only when set below).
        val json = GsonFields(logger, { names -> names.containsAll(REQUEST_NAMES) && "managed" !in names }) { fields ->
            fields["colors"] = ColorsField()
        }
        json.start(patcher)
        requestJson = json

        // Every role edit of 126.21's: keep the role's gradient (or Holographic) with the new first color.
        patcher.patch(
            RestAPI::class.java.getDeclaredMethod(
                "updateRole",
                java.lang.Long.TYPE,
                java.lang.Long.TYPE,
                RestAPIParams.Role::class.java,
            ),
            PreHook { call ->
                val body = call.args[2] as? RestAPIParams.Role ?: return@PreHook
                val color = body.color ?: return@PreHook
                val guildId = call.args[0] as Long
                val roleId = call.args[1] as Long
                val known = ServerRoles.colorsOf(guildId, roleId) ?: return@PreHook
                val send = when {
                    known.style == RoleColors.Style.SOLID -> return@PreHook
                    // Reset: no color at all, gradient included.
                    color == 0 -> RoleColors(0, null, null)
                    known.style == RoleColors.Style.HOLOGRAPHIC -> known
                    else -> RoleColors(color, known.secondary, null)
                }
                synchronized(outgoing) { outgoing[body] = send.toJson().toString() }
                ServerRoles.remember(guildId, roleId, send)
            },
        )

        // The role editor: Style and Second color rows, updated with each of its updates.
        patcher.patch(
            WidgetServerSettingsEditRole::class.java.getDeclaredMethod(
                "configureUI",
                WidgetServerSettingsEditRole.Model::class.java,
            ),
            Hook { call ->
                val model = call.args[0] as? WidgetServerSettingsEditRole.Model ?: return@Hook
                if (model.role == null) return@Hook
                val root = (call.thisObject as WidgetServerSettingsEditRole).view ?: return@Hook
                try {
                    RoleStyleRows.of(root, logger)?.update(model)
                } catch (e: Throwable) {
                    logger.error("Couldn't add the role style rows", e)
                }
            },
        )
    }

    override fun stop(context: Context) {
        LocalRoleStyle.off()
        requestJson?.stop()
        requestJson = null
        synchronized(outgoing) { outgoing.clear() }
        ServerRoles.clear()
    }

    override fun canChoose(choice: FixChoice, value: String, context: Context): Boolean {
        if (choice !== localStyle || value == STYLE_OFF || localServers().isNotEmpty()) return true
        // A style needs a server: pick them first, and the style is turned on once the page closes with one picked.
        Utils.showToast("Pick the servers for the local style first")
        Utils.openPageWithProxy(context, LocalServersPage(this, styleOf(value)))
        return false
    }

    override fun onChoiceChanged(choice: FixChoice) {
        applyLocal()
    }

    // region local style

    fun localStyle(): RoleColors.Style = styleOf(choiceOf(localStyle))

    fun localServers(): Set<Long> {
        val saved = settings.getString(SERVERS_KEY, "")
        if (saved.isEmpty()) return emptySet()
        val servers = LinkedHashSet<Long>()
        for (part in saved.split(',')) part.toLongOrNull()?.let { servers.add(it) }
        return servers
    }

    fun saveLocalServers(servers: Set<Long>) {
        settings.setString(SERVERS_KEY, servers.joinToString(","))
        if (started) applyLocal()
    }

    fun saveLocalStyle(style: RoleColors.Style) {
        settings.setString(
            localStyle.key,
            when (style) {
                RoleColors.Style.SOLID -> STYLE_OFF
                RoleColors.Style.GRADIENT -> STYLE_GRADIENT
                RoleColors.Style.HOLOGRAPHIC -> STYLE_HOLOGRAPHIC
            },
        )
        if (started) applyLocal()
    }

    private fun pickedColor(): Int = settings.getInt(COLOR_KEY, DEFAULT_SECOND) and 0xFFFFFF

    private fun applyLocal() {
        val second = if (choiceOf(secondSource) == SECOND_PICKED) pickedColor() else null
        LocalRoleStyle.set(localStyle(), localServers(), second)
    }

    /** Discord's own color picker, as for role colors. */
    private fun pickColor(context: Context) {
        val activity = ChannelListParts.activityOf(context) ?: return
        val title = Utils.getResId("role_color", "string")
        val picker = ColorPickerUtils.INSTANCE.buildColorPickerDialog(activity, title, pickedColor() or OPAQUE)
        picker.k = object : ColorPicked {
            override fun onColorSelected(dialogId: Int, color: Int) = saveColor(color and 0xFFFFFF)

            override fun onColorReset(dialogId: Int) = saveColor(DEFAULT_SECOND)

            override fun onDialogDismissed(dialogId: Int) {}
        }
        picker.show(activity.supportFragmentManager, "FixesLocalRoleColor")
    }

    private fun saveColor(color: Int) {
        settings.setInt(COLOR_KEY, color)
        if (started) applyLocal()
        refreshOptionsPage()
    }

    // endregion

    /** `colors` on 126.21's role edit request: written only for the requests [outgoing] has colors for. */
    private inner class ColorsField : ReflectiveTypeAdapterFactory.a("colors", true, false) {
        // Never called: Gson skips fields that aren't read (the constructor's false).
        override fun a(reader: JsonReader, value: Any) {}

        override fun b(writer: JsonWriter, value: Any) {
            val colors = synchronized(outgoing) { outgoing[value] } ?: return
            gson.n(gson.f(colors, JsonElement::class.java), writer)
        }

        override fun c(value: Any) = synchronized(outgoing) { outgoing.containsKey(value) }
    }

    private fun styleOf(value: String) = when (value) {
        STYLE_GRADIENT -> RoleColors.Style.GRADIENT
        STYLE_HOLOGRAPHIC -> RoleColors.Style.HOLOGRAPHIC
        else -> RoleColors.Style.SOLID
    }

    companion object {
        private const val STYLE_OFF = "off"
        private const val STYLE_GRADIENT = "gradient"
        private const val STYLE_HOLOGRAPHIC = "holographic"
        private const val SECOND_SHADE = "shade"
        private const val SECOND_PICKED = "picked"
        private const val SERVERS_KEY = "roleColorsLocalServers"
        private const val COLOR_KEY = "roleColorsLocalColor"

        /** Discord's blurple, the picked color until one is picked. */
        private const val DEFAULT_SECOND = 0x5865F2
        private const val OPAQUE = -0x1000000

        /** The JSON names of 126.21's role edit request (RestAPIParams.Role); the role itself also has `managed`. */
        private val REQUEST_NAMES = setOf("color", "hoist", "mentionable", "permissions", "position")
    }
}
