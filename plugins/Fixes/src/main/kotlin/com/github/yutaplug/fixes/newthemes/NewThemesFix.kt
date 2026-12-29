package com.github.yutaplug.fixes.newthemes

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Build
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Bundle
import android.util.AttributeSet
import android.util.Base64
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import com.aliucord.Utils
import com.aliucord.api.GatewayAPI
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.aliucord.utils.SerializedName
import com.discord.api.premium.PremiumTier
import com.discord.app.AppActivity
import com.discord.app.AppBottomSheet
import com.discord.app.AppDialog
import com.discord.app.AppFragment
import com.discord.models.domain.ModelPayload
import com.discord.models.domain.ModelUserSettings
import com.discord.models.domain.auth.ModelLoginResult
import com.discord.models.user.MeUser
import com.discord.stores.StoreStream
import com.discord.stores.StoreUserSettingsSystem
import com.discord.widgets.home.WidgetHome
import com.discord.widgets.user.search.WidgetGlobalSearchDialog
import com.discord.widgets.tabs.TabsHostBottomNavigationView
import com.discord.widgets.settings.WidgetSettingsAppearance
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.OpenActivities
import com.github.yutaplug.fixes.PreloadedSettings
import com.github.yutaplug.fixes.ProtoMessage
import com.github.yutaplug.fixes.RestartBar
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.channellist.ChannelListParts
import com.github.yutaplug.fixes.modernlayout.ThemeBackgrounds
import de.robv.android.xposed.XC_MethodHook
import java.lang.ref.WeakReference

/**
 * Newer Discord's themes: Light, Ash, Dark and Onyx, and the Nitro themes (gradients), picked on Discord's Appearance
 * page. The base theme is saved to the account like newer Discord does (`appearance.theme` of the settings protobuf);
 * a Nitro theme too (`client_theme_settings.background_gradient_preset_id`) with Nitro, and only on this device
 * without it. Both follow 126.21's own "Sync across clients" switch. The user's own gradient ([OwnGradient]) is one more
 * Nitro theme, saved to the account's `custom_user_theme_settings` the same way.
 *
 * 126.21 only knows "light", "dark" and its black "pureEvil", and restarts every screen whose theme name differs from
 * the saved one, so it's always given "light" or "dark" ([BaseTheme.legacy]); the real choice is kept here, and the
 * account's newer names arriving in its settings are turned into those as they come in. The colors come from a
 * [LookTable] ([LookLoader] on Android 11 and later, [LegacyLookTable] before, where a new look needs a restart).
 * With "Old dark theme" on ([classic]) there's no look: Discord is in its own dark theme, and nothing is recolored.
 */
