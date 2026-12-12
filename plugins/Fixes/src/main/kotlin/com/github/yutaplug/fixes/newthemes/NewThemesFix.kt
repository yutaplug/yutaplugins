package com.github.yutaplug.fixes.newthemes

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.util.Base64
import android.view.View
import android.view.ViewGroup
import androidx.lifecycle.Lifecycle
import com.aliucord.Utils
import com.aliucord.api.GatewayAPI
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.aliucord.utils.SerializedName
import com.discord.api.premium.PremiumTier
import com.discord.app.AppActivity
import com.discord.app.AppBottomSheet
import com.discord.models.domain.ModelPayload
import com.discord.models.domain.ModelUserSettings
import com.discord.models.domain.auth.ModelLoginResult
import com.discord.models.user.MeUser
import com.discord.stores.StoreStream
import com.discord.stores.StoreUserSettingsSystem
import com.discord.widgets.home.WidgetHome
import com.discord.widgets.settings.WidgetSettingsAppearance
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.OpenActivities
import com.github.yutaplug.fixes.PreloadedSettings
import com.github.yutaplug.fixes.ProtoMessage

/**
 * Newer Discord's themes: Light, Ash, Dark and Onyx, and the Nitro themes (gradients), picked on Discord's Appearance
 * page. The base theme is saved to the account like newer Discord does (`appearance.theme` of the settings protobuf);
 * a Nitro theme too (`client_theme_settings.background_gradient_preset_id`) with Nitro, and only on this device
 * without it. Both follow 126.21's own "Sync across clients" switch.
 *
 * 126.21 only knows "light", "dark" and its black "pureEvil", and restarts every screen whose theme name differs from
 * the saved one, so it's always given "light" or "dark" ([BaseTheme.legacy]); the real choice is kept here, and the
 * account's newer names arriving in its settings are turned into those as they come in. The colors come from
 * [LookLoader] (Android 11 and later).
 */
