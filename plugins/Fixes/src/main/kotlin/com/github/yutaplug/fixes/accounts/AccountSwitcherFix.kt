package com.github.yutaplug.fixes.accounts

import android.content.Context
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
import com.github.yutaplug.fixes.Fix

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
    private val menuItemId = View.generateViewId()
    private val landingButtonId = View.generateViewId()

    @Volatile private var running = false

    class ReadyUser(
        @SerializedName("id") val id: Long = 0,
        @SerializedName("username") val username: String? = null,
        @SerializedName("global_name") val globalName: String? = null,
        @SerializedName("avatar") val avatar: String? = null,
    )

    class Ready(@SerializedName("user") val user: ReadyUser? = null)

    override fun start(context: Context) {
        running = true
        saveCurrentFromStore()
        Utils.threadPool.execute { SavedAccounts.importLegacy() }
        GatewayAPI.onEvent("READY", Ready::class.java) { ready ->
            val user = ready.user ?: return@onEvent
            if (running) saveCurrent(user.id, user.username, user.globalName, user.avatar)
        }
        patchSettingsToolbar()
        patchLanding()
        // Discord's Log Out ends the session, so that account's saved token won't work anymore.
        patcher.patch(
            StoreAuthentication::class.java.getDeclaredMethod("logout"),
            PreHook { StoreStream.getUsers().me?.id?.let { SavedAccounts.remove(it) } },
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

    private fun saveCurrentFromStore() {
        val me = StoreStream.getUsers().me ?: return
        // Added by Aliucord's installer, so not in the jar this is built against.
        val globalName = try {
            me.javaClass.getMethod("getGlobalName").invoke(me) as String?
        } catch (_: Throwable) {
            null
        }
        saveCurrent(me.id, me.username, globalName, me.avatar)
    }

    private fun saveCurrent(id: Long, username: String?, globalName: String?, avatar: String?) {
        if (id == 0L || username == null) return
        val token = SavedAccounts.currentToken() ?: return
        SavedAccounts.save(SavedAccount(id, username, globalName, avatar, token))
    }

    // endregion

    // region switching

    /** Shows the login screen to add an account, without logging out of this one (its token keeps working). */
    fun addAccount(activity: FragmentActivity) {
        saveCurrentFromStore()
        StoreStream.getAuthentication().setAuthed(null)
    }

    /** Logs in to [account] with its saved token, like after a login, then restarts the app with it. */
    fun switchTo(activity: FragmentActivity, account: SavedAccount) {
        saveCurrentFromStore()
        Utils.showToast("Switching to ${account.name}…")
        Utils.threadPool.execute {
            if (SavedAccounts.stillValid(account.token) == false) {
                SavedAccounts.remove(account.id)
                Utils.mainThread.post { Utils.showToast("${account.name} was logged out. Log in to it again with Add Account.") }
                return@execute
            }
            val mfa = account.token.lowercase().startsWith("mfa.")
            StoreStream.getAuthentication().handleLoginResult(ModelLoginResult(mfa, null, account.token, null, emptyList()))
            // A fresh start, so nothing of the other account is left in the app.
            Utils.mainThread.postDelayed({ Utils.restartAliucord(activity) }, 300)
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
