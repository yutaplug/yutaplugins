package com.github.yutaplug.fixes.accounts

import android.content.Context
import android.os.SystemClock
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.aliucord.Utils
import com.aliucord.api.GatewayAPI
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.aliucord.utils.SerializedName
import com.discord.models.domain.auth.ModelLoginResult
import com.discord.stores.StoreAuthentication
import com.discord.stores.StoreStream
import com.discord.utilities.color.ColorCompat
import com.discord.widgets.auth.WidgetAuthLanding
import com.discord.widgets.settings.WidgetSettings
import com.github.yutaplug.fixes.AppRestart
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixAction

/**
 * An account switcher, like newer Discord's:
 * - a button in the settings' top bar opens a sheet of your accounts; tap one to switch to it, or Add Account;
 * - whatever account you're logged in to is saved by itself, so after Add Account (which shows the login screen)
 *   the new one appears too;
 * - the login screen gets a Saved Accounts button, to go back to one without logging in again.
 *
 * Switching and adding never log out through Discord (that would end the session and its token would stop
 * working): the app is only told it's logged out locally, or logged in with a saved token, like after a login.
 * Discord's own Log Out still logs out properly, and takes that account out of the switcher.
 */
internal class AccountSwitcherFix :
    Fix(
        "AccountSwitcher",
        "Account switcher",
        "Switch between your Discord accounts from the button in the settings' top bar. Accounts you log in to are " +
            "added by themselves, and switching never logs you out of the others.",
    ) {
    override val fixActions
        get() = listOf(
            FixAction(
                "Export accounts",
                "Saves your accounts to a file in Downloads, to import them on another device. It holds their login " +
                    "tokens, so keep it private.",
            ) { context -> AccountsTransfer.export(context) },
            FixAction(
                "Import accounts",
                "Adds the accounts from an exported file. Ones that were logged out since are left out.",
            ) { context -> AccountsTransfer.import(context) },
        )

    private val menuItemId = View.generateViewId()
    private val landingButtonId = View.generateViewId()

    @Volatile private var running = false

    class ReadyUser(
        @SerializedName("id") val id: Long = 0,
        @SerializedName("username") val username: String? = null,
        @SerializedName("global_name") val globalName: String? = null,
        @SerializedName("avatar") val avatar: String? = null,
    )

    /** [newToken] is there when Discord replaces the login token on connecting; the one used until then may stop working. */
    class Ready(
        @SerializedName("user") val user: ReadyUser? = null,
        @SerializedName("auth_token") val newToken: String? = null,
    )

    /** Set while switching or adding an account, so nothing is saved under the account that's being left. */
    @Volatile private var leaving = false

    /** The account the gateway's READY confirmed for [readyToken] in this process (0 before that). */
    @Volatile private var readyId = 0L

    @Volatile private var readyToken: String? = null

    override fun start(context: Context) {
        running = true
        leaving = false
        // Not from StoreStream.getUsers().me here: until READY that's the cached user of the account the app was on
        // before a switch, and pairing it with the new token saved the wrong account under its name, so switching
        // back only opened the same account again. Ask Discord whose token this is instead.
        Utils.threadPool.execute {
            SavedAccounts.importLegacy()
            saveCurrentFromApi()
        }
        GatewayAPI.onEvent("READY", Ready::class.java) { ready ->
            val user = ready.user ?: return@onEvent
            // Discord's stores only take over a new token after this listener ran, so currentToken() is still the old one.
            val token = ready.newToken?.takeIf { it.isNotEmpty() } ?: SavedAccounts.currentToken() ?: return@onEvent
            if (!running || leaving) return@onEvent
            readyId = user.id
            readyToken = token
            saveCurrent(user.id, user.username, user.globalName, user.avatar, token)
        }
        patchSettingsToolbar()
        patchLanding()
        StatusSheetRows(this, patcher).patch()
        // Discord's Log Out ends the session, so that account's saved token won't work anymore.
        patcher.patch(
            StoreAuthentication::class.java.getDeclaredMethod("logout"),
            PreHook { SavedAccounts.currentToken()?.let { SavedAccounts.removeToken(it) } },
        )
    }

    override fun stop(context: Context) {
        running = false
        try {
            val list = GatewayAPI::class.java.getMethod("getRegisteredEventListeners").invoke(GatewayAPI) as MutableList<*>
            val getType = Class.forName("com.aliucord.api.GatewayAPI\$RegisteredEventListener").getMethod("getType")
            list.removeAll { it != null && getType.invoke(it) == Ready::class.java }
        } catch (e: Throwable) {
            logger.error("Couldn't remove the gateway listener", e)
        }
    }

    // region saving

    /**
     * Saves the current account with its newest name and avatar from the store, but only once READY has confirmed
     * that the store's user is the one the current token logs in to.
     */
    private fun saveCurrentFromStore() {
        if (leaving) return
        val me = StoreStream.getUsers().me ?: return
        val token = SavedAccounts.currentToken() ?: return
        if (me.id == 0L || me.id != readyId || token != readyToken) return
        // Added by Aliucord's installer, so not in the jar this is built against.
        val globalName = try {
            me.javaClass.getMethod("getGlobalName").invoke(me) as String?
        } catch (_: Throwable) {
            null
        }
        saveCurrent(me.id, me.username, globalName, me.avatar, token)
    }

    /** Saves the account the current token logs in to, as Discord reports it. Blocking. */
    private fun saveCurrentFromApi() {
        val token = SavedAccounts.currentToken() ?: return
        val user = SavedAccounts.me(token) ?: return
        val id = user.optString("id").toLongOrNull() ?: return
        if (!running || leaving || SavedAccounts.currentToken() != token) return
        // READY came first, with a newer token than the one this started with.
        if (readyToken != null && readyToken != token) return
        saveCurrent(
            id,
            user.optString("username").takeIf { it.isNotEmpty() },
            user.optString("global_name").takeIf { !user.isNull("global_name") },
            user.optString("avatar").takeIf { !user.isNull("avatar") },
            token,
        )
    }

    private fun saveCurrent(id: Long, username: String?, globalName: String?, avatar: String?, token: String) {
        if (id == 0L || username == null) return
        SavedAccounts.save(SavedAccount(id, username, globalName, avatar, token))
    }

    // endregion

    // region switching

    /** Shows the login screen to add an account, without logging out of this one (its token keeps working). */
    fun addAccount(activity: FragmentActivity) {
        saveCurrentFromStore()
        // Logged out, READY has nothing to save until the login screen logs in to the new account (in this process).
        readyId = 0L
        readyToken = null
        StoreStream.getAuthentication().setAuthed(null)
    }

    /** Logs in to [account] with its saved token, like after a login, then restarts the app with it. */
    fun switchTo(activity: FragmentActivity, account: SavedAccount) {
        if (leaving) return
        saveCurrentFromStore()
        // Before the switch replaces the logged-in user: this account's collapsed categories, under its id.
        val leavingId = StoreStream.getUsers().me?.id ?: 0L
        try {
            CollapsedPerAccount.saveCurrent(settings, leavingId)
        } catch (e: Throwable) {
            logger.error("Couldn't save the collapsed categories", e)
        }
        Utils.showToast("Switching to ${account.name}…")
        Utils.threadPool.execute {
            // Each step's time is logged, to tell from a log which one makes a slow switch slow.
            val checkStart = SystemClock.elapsedRealtime()
            val valid = SavedAccounts.stillValid(account.token)
            val checkMs = SystemClock.elapsedRealtime() - checkStart
            val checked = when (valid) {
                true -> "still logged in"
                false -> "logged out"
                null -> "couldn't be checked"
            }
            logger.info("Switch: the account $checked after ${checkMs}ms")
            if (valid == false) {
                SavedAccounts.remove(account.id)
                Utils.mainThread.post { Utils.showToast("${account.name} was logged out. Log in to it again with Add Account.") }
                return@execute
            }
            leaving = true
            val mfa = account.token.lowercase().startsWith("mfa.")
            StoreStream.getAuthentication().handleLoginResult(ModelLoginResult(mfa, null, account.token, null, emptyList()))
            // Discord saves the new token on its store thread, in the background; make sure it's on disk before
            // the restart, or the app comes back on the old account.
            val saveStart = SystemClock.elapsedRealtime()
            val until = System.currentTimeMillis() + 5000
            while (SavedAccounts.storedToken() != account.token && System.currentTimeMillis() < until) {
                Thread.sleep(50)
            }
            SavedAccounts.flushToken()
            val saveMs = SystemClock.elapsedRealtime() - saveStart
            if (SavedAccounts.storedToken() != account.token) {
                logger.warn("The new account's token wasn't saved in time (${saveMs}ms)")
            } else {
                logger.info("Switch: the new account's token was saved after ${saveMs}ms, restarting")
            }
            // The new account's own collapsed categories, for Discord to load when the app starts again.
            try {
                CollapsedPerAccount.loadFor(settings, account.id)
            } catch (e: Throwable) {
                logger.error("Couldn't load the collapsed categories", e)
            }
            // A fresh start, so nothing of the other account is left in the app.
            Utils.mainThread.post { AppRestart.now(activity) }
        }
    }

    // endregion

    // region buttons

    /**
     * The switcher button in the settings' top bar. Discord rebuilds that menu when the settings tab is shown
     * (its small private configureToolbar, called from onTabSelected), so it's added after that each time.
     */
    private fun patchSettingsToolbar() {
        val add = Hook { call ->
            val settings = call.thisObject as WidgetSettings
            if (!settings.isAdded) return@Hook
            // The top bar is shared by the bottom tabs, and the settings tab is resumed in the background too (say,
            // coming back from a screen opened from Friends), so only add the button while settings is the open tab:
            // its container is hidden otherwise.
            if ((settings.view?.parent as? View)?.visibility != View.VISIBLE) return@Hook
            val toolbar = settings.appActivity?.u ?: return@Hook
            val menu = toolbar.menu ?: return@Hook
            if (menu.findItem(menuItemId) != null) return@Hook
            val context = toolbar.context
            val icon = Utils.getResId("ic_account_circle_white_24dp", "drawable").takeIf { it != 0 }
                ?.let { ContextCompat.getDrawable(context, it)?.mutate() }
                ?.apply { setTint(ColorCompat.getThemedColor(context, Utils.getResId("colorInteractiveNormal", "attr"))) }
            menu.add(Menu.NONE, menuItemId, Menu.NONE, "Switch Accounts").apply {
                setIcon(icon)
                setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
                setOnMenuItemClickListener {
                    if (running && settings.isAdded) AccountsSheet.show(this@AccountSwitcherFix, settings.parentFragmentManager, false)
                    true
                }
            }
        }
        patcher.patch(WidgetSettings::class.java.getDeclaredMethod("onTabSelected"), add)
        patcher.patch(WidgetSettings::class.java.getDeclaredMethod("onViewBoundOrOnResume"), add)
    }

    /** "Saved Accounts" under the login screen's Log In button, a copy of it. */
    private fun patchLanding() {
        patcher.patch(
            WidgetAuthLanding::class.java.getDeclaredMethod("onViewBound", View::class.java),
            Hook { call ->
                val screen = call.thisObject as WidgetAuthLanding
                val root = call.args[0] as View
                if (SavedAccounts.all().isEmpty() || root.findViewById<View>(landingButtonId) != null) return@Hook
                val loginId = Utils.getResId("auth_landing_login", "id")
                val login = root.findViewById<View>(loginId) ?: return@Hook
                val container = login.parent as? ViewGroup ?: return@Hook
                val template = LayoutInflater.from(root.context)
                    .inflate(Utils.getResId("widget_auth_landing", "layout"), null) as ViewGroup
                val button = template.findViewById<Button>(loginId) ?: return@Hook
                (button.parent as ViewGroup).removeView(button)
                button.id = landingButtonId
                button.text = "Saved Accounts"
                button.setOnClickListener { AccountsSheet.show(this, screen.parentFragmentManager, true) }
                container.addView(button, container.indexOfChild(login) + 1, login.layoutParams)
            },
        )
    }

    // endregion
}