internal class NewThemesFix :
    Fix(
        "NewThemes",
        "New themes",
        "Newer Discord's themes on the Appearance page: Light, Ash, Dark and Onyx, and the Nitro themes with their " +
            "gradients. Synced with your account (Nitro themes only with Nitro; without it they stay on this device). " +
            "The app's colors change on Android 11 and later.",
    ) {
    private var loader: LookLoader? = null

    @Volatile private var running = false

    override fun start(context: Context) {
        running = true
        active = this
        if (Build.VERSION.SDK_INT >= 30) {
            loader = LookLoader(logger).also {
                try {
                    it.use(Utils.appContext, look())
                    it.attach(Utils.appContext.resources)
                } catch (e: Throwable) {
                    logger.error("Couldn't load the theme's colors", e)
                }
            }
        }

        if (loader != null) {
            // Each screen, right after Discord gives it its theme and before its views are made: the loader on its
            // resources, the look's style on its theme, and a Nitro theme's gradient behind. Android's callback rather
            // than a hook on onCreate: Aliucord starts plugins while the first screen's onCreate is running, and a hook
            // added then misses that screen, which kept 126.21's colors.
            (Utils.appContext.applicationContext as Application).registerActivityLifecycleCallbacks(screenWatch)
            dressOpenScreens()

            // A sheet floats over the screen, so its own panel colors need the gradient under them too.
            patcher.patch(
                AppBottomSheet::class.java.getDeclaredMethod("onResume"),
                Hook {
                    val look = look()
                    val nitro = look.nitro ?: return@Hook
                    val sheet = (it.thisObject as AppBottomSheet).dialog?.findViewById<View>(sheetId) ?: return@Hook
                    if (sheet.background is NitroBackdrop) return@Hook
                    sheet.background = NitroBackdrop(nitro, look.backdropLayer())
                    // Material's sheet tints its background with a solid color, which would cover the gradient.
                    sheet.backgroundTintList = null
                },
            )

            // The home screen's frame and its side panels are painted in the server list's color under the chat,
            // channel list and member list. Solid colors hide that, but see-through layers add up: the chat came out
            // far darker than the backdrop. With a Nitro theme the frames show the backdrop instead (the server list
            // keeps its own background), once per home screen.
            patcher.patch(
                WidgetHome::class.java.getDeclaredMethod("onViewBound", View::class.java),
                Hook {
                    if (look().nitro == null) return@Hook
                    val root = it.args[0] as View
                    for (id in homeFrames) if (id != 0) root.findViewById<View>(id)?.background = null
                },
            )
        }

        patchIncomingThemes()
        patchAppearancePage()

        // Discord keeps its theme until the user picks another: bring it in line with the one picked here (its own
        // black theme for Onyx, light or dark otherwise).
        Utils.mainThread.post { if (running) refresh() }

        listenForChanges()
        Utils.threadPool.execute { loadFromAccount() }
    }

    override fun stop(context: Context) {
        running = false
        active = null
        loader?.let {
            (Utils.appContext.applicationContext as Application).unregisterActivityLifecycleCallbacks(screenWatch)
            try {
                it.clear(Utils.appContext)
                it.detach(Utils.appContext.resources)
            } catch (e: Throwable) {
                logger.error("Couldn't take the theme's colors away", e)
            }
        }
        loader = null
        restartScreens()
    }

    // region the look

    /** The theme in use: the Nitro theme if one is picked, else the base theme. */
    private fun look(): Look {
        val base = savedBase()
        return Look(base, NitroTheme.byId(settings.getInt(NITRO_KEY, -1)))
    }

    private fun savedBase(): BaseTheme {
        val saved = settings.getString(BASE_KEY, "")
        for (theme in BaseTheme.values()) if (theme.name == saved) return theme
        // Not picked here yet: what Discord has, so turning the fix on changes nothing (its black theme is Onyx).
        return BaseTheme.fromSetting(StoreStream.getUserSettingsSystem().theme)
    }

    private fun dressScreen(activity: Activity) {
        val loader = loader ?: return
        try {
            val look = look()
            loader.use(Utils.appContext, look)
            loader.attach(activity.resources)
            if (loader.styleId != 0) activity.theme.applyStyle(loader.styleId, true)
            look.nitro?.let { activity.window?.setBackgroundDrawable(NitroBackdrop(it, look.backdropLayer())) }
        } catch (e: Throwable) {
            logger.error("Couldn't theme ${activity.javaClass.simpleName}", e)
        }
    }

    private val screenWatch = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityPostCreated(activity: Activity, savedInstanceState: Bundle?) {
            if (activity is AppActivity) dressScreen(activity)
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
        override fun onActivityStarted(activity: Activity) {}
        override fun onActivityResumed(activity: Activity) {}
        override fun onActivityPaused(activity: Activity) {}
        override fun onActivityStopped(activity: Activity) {}
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
        override fun onActivityDestroyed(activity: Activity) {}
    }

    /**
     * The screens open when the fix starts. One still in its onCreate (the first screen, at app start) gets the
     * callback; one past it is themed now, and restarted if its views were already made with the old colors.
     */
    private fun dressOpenScreens() {
        val open = ArrayList<Activity>()
        OpenActivities.front()?.let { open.add(it) }
        for (screen in OpenActivities.inBackground()) if (!open.contains(screen)) open.add(screen)
        try {
            Utils.appActivity?.let { if (!open.contains(it)) open.add(it) }
        } catch (_: Throwable) {
        }
        for (screen in open) {
            if (screen !is AppActivity || screen.isFinishing || screen.isDestroyed) continue
            if (screen.lifecycle.currentState == Lifecycle.State.INITIALIZED) continue
            dressScreen(screen)
            val content = screen.findViewById<ViewGroup>(android.R.id.content)
            if (content != null && content.childCount > 0) screen.recreate()
        }
    }

    /**
     * Brings the app to the current look: the colors, then Discord's own light or dark theme. When that changes,
     * Discord restarts its screens itself; otherwise new colors need the screens restarted here.
     */
    private fun refresh() {
        val look = look()
        val legacy = when {
            look.nitro != null -> if (look.dark) ModelUserSettings.THEME_DARK else ModelUserSettings.THEME_LIGHT
            else -> look.base.legacy
        }
        val colorsChanged = loader?.let { it.key != look.key } ?: false
        try {
            loader?.use(Utils.appContext, look)
        } catch (e: Throwable) {
            logger.error("Couldn't load the theme's colors", e)
        }
        if (StoreStream.getUserSettingsSystem().theme != legacy) {
            storeDiscordTheme(legacy)
        } else if (colorsChanged) {
            restartScreens()
        }
    }

    /**
     * Gives Discord its theme name, without syncing (that's done here, with the real choice). Discord turns "dark"
     * back into its black "pureEvil" while that's the saved one, so it's set aside first, unpublished.
     */
    private fun storeDiscordTheme(name: String) {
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

    private fun restartScreens() {
        Utils.mainThread.post {
            val screens = ArrayList<Activity>()
            OpenActivities.front()?.let { screens.add(it) }
            for (screen in OpenActivities.inBackground()) if (!screens.contains(screen)) screens.add(screen)
            for (screen in screens) if (screen is AppActivity && !screen.isFinishing) screen.recreate()
        }
    }

    // endregion

    // region picking

    private fun patchAppearancePage() {
        patcher.patch(
            WidgetSettingsAppearance::class.java.getDeclaredMethod("onViewBound", View::class.java),
            Hook {
                val page = it.thisObject as WidgetSettingsAppearance
                val root = it.args[0] as View
                try {
                    addPicker(page, root)
                } catch (e: Throwable) {
                    logger.error("Couldn't add the themes to Appearance", e)
                }
            },
        )
    }

    /** Puts [ThemePicker] where Discord's Light, Dark and black theme rows were, and takes those away. */
    private fun addPicker(page: WidgetSettingsAppearance, root: View) {
        val light = root.findViewById<View>(Utils.getResId("settings_appearance_theme_light_radio", "id")) ?: return
        val parent = light.parent as? ViewGroup ?: return
        val look = look()
        val picker = ThemePicker(root.context, if (look.nitro == null) look.base else null, look.nitro, loader != null) { base, nitro ->
            pick(base, nitro, page)
        }.build()
        parent.addView(picker, parent.indexOfChild(light))
        for (name in OLD_ROWS) root.findViewById<View>(Utils.getResId(name, "id"))?.let { parent.removeView(it) }
    }

    private fun pick(base: BaseTheme?, nitro: NitroTheme?, page: WidgetSettingsAppearance) {
        val before = look().key
        if (nitro != null) {
            settings.setInt(NITRO_KEY, nitro.id)
        } else if (base != null) {
            settings.setInt(NITRO_KEY, -1)
            settings.setString(BASE_KEY, base.name)
        }
        val look = look()
        if (look.key == before) return
        refresh()
        page.context?.let { Utils.showToast(it.getString(Utils.getResId("theme_updated", "string"))) }

        if (!StoreStream.getUserSettingsSystem().getIsThemeSyncEnabled()) return
        val nitroSync = hasNitro()
        // Without Nitro a Nitro theme is this device's only, and the account's theme stays as it was.
        if (nitro != null && !nitroSync) return
        Utils.threadPool.execute {
            try {
                PreloadedSettings.update { appearanceWith(it, look, nitroSync) }
            } catch (e: Throwable) {
                logger.warn("Couldn't save the theme to your account", e)
                Utils.mainThread.post { Utils.showToast("Couldn't save the theme to your account: ${e.message}", true) }
            }
        }
    }

    /** The appearance section with [look] in it, and everything else in it kept. */
    private fun appearanceWith(settings: ProtoMessage, look: Look, nitroSync: Boolean): ByteArray {
        val appearance = settings.child(APPEARANCE) ?: ProtoMessage.EMPTY
        val base = look.nitro?.let { if (it.dark) BaseTheme.ASH else BaseTheme.LIGHT } ?: look.base
        var updated = appearance.replacing(THEME, ProtoMessage.varint(THEME, base.proto.toLong()))
        if (nitroSync) {
            val client = appearance.child(CLIENT_THEME) ?: ProtoMessage.EMPTY
            val preset = look.nitro?.let { ProtoMessage.nested(PRESET, ProtoMessage.varint(1, it.id.toLong())) } ?: ByteArray(0)
            updated = updated.replacing(CLIENT_THEME, ProtoMessage.nested(CLIENT_THEME, client.replacing(PRESET, preset).toBytes()))
        }
        return ProtoMessage.nested(APPEARANCE, updated.toBytes())
    }

    // endregion

    // region from the account

    /**
     * The account's legacy settings (in the gateway's READY, its updates, and the login answer) carry the theme by
     * name, newer ones included: they're noted here and Discord is handed "light" or "dark" instead.
     */
    private fun patchIncomingThemes() {
        val system = StoreUserSettingsSystem::class.java
        patcher.patch(
            system.getDeclaredMethod("handleUserSettingsUpdate", ModelUserSettings::class.java),
            PreHook { incoming(it.args[0], "theme") },
        )
        patcher.patch(
            system.getDeclaredMethod("handleConnectionOpen", ModelPayload::class.java),
            PreHook { incoming((it.args[0] as ModelPayload).userSettings, "theme") },
        )
        patcher.patch(
            system.getDeclaredMethod("handleLoginResult", ModelLoginResult::class.java),
            PreHook { incoming((it.args[0] as ModelLoginResult).userSettings, "theme") },
        )
    }

    private fun incoming(model: Any?, field: String) {
        if (model == null || !running) return
        try {
            val holder = model.javaClass.getDeclaredField(field).apply { isAccessible = true }
            val name = holder.get(model) as? String ?: return
            if (!StoreStream.getUserSettingsSystem().getIsThemeSyncEnabled()) return
            // Aliucord turns newer Discord's "darker" and "midnight" into "dark" as these settings are read, so they
            // only tell light from dark: a dark one keeps the dark theme picked here (the account's exact one comes
            // with its newer settings, [loadFromAccount]).
            val saved = savedBase()
            val base = when (name) {
                ModelUserSettings.THEME_LIGHT -> BaseTheme.LIGHT
                "darker", "midnight" -> BaseTheme.fromSetting(name)
                else -> if (saved.dark) saved else BaseTheme.ASH
            }
            holder.set(model, base.legacy)
            accountChanged(base, null, false)
        } catch (e: Throwable) {
            logger.error("Couldn't read the theme from your settings", e)
        }
    }

    /**
     * The account's theme changed (or was read): [base], and with [hasPreset] its Nitro theme [nitro] (only taken
     * with Nitro: without it, the one picked on this device stays).
     */
    private fun accountChanged(base: BaseTheme, nitro: NitroTheme?, hasPreset: Boolean) {
        val before = look().key
        settings.setString(BASE_KEY, base.name)
        if (hasPreset && hasNitro()) settings.setInt(NITRO_KEY, nitro?.id ?: -1)
        if (look().key != before) Utils.mainThread.post { if (running) refresh() }
    }

    /**
     * Reads the account's theme once at start, trying again a few times: at startup this can run before Discord has
     * logged in (no user yet, or the request refused).
     */
    private fun loadFromAccount() {
        var attempt = 0
        while (running && attempt < LOAD_TRIES) {
            try {
                if (StoreStream.getUsers().me != null) {
                    if (StoreStream.getUserSettingsSystem().getIsThemeSyncEnabled()) {
                        fromAppearance(PreloadedSettings.get().child(APPEARANCE))
                    }
                    return
                }
            } catch (e: Throwable) {
                if (attempt == LOAD_TRIES - 1) logger.warn("Couldn't read the theme from your account: ${e.message}")
            }
            attempt++
            try {
                Thread.sleep(attempt * 3_000L)
            } catch (_: InterruptedException) {
                return
            }
        }
    }

    private fun fromAppearance(appearance: ProtoMessage?) {
        val section = appearance ?: ProtoMessage.EMPTY
        val preset = section.child(CLIENT_THEME)?.child(PRESET)
        val nitro = preset?.let { NitroTheme.byId((it.number(1) ?: 0L).toInt()) }
        accountChanged(BaseTheme.fromProto(section.number(THEME) ?: 0L), nitro, true)
    }

    private fun listenForChanges() {
        if (listening) return
        listening = true
        GatewayAPI.onEvent("USER_SETTINGS_PROTO_UPDATE", SettingsUpdate::class.java) { update ->
            val fix = active ?: return@onEvent
            val payload = update.settings ?: return@onEvent
            if (payload.type != PRELOADED || payload.proto == null) return@onEvent
            if (!StoreStream.getUserSettingsSystem().getIsThemeSyncEnabled()) return@onEvent
            try {
                // A partial update only has the sections that changed.
                val appearance = ProtoMessage.read(Base64.decode(payload.proto, Base64.DEFAULT)).child(APPEARANCE)
                if (appearance != null || !update.partial) fix.fromAppearance(appearance)
            } catch (e: Throwable) {
                fix.logger.warn("Couldn't read a settings update: $e")
            }
        }
    }

    /** Full Nitro (client themes aren't in Basic). Read from the field: plugins that fake Nitro patch its getter. */
    private fun hasNitro(): Boolean = try {
        tierField.get(StoreStream.getUsers().me) == PremiumTier.TIER_2
    } catch (_: Throwable) {
        false
    }

    // endregion

    private class Payload(
        @SerializedName("type") val type: Int = 0,
        @SerializedName("proto") val proto: String? = null,
    )

    private class SettingsUpdate(
        @SerializedName("settings") val settings: Payload? = null,
        @SerializedName("partial") val partial: Boolean = false,
    )

    private companion object {
        const val BASE_KEY = "newThemesBase"
        const val NITRO_KEY = "newThemesNitro"
        const val APPEARANCE = 13
        const val THEME = 1
        const val CLIENT_THEME = 3
        const val PRESET = 2
        const val PRELOADED = 1
        const val LOAD_TRIES = 4
        val OLD_ROWS = listOf(
            "settings_appearance_theme_light_radio",
            "settings_appearance_theme_dark_radio",
            "settings_appearance_theme_pure_evil_switch",
        )

        /** Gateway listeners can't be removed: one is added, and it hands updates to the fix while it runs. */
        var listening = false

        @Volatile var active: NewThemesFix? = null

        val sheetId by lazy { Utils.getResId("design_bottom_sheet", "id") }

        /** The home screen's frame and its left and right panels ([WidgetHome]'s layout). */
        val homeFrames by lazy {
            intArrayOf(
                Utils.getResId("widget_home_container", "id"),
                Utils.getResId("panel_left", "id"),
                Utils.getResId("panel_right", "id"),
            )
        }
        val tierField by lazy { MeUser::class.java.getDeclaredField("premiumTier").apply { isAccessible = true } }
    }
}
