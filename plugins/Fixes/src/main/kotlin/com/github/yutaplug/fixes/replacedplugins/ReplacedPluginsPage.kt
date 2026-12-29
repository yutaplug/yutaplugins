package com.github.yutaplug.fixes.replacedplugins

import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.fragments.ConfirmDialog
import com.aliucord.fragments.SettingsPage
import com.discord.views.CheckedSetting
import com.github.yutaplug.fixes.FixRows
import com.github.yutaplug.fixes.Fixes
import com.github.yutaplug.fixes.ReplacePluginsDialog
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.channellist.ChannelListParts
import com.lytefast.flexinput.R

/**
 * Every plugin Fixes replaces, with a switch to use it instead of Fixes' option ([ReplacedPlugins]): the installed ones,
 * the ones Fixes uninstalled, then on request all the others. [changed] runs when it's closed after a change. Run by
 * Aliucord's proxy like every settings page, so it keeps its own open flag.
 */
internal class ReplacedPluginsPage(private val plugin: Fixes, private val changed: () -> Unit) : SettingsPage() {
    private val replaced get() = plugin.replacedPlugins
    private val handler = Handler(Looper.getMainLooper())
    private var pageOpen = false
    private var anyChange = false
    private lateinit var list: LinearLayout
    private lateinit var rows: FixRows

    /** Each listed plugin's switch. */
    private val switches = ArrayList<Pair<ReplacedPlugins.Entry, CheckedSetting>>()

    /** While the switches are being set to how things are, so that they don't count as tapped. */
    private var syncing = false

    /** Turns on what's in the first two sections; gone when all of it is on. */
    private var allRow: View? = null
    private var offered: List<ReplacedPlugins.Entry> = emptyList()

    override fun onViewBound(view: View) {
        super.onViewBound(view)
        pageOpen = true
        setActionBarTitle("Replaced plugins")
        setActionBarSubtitle("Fixes")
        val context = linearLayout.context
        linearLayout.setBackgroundColor(ThemeUi.color(context, "colorBackgroundPrimary", Color.DKGRAY))
        linearLayout.setPadding(0, 0, 0, ThemeUi.dp(context, 16))
        list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        addView(list)
        rows = FixRows(plugin, list, { ChannelListParts.activityOf(list.context)?.supportFragmentManager }, {})
        draw()
    }

    override fun onDestroyView() {
        pageOpen = false
        handler.removeCallbacksAndMessages(null)
        switches.clear()
        allRow = null
        if (anyChange) {
            anyChange = false
            changed()
        }
        super.onDestroyView()
    }

    private fun draw() {
        list.removeAllViews()
        switches.clear()
        val uninstalled = plugin.uninstalledNames()
        val installed = ArrayList<ReplacedPlugins.Entry>()
        val removed = ArrayList<ReplacedPlugins.Entry>()
        val others = ArrayList<ReplacedPlugins.Entry>()
        for (entry in replaced.all()) {
            when {
                replaced.isInstalled(entry) -> installed.add(entry)
                entry.key in uninstalled -> removed.add(entry)
                else -> others.add(entry)
            }
        }
        offered = installed + removed

        rows.subtext(
            "The plugins that options in Fixes replace. Turn one on to use it instead of Fixes: the option that " +
                "replaces it is turned off. Plugins that aren't installed are downloaded again, in the last version " +
                "there is. The ones that were merged into Fixes no longer get updates.",
        )
        allRow = rows.row("Turn all of these on", "ic_history_white_24dp") { askAll() }.also { plugin.settingsCards.dress(it, list) }
        section("Installed", installed)
        section("Uninstalled by Fixes", removed)
        if (offered.isEmpty()) rows.subtext("You have none of them installed.")
        if (others.isNotEmpty()) addOthers(others)
        sync()
    }

    private fun section(title: String, entries: List<ReplacedPlugins.Entry>) {
        if (entries.isEmpty()) return
        header(title)
        for (entry in entries) addSwitch(entry)
    }

    private fun header(title: String) {
        list.addView(
            TextView(list.context, null, 0, R.i.UiKit_Settings_Item_Header).apply { text = title },
            LinearLayout.LayoutParams(-1, -2),
        )
    }

    /** The ones that aren't installed: over a hundred, so only listed when asked for, and a few at a time. */
    private fun addOthers(entries: List<ReplacedPlugins.Entry>) {
        var row: View? = null
        row = rows.row("Show the ${entries.size} that aren't installed", "ic_file_download_white_24dp") {
            list.removeView(row)
            header("Not installed")
            addSome(entries, 0)
        }
        plugin.settingsCards.dress(row, list)
    }

