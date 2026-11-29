package com.github.yutaplug.fixes.notifications

import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.aliucord.Utils
import com.aliucord.fragments.SettingsPage
import com.discord.stores.StoreStream
import com.discord.views.CheckedSetting
import com.github.yutaplug.fixes.ThemeUi
import com.lytefast.flexinput.R

/** Newer Discord's Notifications settings, with Discord's own settings rows. */
class NotificationSettingsPage : SettingsPage() {
    /** This device's switches, each with how to read its setting. */
    private val deviceRows = ArrayList<Pair<CheckedSetting, () -> Boolean>>()
    private val accountRows = LinkedHashMap<AccountSwitch, CheckedSetting>()
    private val badgeRows = LinkedHashMap<Int, CheckedSetting>()
    private var loadingText: TextView? = null

    /** The account's options as Discord has them (null until loaded), and changes not sent yet. */
    private var account: Map<AccountSwitch, Boolean>? = null
    private val unsent = LinkedHashMap<AccountSwitch, Boolean>()
    private var sending = false

    /** True while rows are set from the settings, so their listeners don't take it as a tap. */
    private var filling = false
    private val sendLater = Runnable { send() }

    override fun onViewBound(view: View) {
        super.onViewBound(view)
        setActionBarTitle("Notifications")
        setActionBarSubtitle("User Settings")
        linearLayout.setBackgroundColor(ThemeUi.color(requireContext(), "colorBackgroundPrimary", Color.DKGRAY))
        deviceRows.clear()
        accountRows.clear()
        badgeRows.clear()

        val notice = subtext("Loading notification settings…")
        notice.setOnClickListener { loadAccount() }
        loadingText = notice

        val store = StoreStream.getNotifications()
        section("In-app notifications", divider = false)
        deviceRow("Get notifications within Discord", { NotificationSettings.device().isEnabledInApp }) { store.setEnabledInApp(it, true) }
        section("System notifications")
        deviceRow("Get notifications outside of Discord", { NotificationSettings.device().isEnabled }) { store.setEnabled(it) }
        deviceRow("Disable notifications light", { NotificationSettings.device().isDisableBlink }) { store.setNotificationLightDisabled(it) }
        deviceRow("Disable notifications vibration", { NotificationSettings.device().isDisableVibrate }) { store.setNotificationsVibrateDisabled(it) }
        deviceRow("Wake screen for notifications", { NotificationSettings.device().isWake }) { NotificationSettings.setWake(it) }
        deviceRow("Disable sounds", { NotificationSettings.device().isDisableSound }) { store.setNotificationSoundDisabled(it) }

        section("Reaction notifications")
        subtext("When your messages get reactions.")
        for (switch in AccountSwitch.REACTIONS) accountRow(switch)
        section("Other notifications")
        for (switch in AccountSwitch.OTHERS) accountRow(switch)
        section("What friends are told")
        for (switch in AccountSwitch.SHARING) accountRow(switch)

        section("Badges")
        badgeRow(UNREADS, "Experimental Unreads", "Pick which channels are most important in a server.")
        badgeRow(ALL_MESSAGES, "Mention on all messages", "Count every message in channels set to All Messages as a mention.")

        showDevice()
        showAccount()
        showBadges()
        loadAccount()
        if (NotificationSettings.current?.badgeFlags == null) loadBadges()
    }

    override fun onDestroyView() {
        Utils.mainThread.removeCallbacks(sendLater)
        // Leaving soon after a change: send it now.
        send()
        loadingText = null
        super.onDestroyView()
    }

    // region this device

    private fun deviceRow(title: String, read: () -> Boolean, write: (Boolean) -> Unit) {
        val row = Utils.createCheckedSetting(requireContext(), CheckedSetting.ViewType.SWITCH, title, null)
        row.setOnCheckedListener { on ->
            if (!filling) {
                write(on)
                showDevice()
            }
        }
        deviceRows.add(row to read)
        linearLayout.addView(row)
    }

    private fun showDevice() = filled {
        for ((row, read) in deviceRows) row.isChecked = read()
    }

    // endregion

    // region account

    private fun accountRow(switch: AccountSwitch) {
        val type = if (switch is AccountSwitch.Pick) CheckedSetting.ViewType.RADIO else CheckedSetting.ViewType.SWITCH
        val row = Utils.createCheckedSetting(requireContext(), type, switch.title, switch.description)
        row.setOnCheckedListener { on -> if (!filling) toggled(switch, on) }
        accountRows[switch] = row
        linearLayout.addView(row)
    }

    private fun loadAccount() {
        if (sending) return
        showLoading("Loading notification settings…")
        Utils.threadPool.execute {
            try {
                val states = AccountAlerts.states(AccountAlerts.load())
                Utils.mainThread.post {
                    account = states
                    showLoading(null)
                    showAccount()
                }
            } catch (e: Throwable) {
                Utils.mainThread.post { showLoading("Couldn't load your notification settings: ${e.message}. Tap to try again.") }
            }
        }
    }

