package com.github.yutaplug.fixes.devices

import android.content.Context
import android.graphics.Color
import android.text.InputType
import android.text.format.DateUtils
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.aliucord.Utils
import com.aliucord.fragments.ConfirmDialog
import com.aliucord.fragments.InputDialog
import com.aliucord.fragments.SettingsPage
import com.discord.views.LoadingButton
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.channellist.ChannelListParts
import com.lytefast.flexinput.R

/**
 * Devices, like newer Discord's User Settings page: every device logged in to the account (OS, app or browser,
 * approximate location, when it was last used), the current one first, with a button to log each other one out and
 * one to log out all of them.
 */
internal class DevicesPage : SettingsPage() {
    private var loading = false

    /**
     * Aliucord shows pages through a proxy fragment that runs their lifecycle by hand, so the page itself is never
     * "added" (isAdded is false, view and parentFragmentManager aren't set). Its own state is kept here instead, its
     * context comes from its layout, and dialogs go on the screen's activity.
     */
    private var closed = false

    private fun manager() = ChannelListParts.activityOf(linearLayout.context)?.supportFragmentManager

    override fun onDestroyView() {
        closed = true
        super.onDestroyView()
    }

    override fun onViewBound(view: View) {
        super.onViewBound(view)
        closed = false
        setActionBarTitle("Devices")
        setActionBarSubtitle("User Settings")
        linearLayout.setBackgroundColor(ThemeUi.color(linearLayout.context, "colorBackgroundPrimary", Color.DKGRAY))
        load()
    }

    private fun load() {
        if (loading) return
        loading = true
        val context = linearLayout.context
        linearLayout.removeAllViews()
        intro(context)
        addView(TextView(context, null, 0, R.i.UiKit_Settings_Item_Addition).apply { text = "Loading…" })
        Utils.threadPool.execute {
            val result = runCatching { Sessions.list() }
            Utils.mainThread.post {
                loading = false
                if (closed) return@post
                result.onSuccess { show(it) }.onFailure { error ->
                    linearLayout.removeAllViews()
                    intro(linearLayout.context)
                    addView(
                        TextView(linearLayout.context, null, 0, R.i.UiKit_Settings_Item_Addition).apply {
                            text = "Couldn't load your devices: ${error.message}\nTap to try again."
                            setOnClickListener { load() }
                        },
                    )
                }
            }
        }
    }

    private fun intro(context: Context) {
        addView(
            TextView(context, null, 0, R.i.UiKit_Settings_Item_Addition).apply {
                text = "Here are all the devices that are currently logged in with your Discord account. You can log " +
                    "out of each one, or all of them except this one. If you see an entry you don't recognize, log out " +
                    "of that device and change your password right away."
            },
        )
    }

    private fun show(sessions: List<Session>) {
        val context = linearLayout.context
        linearLayout.removeAllViews()
        intro(context)
        val currentHash = Sessions.currentHash
        val current = sessions.firstOrNull { it.hash == currentHash }
        val others = sessions.filter { it !== current }

        if (current != null) {
            header(context, "Current Device")
            addView(card(context, current, removable = false))
        }
        if (others.isNotEmpty()) {
            header(context, "Other Devices")
            for (session in others) addView(card(context, session, removable = true))

            header(context, "Log Out of All Known Devices")
            addView(
                TextView(context, null, 0, R.i.UiKit_Settings_Item_Addition).apply {
                    text = if (current != null) {
                        "You'll have to log back in on every device logged out. This one stays logged in."
                    } else {
                        // Without knowing which one this is, logging out "all" could log this phone out too.
                        "This device couldn't be identified yet, so logging out of all of them isn't available. " +
                            "Reopen Discord and try again."
                    }
                },
            )
            if (current != null) addView(logOutAllButton(context, others))
        } else if (current != null) {
            addView(TextView(context, null, 0, R.i.UiKit_Settings_Item_Addition).apply { text = "No other devices are logged in." })
        }
    }

    private fun header(context: Context, text: String) {
        addView(TextView(context, null, 0, R.i.UiKit_Settings_Item_Header).apply { this.text = text })
    }

    /** Discord's Authorized Apps card: the platform's icon, the device, and an X to log it out. */
    private fun card(context: Context, session: Session, removable: Boolean): View {
        val card = LayoutInflater.from(context).inflate(Utils.getResId("widget_settings_authorized_apps_list_item", "layout"), linearLayout, false)
        val icon = card.findViewById<ImageView>(Utils.getResId("oauth_application_icon_iv", "id"))
        icon?.setImageResource(Utils.getResId(iconFor(session), "drawable"))
        icon?.setColorFilter(ThemeUi.color(context, "colorInteractiveNormal", Color.GRAY))
        icon?.scaleType = ImageView.ScaleType.CENTER
        card.findViewById<TextView>(Utils.getResId("oauth_application_name_tv", "id"))?.text = title(session)
        card.findViewById<View>(Utils.getResId("oauth_application_description_label_tv", "id"))?.visibility = View.GONE
        card.findViewById<View>(Utils.getResId("oauth_application_permissions_label_tv", "id"))?.visibility = View.GONE
        card.findViewById<View>(Utils.getResId("oauth_application_permissions_rv", "id"))?.visibility = View.GONE
        card.findViewById<TextView>(Utils.getResId("oauth_application_description_tv", "id"))?.text = details(session, removable)
        val remove = card.findViewById<View>(Utils.getResId("oauth_application_deauthorize_btn", "id"))
        if (removable) {
            remove?.contentDescription = "Log Out"
            remove?.setOnClickListener { confirm(listOf(session), "Log out of ${title(session)}?") }
        } else {
            remove?.visibility = View.GONE
        }
        return card
    }