    private fun addSome(entries: List<ReplacedPlugins.Entry>, from: Int) {
        if (!pageOpen) return
        val end = Math.min(from + ROWS_AT_ONCE, entries.size)
        var i = from
        while (i < end) addSwitch(entries[i++])
        if (end < entries.size) handler.post { addSome(entries, end) }
    }

    private fun addSwitch(entry: ReplacedPlugins.Entry) {
        val options = entry.fixes.map { it.title }
        val row = Utils.createCheckedSetting(
            list.context,
            CheckedSetting.ViewType.SWITCH,
            entry.name,
            "Replaced by ${FixRows.names(options)}",
        )
        row.isChecked = replaced.isOn(entry)
        row.setOnCheckedListener { on -> if (!syncing) toggle(entry, on) }
        switches.add(entry to row)
        plugin.settingsCards.dress(row, list)
        list.addView(row)
    }

    private fun toggle(entry: ReplacedPlugins.Entry, on: Boolean) {
        if (replaced.busy) {
            Utils.showToast("Wait until the download is done")
            sync()
            return
        }
        if (on) {
            turnOn(listOf(entry))
            return
        }
        anyChange = true
        val back = replaced.turnOff(entry).map { it.title }
        if (!replaced.isOn(entry)) {
            Utils.showToast("Turned off ${entry.name}" + if (back.isEmpty()) "" else ", and ${FixRows.names(back)} in Fixes on again")
        }
        sync()
    }

    private fun turnOn(entries: List<ReplacedPlugins.Entry>) {
        anyChange = true
        val options = replaced.optionsInTheWay(entries)
        if (entries.any { !replaced.isInstalled(it) }) Utils.showToast("Downloading...")
        replaced.turnOn(entries) { on ->
            if (on.isNotEmpty()) {
                val off = options.filter { fix -> !plugin.isFixEnabled(fix) }.map { it.title }
                val plugins = if (on.size == 1) on[0].name else "${on.size} plugins"
                val inFixes = when (off.size) {
                    0 -> ""
                    1 -> ", and ${off[0]} in Fixes off"
                    else -> ", and ${off.size} options in Fixes off"
                }
                Utils.showToast("Turned on $plugins$inFixes", true)
            }
            // Closed while it was downloading: closing it already said what had changed until then.
            if (pageOpen) sync() else changed()
        }
    }

    /** Sets every switch to whether its plugin is on, also after one couldn't be turned on. */
    private fun sync() {
        syncing = true
        try {
            for ((entry, row) in switches) {
                val on = replaced.isOn(entry)
                if (row.isChecked != on) row.isChecked = on
            }
        } finally {
            syncing = false
        }
        allRow?.visibility = if (offered.any { !replaced.isOn(it) }) View.VISIBLE else View.GONE
    }

    private fun askAll() {
        if (replaced.busy) {
            Utils.showToast("Wait until the download is done")
            return
        }
        val entries = offered.filter { !replaced.isOn(it) }
        val manager = ChannelListParts.activityOf(list.context)?.supportFragmentManager ?: return
        if (entries.isEmpty()) return
        val text = StringBuilder("This turns on ").append(FixRows.names(entries.map { it.name }))
            .append(", also the ones you turned off yourself.")
        val missing = entries.filter { !replaced.isInstalled(it) }
        if (missing.isNotEmpty()) text.append("\n\n").append(FixRows.names(missing.map { it.name })).append(" will be downloaded again.")
        val options = replaced.optionsInTheWay(entries).map { it.title }
        if (options.isNotEmpty()) text.append("\n\nIt turns off these options in Fixes: ").append(FixRows.names(options)).append('.')
        val dialog = ConfirmDialog()
        dialog.setTitle("Turn on ${if (entries.size == 1) "1 plugin" else "${entries.size} plugins"}?")
            .setDescription(text.toString())
            .setOnOkListener {
                dialog.dismiss()
                if (!replaced.busy) turnOn(entries)
            }
            .show(manager, "FixesReplacedPluginsOn")
        // A long list of names would push the buttons off the screen.
        try {
            manager.executePendingTransactions()
            ReplacePluginsDialog.makeBodyScroll(dialog)
        } catch (error: Throwable) {
            Logger("Fixes").error("Could not make the plugin list scroll", error)
        }
    }

    private companion object {
        const val ROWS_AT_ONCE = 6
    }
}