    private fun toggled(switch: AccountSwitch, on: Boolean) {
        if (account == null) return
        if (switch is AccountSwitch.Pick) {
            // A radio button can't be turned off by tapping it.
            if (!on) {
                showAccount()
                return
            }
            for (other in AccountSwitch.REACTIONS) unsent.remove(other)
        }
        unsent[switch] = on
        showAccount()
        // Changes made one after another go out together.
        Utils.mainThread.removeCallbacks(sendLater)
        Utils.mainThread.postDelayed(sendLater, SEND_DELAY_MS)
    }

    private fun send() {
        if (sending || unsent.isEmpty()) return
        val changes = LinkedHashMap(unsent)
        unsent.clear()
        sending = true
        Utils.threadPool.execute {
            val states = try {
                AccountAlerts.states(AccountAlerts.save(changes))
            } catch (e: Throwable) {
                Utils.mainThread.post { Utils.showToast("Couldn't save: ${e.message}", true) }
                null
            }
            Utils.mainThread.post {
                sending = false
                if (states != null) account = states
                // The page is gone: nothing to show, but what's left still goes out.
                if (loadingText != null) {
                    if (states == null) loadAccount() else showAccount()
                }
                send()
            }
        }
    }

    private fun showAccount() = filled {
        val states = account
        val picked = unsent.keys.firstOrNull { it is AccountSwitch.Pick }
        for ((switch, row) in accountRows) {
            row.isChecked = when {
                states == null -> false
                switch is AccountSwitch.Pick && picked != null -> switch === picked
                else -> unsent[switch] ?: states[switch] ?: false
            }
            enable(row, states != null)
        }
    }

    // endregion

    // region badges

    private fun badgeRow(flag: Int, title: String, description: String) {
        val row = Utils.createCheckedSetting(requireContext(), CheckedSetting.ViewType.SWITCH, title, description)
        row.setLabelTagText(Utils.getResId("beta", "string"))
        row.setLabelTagVisibility(true)
        row.setOnCheckedListener { on -> if (!filling) setBadge(flag, on) }
        badgeRows[flag] = row
        linearLayout.addView(row)
    }

    /** When the fix started after READY, the flags weren't seen there: Discord is asked for them. */
    private fun loadBadges() {
        val fix = NotificationSettings.current ?: return
        Utils.threadPool.execute {
            try {
                fix.badgeFlags = AccountAlerts.badgeFlags()
            } catch (e: Throwable) {
                Utils.mainThread.post { Utils.showToast("Couldn't load the badge settings: ${e.message}", true) }
            }
            Utils.mainThread.post { showBadges() }
        }
    }

    private fun setBadge(flag: Int, on: Boolean) {
        val fix = NotificationSettings.current ?: return
        val flags = fix.badgeFlags ?: return
        val wanted = if (on) flags or flag else flags and flag.inv()
        Utils.threadPool.execute {
            try {
                fix.badgeFlags = AccountAlerts.saveBadgeFlags(wanted)
            } catch (e: Throwable) {
                Utils.mainThread.post { Utils.showToast("Couldn't save: ${e.message}", true) }
            }
            Utils.mainThread.post { showBadges() }
        }
    }

    private fun showBadges() = filled {
        val flags = NotificationSettings.current?.badgeFlags
        for ((flag, row) in badgeRows) {
            row.isChecked = flags != null && flags and flag != 0
            enable(row, flags != null)
        }
    }

    // endregion

    // region views

    private inline fun filled(set: () -> Unit) {
        filling = true
        try {
            set()
        } finally {
            filling = false
        }
    }

    /** Discord's settings section title, under a divider. */
    private fun section(title: String, divider: Boolean = true) {
        if (divider) {
            linearLayout.addView(
                View(requireContext(), null, 0, R.i.UiKit_Settings_Divider),
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ThemeUi.dp(requireContext(), 1)),
            )
        }
        linearLayout.addView(TextView(requireContext(), null, 0, R.i.UiKit_Settings_Item_Header).apply { text = title })
    }

    /** Discord's settings subtext. */
    private fun subtext(text: String): TextView {
        val view = TextView(requireContext(), null, 0, R.i.UiKit_Settings_Item_SubText)
        view.text = text
        linearLayout.addView(view, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return view
    }

    private fun showLoading(text: String?) {
        val view = loadingText ?: return
        if (text != null) view.text = text
        view.visibility = if (text == null) View.GONE else View.VISIBLE
    }

    /** A settings row's switch has to be turned off too, not only the row. */
    private fun enable(view: View, on: Boolean) {
        view.isEnabled = on
        if (view !is ViewGroup) return
        var index = 0
        while (index < view.childCount) enable(view.getChildAt(index++), on)
    }

    // endregion

    private companion object {
        /** The badge `flags`. */
        const val UNREADS = 16
        const val ALL_MESSAGES = 32

        const val SEND_DELAY_MS = 600L
    }
}