    private fun logOutAllButton(context: Context, others: List<Session>): View {
        val template = LayoutInflater.from(context).inflate(Utils.getResId("leave_guild_dialog", "layout"), null) as ViewGroup
        val button = template.findViewById<LoadingButton>(Utils.getResId("leave_guild_confirm_btn", "id"))
        (button.parent as ViewGroup).removeView(button)
        button.setText("Log Out All Known Devices")
        button.setIsLoading(false)
        button.setOnClickListener {
            confirm(others, "Log out of all ${others.size} other ${if (others.size == 1) "device" else "devices"}?")
        }
        val side = ThemeUi.dp(context, 16)
        button.layoutParams = ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            setMargins(side, side / 2, side, side)
        }
        return button
    }

    /** "Windows · Discord Client" */
    private fun title(session: Session): String =
        listOfNotNull(session.os, session.platform).joinToString(" · ").ifEmpty { "Unknown device" }

    private fun details(session: Session, other: Boolean): String {
        val where = session.location ?: "Unknown location"
        val whenUsed = when {
            !other -> "This device"
            session.lastUsed <= 0L -> "Last used: unknown"
            else -> "Last used " + DateUtils.getRelativeTimeSpanString(session.lastUsed, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
        }
        return "$where\n$whenUsed"
    }

    private fun iconFor(session: Session): String {
        val os = session.os?.lowercase().orEmpty()
        val platform = session.platform?.lowercase().orEmpty()
        return when {
            os.contains("android") || os.contains("ios") -> "ic_phonelink_24dp"
            platform.contains("xbox") || os.contains("xbox") -> "ic_account_xbox_white_24dp"
            platform.contains("discord") -> "ic_monitor_white_24dp"
            platform.isNotEmpty() -> "ic_globe_24dp"
            else -> "ic_monitor_white_24dp"
        }
    }

    // region logging out

    private fun confirm(sessions: List<Session>, question: String) {
        val dialog = ConfirmDialog()
            .setTitle("Log Out")
            .setDescription("$question You'll have to log back in there.")
            .setIsDangerous(true)
        dialog.setOnOkListener {
            dialog.dismiss()
            logOut(sessions, null)
        }
        dialog.show(manager() ?: return, "FixesDevicesLogOut")
    }

    private fun logOut(sessions: List<Session>, mfaToken: String?) {
        Utils.threadPool.execute {
            val error = try {
                Sessions.logOut(sessions.map { it.hash }, mfaToken)
                null
            } catch (e: Throwable) {
                e
            }
            Utils.mainThread.post {
                if (closed) return@post
                when (error) {
                    null -> {
                        Utils.showToast(if (sessions.size == 1) "Logged out of that device" else "Logged out of ${sessions.size} devices")
                        load()
                    }
                    is MfaNeeded -> askMfa(sessions, error)
                    else -> Utils.showToast("Couldn't log out: ${error.message}", true)
                }
            }
        }
    }

    /** A 2FA code or backup code; on accounts without 2FA, the password. */
    private fun askMfa(sessions: List<Session>, needed: MfaNeeded) {
        val code = "totp" in needed.methods || "backup" in needed.methods
        if (!code && "password" !in needed.methods) {
            Utils.showToast("Confirm with a security key or SMS on another device, then try again", true)
            return
        }
        val input = InputDialog()
            .setTitle(if (code) "Two-Factor Authentication" else "Confirm Your Password")
            .setDescription(if (code) "Enter your authentication code or a backup code." else "Enter your password to continue.")
            .setPlaceholderText(if (code) "6-digit code or 8-digit backup code" else "Password")
            .setInputType(
                if (code) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
            )
        input.setOnOkListener {
            // Passwords are taken as typed; codes without spaces.
            val value = if (code) input.input.replace(" ", "").trim() else input.input
            if (value.isEmpty()) return@setOnOkListener
            input.dismiss()
            val type = when {
                !code -> "password"
                // Backup codes are 8 characters (shown with a dash); authentication codes are 6 digits.
                "backup" in needed.methods && (value.contains('-') || value.length == 8) -> "backup"
                "totp" in needed.methods -> "totp"
                else -> "backup"
            }
            Utils.threadPool.execute {
                val token = runCatching { Sessions.confirm(needed.ticket, type, value) }
                Utils.mainThread.post {
                    token.onSuccess { logOut(sessions, it) }.onFailure { Utils.showToast(it.message ?: "That didn't work, try again", true) }
                }
            }
        }
        input.show(manager() ?: return, "FixesDevicesMfa")
    }

    // endregion
}