internal class NewThemesFix :
    Fix(
        "NewThemes",
        "New themes",
        "Newer Discord's themes on the Appearance page: Light, Ash, Dark and Onyx, and the Nitro themes with their " +
            "gradients or one you make from your own colors, and a switch for the old dark theme. Synced with your account (Nitro themes only with Nitro; " +
            "without it they stay on this device). " +
            "Works with the Themes plugin (1.0.11 or later): your custom theme's colors and background win, and this " +
            "colors the rest. Stays off while the Themer plugin or an older Themes is enabled.",
    ) {
    /**
     * Custom themes recolor the same things. Themes says which, and those are left to it ([CustomTheme]); Themer and
     * older versions of Themes can't, so with one of them on this stays off.
     */
    override val conflictsWith: List<String>
        get() = if (CustomTheme.supported()) listOf("Themer") else listOf(CustomTheme.PLUGIN, "Themer")

    private var loader: LookTable? = null

    /** What the Themes plugin's custom theme sets, or null: asked at start and when it changes. */
    @Volatile private var custom: CustomTheme? = null

    /** The look the open screens were last dressed in ([shown]), so a change knows whether they need restarting. */
    private var screensKey: String? = null

    @Volatile private var running = false

    override fun start(context: Context) {
        running = true
        active = this
        ThemeBackgrounds.isCustom = ::isCustom
        // Before the table is made: on Android 10 and older the first one stays until the app restarts.
        custom = CustomTheme.read(logger)
        plugin.themeSchedule.prepare()
        noteBase()
        val table: LookTable = if (Build.VERSION.SDK_INT >= 30) LookLoader(logger) else LegacyLookTable
        loader = try {
            table.use(Utils.appContext, look())
            table.attach(Utils.appContext.resources)
            table
        } catch (e: Throwable) {
            logger.error("Couldn't load the theme's colors", e)
            // Android 11's loader is still added to each screen, and takes a table later; without it, nothing would.
            if (table.swaps) table else null
        }
        screensKey = shown()?.key

        if (loader != null) {
            if (table.swaps) {
                // Each screen, right after Discord gives it its theme and before its views are made: the loader on its
                // resources, the look's style on its theme, and a Nitro theme's gradient behind. Android's callback
                // rather than a hook on onCreate: Aliucord starts plugins while the first screen's onCreate is running,
                // and a hook added then misses that screen, which kept 126.21's colors.
                (Utils.appContext.applicationContext as Application).registerActivityLifecycleCallbacks(screenWatch)
            } else {
                // Android 10 and older call the screen's "created" callback inside its onCreate, before Discord sets
                // its theme, which would then cover the look's style. Each screen sets its theme before its views are
                // made (from its manifest, then Discord's own in onCreate), so the style goes on after each.
                patcher.patch(
                    AppCompatActivity::class.java.getDeclaredMethod("setTheme", Int::class.javaPrimitiveType),
                    Hook { if (it.thisObject is AppActivity) dressScreen(it.thisObject as AppActivity) },
                )
            }
            dressOpenScreens()

            // A sheet floats over the screen, so its own panel colors need the gradient under them too.
            patcher.patch(
                AppBottomSheet::class.java.getDeclaredMethod("onResume"),
                Hook {
                    val look = shown() ?: return@Hook
                    val nitro = look.nitro ?: return@Hook
                    val sheet = (it.thisObject as AppBottomSheet).dialog?.findViewById<View>(sheetId) ?: return@Hook
                    if (sheet.background is NitroBackdrop) return@Hook
                    // With both of the pages' colors from a custom theme, the sheet is all in its colors.
                    if (look.leavesAttr("colorBackgroundPrimary") && look.leavesAttr("colorBackgroundSecondary")) return@Hook
                    sheet.background = NitroBackdrop(nitro, look.backdropLayer())
                    // Material's sheet tints its background with a solid color, which would cover the gradient.
                    sheet.backgroundTintList = null
                },
            )

            // A dialog whose page is filled with a panel color (Aliucord's SelectDialog, Discord's language picker)
            // floats over the screen too, but nothing is under it: the chat's color adds nothing over the gradient,
            // so it was fully see-through. It gets the gradient under its own color. Dialogs with a shape of their own
            // (rounded cards) aren't touched.
            // The quick switcher ("Where would you like to go?") fills the screen but has no color of its own, only
            // its parts have, and its window is see-through: the home screen showed through all of it. Its window gets
            // the gradient, like a screen's.
            patcher.patch(
                AppDialog::class.java.getDeclaredMethod("onResume"),
                Hook {
                    val look = shown() ?: return@Hook
                    val nitro = look.nitro ?: return@Hook
                    val dialog = it.thisObject as AppDialog
                    if (dialog is WidgetGlobalSearchDialog) {
                        dialog.dialog?.window?.setBackgroundDrawable(NitroBackdrop(nitro, look.backdropLayer()))
                        return@Hook
                    }
                    val page = dialog.view ?: return@Hook
                    SurfaceFills.clearCards(page)
                    val own = page.background
                    if (own !is ColorDrawable || (own.color ushr 24) == 0xff) return@Hook
                    page.background = LayerDrawable(arrayOf(NitroBackdrop(nitro, look.backdropLayer()), own))
                },
            )

            // The bottom tabs (Home, Friends, Search, Mentions, You) float over the home screen's bottom while it's
            // open, and their panel color is see-through: the chat box showed through them. They get their whole
            // layer over the window's gradient instead (the same at rest, without what's under them); the two
            // panels inside them, filled with that color too, are emptied so it isn't laid on twice.
            patcher.patch(
                TabsHostBottomNavigationView::class.java.getDeclaredConstructor(Context::class.java, AttributeSet::class.java),
                Hook {
                    val look = shown() ?: return@Hook
                    val nitro = look.nitro ?: return@Hook
                    if (look.leavesAttr("colorTabsBackground")) return@Hook
                    val bar = it.thisObject as ViewGroup
                    bar.background = NitroBackdrop(nitro, look.layer(Surface.TABS), bar)
                    val inner = bar.getChildAt(0) ?: return@Hook
                    if (inner.background is ColorDrawable) inner.background = null
                    val tabs = inner.findViewById<View>(Utils.getResId("tabs_host_bottom_nav_tabs_container", "id"))
                    if (tabs?.background is ColorDrawable) tabs.background = null
                },
            )

            // The home screen's frame and its side panels are painted in the server list's color under the chat,
            // channel list and member list. Solid colors hide that, but see-through layers add up: the chat came out
            // far darker than the backdrop. With a Nitro theme the frames show the backdrop instead (the server list
            // keeps its own background), once per home screen.
            // The chat panel slides over the side panels (raised above them while it moves), so a see-through chat
            // showed the channel or member list through it: it gets the window's gradient of its own instead, which
            // looks the same at rest.
            patcher.patch(
                WidgetHome::class.java.getDeclaredMethod("onViewBound", View::class.java),
                Hook {
                    val look = shown() ?: return@Hook
                    val nitro = look.nitro ?: return@Hook
                    val root = it.args[0] as View
                    // A custom theme's own colors stay: the frames' when nothing see-through is over them, the chat's.
                    val framesStay = look.leavesAttr("colorBackgroundTertiary") && look.leavesAttr("colorBackgroundSecondary")
                    if (!framesStay) for (id in homeFrames) if (id != 0) root.findViewById<View>(id)?.background = null
                    if (centerPanelId != 0 && !look.leavesAttr("colorBackgroundPrimary")) {
                        root.findViewById<View>(centerPanelId)?.let { panel ->
                            panel.background = NitroBackdrop(nitro, look.backdropLayer(), panel)
                        }
                    }
                    // Themes puts its picture behind the whole chat panel, right after this. What isn't the chat itself
                    // was solid over it, and is see-through with a Nitro theme: it gets the gradient under its color.
                    if (look.chatPicture) {
                        for ((name, color) in overChatPicture) {
                            if (look.leavesAttr(color)) continue
                            root.findViewById<View>(centerPanelId)?.findViewById<View>(ThemeUi.resourceId(name, "id"))
                                ?.let { part -> part.background = NitroBackdrop(nitro, look.backdropLayer(), part) }
                        }
                    }
                },
            )

            // With "Chat & Settings", Themes' picture is a settings page's background: the same for the page's toolbar.
            // Once per page. Highest, so it runs after Themes' own hook has set the picture.
            patcher.patch(
                AppFragment::class.java.getDeclaredMethod("onViewBound", View::class.java),
                object : XC_MethodHook(PRIORITY_HIGHEST) {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        if (custom?.picture != CustomTheme.Picture.CHAT) return
                        val page = param.args[0] as View
                        val behind = page.background ?: return
                        if (behind is ColorDrawable || behind is NitroBackdrop) return
                        val look = shown() ?: return
                        val nitro = look.nitro ?: return
                        if (look.leavesAttr("toolbarColor")) return
                        val bar = page.findViewById<View>(Utils.getResId("action_bar_toolbar_layout", "id")) ?: return
                        bar.background = NitroBackdrop(nitro, look.backdropLayer(), bar)
                    }
                },
            )

            // Discord's popup at the top (in-app notifications) floats over the chat but is filled with a panel's
            // color, see-through with a Nitro theme: it gets the popups' own opaque color instead. Once per popup.
            patcher.patch(
                b.p.a.b::class.java.getDeclaredMethod("setAlertBackgroundColor", Int::class.javaPrimitiveType),
                PreHook {
                    val look = shown() ?: return@PreHook
                    // Discord fills it with this attribute.
                    if (look.nitro != null && !look.leavesAttr("colorBackgroundTertiary")) {
                        it.args[0] = look.color(Surface.FLOAT)
                    }
                },
            )

            // Aliucord's nameplates cover their left part in Discord's own background color: fade them instead.
            NameplateFade.patch(patcher, logger)

            // The emoji and sticker pickers' section headers were darker bands across a Nitro gradient.
            PickerHeaders.patch(patcher, logger) {
                shown()?.let { it.nitro != null && !it.leavesAttr("colorBackgroundSecondary") } == true
            }

            // The chat box was drawn in the server list's color: black on black in Onyx.
            ChatBoxLook.color = {
                // Discord's own color for it (see [ChatBoxLook]) is the custom theme's: it shows as it is.
                shown()?.takeIf { !it.leavesAttr("colorBackgroundSecondaryAlt") }?.color(Surface.FIELD)
            }
            ChatBoxLook.patch(patcher, logger)

            // Search boxes were plain grey, and the rules screen's banner light grey, over a Nitro gradient.
            SurfaceFills.patch(patcher, logger) {
                shown()?.takeIf { it.nitro != null && !it.leavesAttr("colorInteractiveMuted") }?.color(Surface.FIELD)
            }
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
        plugin.themeSchedule.takeOver(legacyName(if (classic()) null else picked()))
        ChatBoxLook.color = null
        ThemeBackgrounds.isCustom = null
        loader?.let {
            if (it.swaps) {
                (Utils.appContext.applicationContext as Application).unregisterActivityLifecycleCallbacks(screenWatch)
            } else {
                askRestart("Restart to take the theme's colors away.")
            }
            try {
                it.clear(Utils.appContext)
                it.detach(Utils.appContext.resources)
            } catch (e: Throwable) {
                logger.error("Couldn't take the theme's colors away", e)
            }
        }
        loader = null
        custom = null
        screensKey = null
        restartScreens()
    }

    // region the look

    /** The theme picked: the Nitro theme if there is one, else the base theme. */
    private fun picked(): Look {
        val id = settings.getInt(NITRO_KEY, -1)
        return Look(savedBase(), if (id == OwnGradient.ID) own()?.theme else NitroTheme.byId(id))
    }

    /** The last gradient read by [own], as it's asked for each time something is colored. */
    @Volatile private var lastOwn: OwnGradient? = null

    /** The user's own gradient, also while another theme is picked, or null while there's none. */
    fun own(): OwnGradient? {
        val saved = settings.getString(OWN_KEY, "")
        if (saved.isEmpty()) return null
        lastOwn?.let { if (it.value == saved) return it }
        return OwnGradient.parse(saved)?.also { lastOwn = it }
    }

    private fun saveOwn(gradient: OwnGradient) {
        settings.setString(OWN_KEY, gradient.value)
        plugin.themeSchedule.gradientChanged()
    }

    /** Whether 126.21's own dark theme is used instead of the picked one, on this device only. */
    private fun classic(): Boolean = settings.getBool(CLASSIC_KEY, false)

    /**
     * The theme to show: the picked one, or the Scheduled theme fix's while it's time for that, around what a custom
     * theme sets, or null for 126.21's own ([classic]). Over a custom theme's picture behind the whole app there's no
     * gradient: a Nitro theme then shows as the base theme it comes in. With one behind the chat only, the gradient is
     * everywhere else.
     */
    private fun look(): Look? {
        val scheduled = plugin.themeSchedule.active
        if (if (scheduled != null) scheduled.look == null else classic()) return null
        val picked = scheduled?.look ?: picked()
        val custom = custom ?: return picked
        val nitro = picked.nitro
        if (nitro == null || custom.picture != CustomTheme.Picture.EVERYWHERE) return Look(picked.base, nitro, custom)
        return Look(if (nitro.dark) BaseTheme.ASH else BaseTheme.LIGHT, null, custom)
    }

    /**
     * The Themes plugin's custom theme changed (or it was turned on or off): makes the table fit it. Themes restarts
     * the screens itself, right after this, and knows how to keep its own settings page open.
     */
    fun customThemeChanged() {
        val now = CustomTheme.read(logger)
        if (now?.key == custom?.key) return
        custom = now
        val table = loader ?: return
        val look = look()
        try {
            table.use(Utils.appContext, look)
        } catch (e: Throwable) {
            logger.error("Couldn't load the theme's colors", e)
        }
        screensKey = shown()?.key
        if (!table.swaps && table.key != look?.key) askRestart("Restart to see the new theme's colors.")
    }

    private fun savedBase(): BaseTheme {
        val saved = settings.getString(BASE_KEY, "")
        for (theme in BaseTheme.values()) if (theme.name == saved) return theme
        // Not picked here yet: what Discord has, so turning the fix on changes nothing (its black theme is Onyx).
        return BaseTheme.fromSetting(plugin.themeSchedule.usual() ?: StoreStream.getUserSettingsSystem().theme)
    }

    /** Before a scheduled theme changes Discord's: a theme never picked here is read from that, so it's noted first. */
    private fun noteBase() {
        if (plugin.themeSchedule.active != null) settings.setString(BASE_KEY, savedBase().name)
    }

    /** The Scheduled theme fix's theme starts or ends. The picked one stays saved, here and in the account. */
    fun scheduleChanged() {
        noteBase()
        refresh()
    }

    /**
     * The look whose colors are showing: the picked one, or null while there's no table, or (Android 10 and older) the
     * table loaded is another look's until the app restarts.
     */
    private fun shown(): Look? {
        val table = loader ?: return null
        val look = look() ?: return null
        return if (table.key == look.key) look else null
    }

    /** Whether the theme attribute [name] has a custom theme's color, or null when this fix colors nothing. */
    private fun isCustom(name: String): Boolean? {
        shown()?.let { return it.leavesAttr(name) }
        // Android 10 and older: until the app restarts, screens can still have the loaded look's colors.
        return if (loader?.key != null) false else null
    }

    /** Whether the bottom tabs are in this fix's color, instead of Discord's or a custom theme's. */
    fun colorsTabs(): Boolean = shown()?.leavesAttr("colorTabsBackground") == false

    private fun dressScreen(activity: Activity) {
        val loader = loader ?: return
        try {
            val look = look()
            loader.use(Utils.appContext, look)
            if (look == null) return
            // Android 10 and older: another look is loaded, and Discord's own theme stays until the app restarts.
            if (loader.key != look.key) return
            loader.attach(activity.resources)
            // Adding a loader makes Android build the screen's resources again, in the phone's language instead of the
            // one Discord just gave them in onCreate. With a right-to-left phone language and Discord in a
            // left-to-right one, the home screen's panels were then made mirrored, and swiped the wrong way.
            (activity as? AppActivity)?.b(StoreStream.getUserSettingsSystem().locale, false)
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
     * callback (or, on Android 10 and older, the hook on setTheme); one past it is themed now, and restarted if its
     * views were already made with the old colors.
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
            if (content != null && content.childCount > 0) restartWhenShown(screen)
        }
    }

    /**
     * Brings the app to the current look: the colors, then Discord's own light or dark theme. When that changes,
     * Discord restarts its screens itself; otherwise new colors need the screens restarted here.
     */
    private fun refresh() {
        val look = look()
        val legacy = legacyName(look)
        val table = loader
        try {
            table?.use(Utils.appContext, look)
            // Started with the old dark theme on, there was no table to add to the app's own resources yet.
            if (table != null && !table.swaps && look != null) table.attach(Utils.appContext.resources)
        } catch (e: Throwable) {
            logger.error("Couldn't load the theme's colors", e)
        }
        val showing = shown()?.key
        val colorsChanged = table != null && showing != screensKey
        screensKey = showing
        // Android 10 and older keep the table they started with: the new look's colors need a restart.
        if (table != null && !table.swaps && table.key != look?.key) askRestart("Restart to see the new theme's colors.")
        if (StoreStream.getUserSettingsSystem().theme != legacy) {
            // Without syncing: that's done here, with the real choice.
            DiscordTheme.set(legacy, logger)
        } else if (colorsChanged) {
            restartScreens()
        }
    }

    private fun restartScreens() {
        Utils.mainThread.post {
            val front = OpenActivities.front()
            if (front is AppActivity && !front.isFinishing) front.recreate()
            for (screen in OpenActivities.inBackground()) if (screen !== front) restartWhenShown(screen)
        }
    }

    /**
     * Restarts [screen] now if it's in front, else when it comes back, as Discord does with its own theme change.
     * Restarting a screen in the background makes Android resume and pause it once more, while another screen is in
     * front: Discord counts each pause as the start of 2 seconds to "backgrounded", and keeps only the latest one, so
     * the next pause (leaving settings) left that one running. The app then counted as backgrounded and closed the
     * gateway ("Connecting...") right after every theme change.
     */
    private fun restartWhenShown(screen: Activity) {
        if (screen !is AppActivity || screen.isFinishing || screen.isDestroyed) return
        if (screen.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            screen.recreate()
            return
        }
        if (staleScreens.isEmpty()) {
            (Utils.appContext.applicationContext as Application).registerActivityLifecycleCallbacks(staleWatch)
        }
        staleScreens.add(screen)
    }

    /** Screens to restart when they're shown again (held weakly: a closed one is just forgotten). */
    private val staleScreens: MutableSet<Activity> = java.util.Collections.newSetFromMap(java.util.WeakHashMap())

    /** Registered only while there are [staleScreens], also after the fix stops (its colors come off the same way). */
    private val staleWatch = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityResumed(activity: Activity) {
            if (!staleScreens.remove(activity)) return
            if (staleScreens.isEmpty()) {
                (Utils.appContext.applicationContext as Application).unregisterActivityLifecycleCallbacks(this)
            }
            // After the resume is done, like Discord's own restart for a new theme.
            Utils.mainThread.post { if (!activity.isFinishing && !activity.isDestroyed) activity.recreate() }
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
        override fun onActivityStarted(activity: Activity) {}
        override fun onActivityPaused(activity: Activity) {}
        override fun onActivityStopped(activity: Activity) {}
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
        override fun onActivityDestroyed(activity: Activity) {}
    }

    /**
     * A bar with a Restart button, for Android 10 and older, where a loaded table stays until the app restarts. Shown
     * a moment later, on the screen in front then: a theme change restarts the open screens first.
     */
    private fun askRestart(message: String) {
        Utils.mainThread.postDelayed({
            val screen = OpenActivities.front()?.takeIf { !it.isFinishing && !it.isDestroyed }
            try {
                if (screen == null) {
                    Utils.showToast(message)
                } else {
                    RestartBar.show(screen, message)
                }
            } catch (e: Throwable) {
                logger.error("Couldn't ask to restart", e)
            }
        }, RESTART_ASK_DELAY)
    }

    // endregion

    // region picking

    private fun patchAppearancePage() {
        patcher.patch(
            WidgetSettingsAppearance::class.java.getDeclaredMethod("onViewBound", View::class.java),
            Hook {
                val root = it.args[0] as View
                try {
                    addPicker(root)
                } catch (e: Throwable) {
                    logger.error("Couldn't add the themes to Appearance", e)
                }
            },
        )
    }

    /** Puts [ThemePicker] where Discord's Light, Dark and black theme rows were, and takes those away. */
    private fun addPicker(root: View) {
        val light = root.findViewById<View>(Utils.getResId("settings_appearance_theme_light_radio", "id")) ?: return
        val parent = light.parent as? ViewGroup ?: return
        parent.addView(makePicker(root.context), parent.indexOfChild(light))
        for (name in OLD_ROWS) root.findViewById<View>(Utils.getResId(name, "id"))?.let { parent.removeView(it) }
    }

    private fun makePicker(context: Context): View {
        val look = picked()
        val view = ThemePicker(
            context,
            if (look.nitro == null) look.base else null,
            look.nitro,
            own()?.theme,
            classic(),
            loader != null,
            { on -> setClassic(on, context) },
            {
                val manager = ChannelListParts.activityOf(context)?.supportFragmentManager
                if (manager != null) OwnGradientSheet().show(manager, OwnGradientSheet.TAG)
            },
        ) { base, nitro -> pick(base, nitro, context) }.build()
        pickerShown = WeakReference(view)
        return view
    }

    /** The themes on the Appearance page opened last. */
    private var pickerShown: WeakReference<View>? = null

    /** [gradient] was made or changed in its editor, over the Appearance page: saves it and shows it. */
    fun useOwn(gradient: OwnGradient, context: Context) {
        val before = picked().key
        saveOwn(gradient)
        pick(null, gradient.theme, context, before)
        // The page is only made again with the screen, which stays when its colors didn't change.
        val old = pickerShown?.get() ?: return
        val parent = old.parent as? ViewGroup ?: return
        val at = parent.indexOfChild(old)
        parent.removeViewAt(at)
        parent.addView(makePicker(old.context), at)
    }

    /** Goes to 126.21's own dark theme, or back to the theme picked before. The account's theme stays as it is. */
    private fun setClassic(on: Boolean, context: Context) {
        // A theme never picked here is read from Discord's own, which becomes dark now: noted first, to go back to it.
        if (on) settings.setString(BASE_KEY, savedBase().name)
        settings.setBool(CLASSIC_KEY, on)
        refresh()
        showUpdated(context)
    }

    private fun showUpdated(context: Context) {
        if (plugin.themeSchedule.tellPicked()) return
        Utils.showToast(context.getString(Utils.getResId("theme_updated", "string")))
    }

    /** [before] is the key of the look picked until now. */
    private fun pick(base: BaseTheme?, nitro: NitroTheme?, context: Context, before: String = picked().key) {
        val wasClassic = classic()
        if (wasClassic) settings.setBool(CLASSIC_KEY, false)
        if (nitro != null) {
            settings.setInt(NITRO_KEY, nitro.id)
        } else if (base != null) {
            settings.setInt(NITRO_KEY, -1)
            settings.setString(BASE_KEY, base.name)
        }
        val look = picked()
        if (look.key == before && !wasClassic) return
        refresh()
        showUpdated(context)
        if (look.key == before) return

        if (!StoreStream.getUserSettingsSystem().getIsThemeSyncEnabled()) return
        val nitroSync = hasNitro()
        // Without Nitro a Nitro theme is this device's only, and the account's theme stays as it was.
        if (nitro != null && !nitroSync) return
        val own = if (nitro?.id == OwnGradient.ID) own() else null
        Utils.threadPool.execute {
            try {
                PreloadedSettings.update { appearanceWith(it, look, own, nitroSync) }
            } catch (e: Throwable) {
                logger.warn("Couldn't save the theme to your account", e)
                Utils.mainThread.post { Utils.showToast("Couldn't save the theme to your account: ${e.message}", true) }
            }
        }
    }

    /**
     * The appearance section with [look] in it ([own] when that's the user's own gradient), and everything else in it
     * kept. Newer Discord has a preset or a custom theme, never both, and shows the custom one if it finds both.
     */
    private fun appearanceWith(settings: ProtoMessage, look: Look, own: OwnGradient?, nitroSync: Boolean): ByteArray {
        val appearance = settings.child(APPEARANCE) ?: ProtoMessage.EMPTY
        val base = look.nitro?.let { if (it.dark) BaseTheme.ASH else BaseTheme.LIGHT } ?: look.base
        var updated = appearance.replacing(THEME, ProtoMessage.varint(THEME, base.proto.toLong()))
        if (nitroSync) {
            val client = appearance.child(CLIENT_THEME) ?: ProtoMessage.EMPTY
            val preset = look.nitro?.takeIf { own == null }
                ?.let { ProtoMessage.nested(PRESET, ProtoMessage.varint(1, it.id.toLong())) } ?: ByteArray(0)
            val custom = own?.let { ProtoMessage.nested(CUSTOM, it.toProto()) } ?: ByteArray(0)
            val changed = client.replacing(PRESET, preset).replacing(CUSTOM, custom)
            updated = updated.replacing(CLIENT_THEME, ProtoMessage.nested(CLIENT_THEME, changed.toBytes()))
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
            val scheduled = plugin.themeSchedule.active
            val shown = when {
                scheduled != null -> scheduled.legacy
                classic() -> ModelUserSettings.THEME_DARK
                else -> base.legacy
            }
            holder.set(model, shown)
            accountChanged(base, null, null, false)
        } catch (e: Throwable) {
            logger.error("Couldn't read the theme from your settings", e)
        }
    }

    /**
     * The account's theme changed (or was read): [base], and with [hasPreset] its Nitro theme [nitro] or custom one
     * [own] (only taken with Nitro: without it, the one picked on this device stays).
     */
    private fun accountChanged(base: BaseTheme, nitro: NitroTheme?, own: OwnGradient?, hasPreset: Boolean) {
        val before = picked().key
        settings.setString(BASE_KEY, base.name)
        if (hasPreset && hasNitro()) {
            if (own != null) saveOwn(own)
            settings.setInt(NITRO_KEY, if (own != null) OwnGradient.ID else nitro?.id ?: -1)
        }
        if (picked().key != before) Utils.mainThread.post { if (running) refresh() }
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
        val client = section.child(CLIENT_THEME)
        val nitro = client?.child(PRESET)?.let { NitroTheme.byId((it.number(1) ?: 0L).toInt()) }
        val base = BaseTheme.fromProto(section.number(THEME) ?: 0L)
        accountChanged(base, nitro, client?.child(CUSTOM)?.let { OwnGradient.fromProto(it, base.dark) }, true)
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

    companion object {
        private const val BASE_KEY = "newThemesBase"

        /** The Nitro theme's id, [OwnGradient.ID] for the user's own gradient, or -1. */
        private const val NITRO_KEY = "newThemesNitro"
        private const val OWN_KEY = "newThemesOwn"
        private const val CLASSIC_KEY = "newThemesClassic"
        private const val APPEARANCE = 13
        private const val THEME = 1
        private const val CLIENT_THEME = 3
        private const val PRESET = 2
        private const val CUSTOM = 4
        private const val PRELOADED = 1
        private const val LOAD_TRIES = 4
        private const val RESTART_ASK_DELAY = 1_500L
        private val OLD_ROWS = listOf(
            "settings_appearance_theme_light_radio",
            "settings_appearance_theme_dark_radio",
            "settings_appearance_theme_pure_evil_switch",
        )

        /** Gateway listeners can't be removed: one is added, and it hands updates to the fix while it runs. */
        private var listening = false

        /** The fix while it runs. */
        @Volatile var active: NewThemesFix? = null
            private set

        private val sheetId by lazy { Utils.getResId("design_bottom_sheet", "id") }

        /** The home screen's frame and its left and right panels ([WidgetHome]'s layout). */
        private val homeFrames by lazy {
            intArrayOf(
                Utils.getResId("widget_home_container", "id"),
                Utils.getResId("panel_left", "id"),
                Utils.getResId("panel_right", "id"),
            )
        }

        /** The chat panel, which slides over the side panels. */
        private val centerPanelId by lazy { Utils.getResId("panel_center", "id") }

        /** What's in the chat panel besides the chat, by id, and the theme attribute each is filled with. */
        private val overChatPicture = listOf(
            "action_bar_toolbar_layout" to "toolbarColor",
            "widget_chat_input" to "colorBackgroundPrimary",
            "widget_chat_voice_inline" to "colorBackgroundSecondary",
            "widget_forum_channel_list" to "colorBackgroundSecondaryAlt",
            "widget_home_panel_directory" to "colorBackgroundPrimary",
        )
        private val tierField by lazy { MeUser::class.java.getDeclaredField("premiumTier").apply { isAccessible = true } }
    }
}
