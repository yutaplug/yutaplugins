package com.github.yutaplug.fixes.allplugins

import android.content.Context
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.Filterable
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.PluginManager
import com.aliucord.Utils
import com.aliucord.fragments.ConfirmDialog
import com.aliucord.patcher.Hook
import com.aliucord.settings.Plugins
import com.aliucord.views.TextInput
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.pluginbrowser.RepoInstaller
import java.util.Locale

/**
 * "Enable all plugins" and "Disable all plugins" in the ⋮ menu of Aliucord's Plugins page, each after a
 * confirmation. Fixes itself and Aliucord's built-in plugins are never touched, and Enable all leaves off the plugins
 * that a fix which is on replaces (Fixes would only turn them off again, or they'd clash with the fix).
 */
internal class AllPluginsToggleFix :
    Fix(
        "allPluginsToggle",
        "Enable or disable all plugins",
        "Adds Enable all plugins and Disable all plugins to the ⋮ menu of Aliucord's Plugins page. Fixes and " +
            "Aliucord's built-in plugins are left as they are.",
    ) {
    override fun start(context: Context) {
        patcher.patch(
            Plugins::class.java.getDeclaredMethod("onViewBound", View::class.java),
            Hook { call ->
                try {
                    addItems(call.thisObject as Plugins)
                } catch (e: Throwable) {
                    logger.error("Couldn't add Enable all and Disable all", e)
                }
            },
        )
    }

    override fun stop(context: Context) {}

    private fun addItems(page: Plugins) {
        // In safe mode the page only explains that it doesn't work; there's no list to change.
        if (PluginManager.isSafeModeEnabled()) return
        val menu = page.headerBar?.menu ?: return
        menu.removeItem(ENABLE_ITEM)
        menu.removeItem(DISABLE_ITEM)
        menu.add(Menu.NONE, ENABLE_ITEM, Menu.NONE, "Enable all plugins")
            .setShowAsActionFlags(MenuItem.SHOW_AS_ACTION_NEVER)
            .setOnMenuItemClickListener {
                confirm(page, enable = true)
                true
            }
        menu.add(Menu.NONE, DISABLE_ITEM, Menu.NONE, "Disable all plugins")
            .setShowAsActionFlags(MenuItem.SHOW_AS_ACTION_NEVER)
            .setOnMenuItemClickListener {
                confirm(page, enable = false)
                true
            }
    }

    /** Asks before changing anything, naming how many plugins it changes and which it leaves alone. */
    private fun confirm(page: Plugins, enable: Boolean) {
        val targets = targets(enable)
        // Nothing to change: a toast. Aliucord's dialog sizes itself to its text, and one this short squeezed its OK
        // button to an empty blue box.
        if (targets.isEmpty()) {
            Utils.showToast(if (enable) "Every plugin that can be enabled already is" else "No plugins to disable")
            return
        }
        val dialog = ConfirmDialog()
        val count = if (targets.size == 1) "1 plugin" else "${targets.size} plugins"
        val description = StringBuilder()
        description.append(if (enable) "This enables " else "This disables ").append(count).append(": ")
            .append(targets.joinToString(", ")).append(".\n\nFixes and Aliucord's built-in plugins are left as they are.")
        if (enable) {
            val skipped = replacedByFixes().count { lower -> PluginManager.plugins.keys.any { it.lowercase(Locale.ROOT) == lower } }
            if (skipped > 0) description.append(" Plugins that Fixes replaces stay off.")
        }
        dialog.setTitle(if (enable) "Enable $count?" else "Disable $count?")
            .setDescription(description.toString())
            .setIsDangerous(!enable)
            .setOnOkListener {
                dialog.dismiss()
                apply(page, targets, enable)
            }
            .show(page.parentFragmentManager, "FixesAllPlugins")
        // A long list of names would push the buttons off the screen.
        try {
            page.parentFragmentManager.executePendingTransactions()
            com.github.yutaplug.fixes.ReplacePluginsDialog.makeBodyScroll(dialog)
        } catch (error: Throwable) {
            logger.error("Couldn't make the plugin list scroll", error)
        }
    }

    /** The plugins [enable] would change: installed, not built in, not Fixes, and currently the other way. */
    private fun targets(enable: Boolean): List<String> {
        val own = plugin.name
        val replaced = if (enable) replacedByFixes() else emptySet()
        val found = ArrayList<String>()
        for (name in PluginManager.plugins.keys.toList()) {
            if (name == own || RepoInstaller.isBuiltIn(name)) continue
            if (PluginManager.isPluginEnabled(name) == enable) continue
            if (name.lowercase(Locale.ROOT) in replaced) continue
            found.add(name)
        }
        found.sortWith(String.CASE_INSENSITIVE_ORDER)
        return found
    }

    /** Lowercased names of the plugins replaced by fixes that are on. */
    private fun replacedByFixes(): Set<String> {
        val names = HashSet<String>()
        for (fix in plugin.fixes) {
            if (!plugin.isFixEnabled(fix)) continue
            for (name in fix.replacedPlugins) names.add(name.lowercase(Locale.ROOT))
        }
        return names
    }

    private fun apply(page: Plugins, names: List<String>, enable: Boolean) {
        var restart = false
        for (name in names) {
            if (enable) PluginManager.enablePlugin(name) else PluginManager.disablePlugin(name)
            if (PluginManager.plugins[name]?.requiresRestart() == true) restart = true
        }
        refresh(page)
        Utils.showToast(
            (if (enable) "Enabled " else "Disabled ") + (if (names.size == 1) "1 plugin" else "${names.size} plugins"),
        )
        if (restart) Utils.promptRestart()
    }

    /**
     * Redraws the page: its subtitle (the enabled count), and its list through its own search filter, so the
     * search, and the Enabled and Disabled tabs of "Plugins page filter", apply to the new states. The filter only
     * redraws rows whose plugin changed position, so every row is redrawn after it, to update the switches.
     */
    private fun refresh(page: Plugins) {
        try {
            page.setActionBarSubtitle(PluginManager.getPluginsInfo())
        } catch (_: Throwable) {
        }
        val list = page.linearLayout ?: return
        var search: TextInput? = null
        var recycler: RecyclerView? = null
        var i = 0
        while (i < list.childCount) {
            val child = list.getChildAt(i++)
            if (child is TextInput && search == null) search = child
            if (child is RecyclerView && recycler == null) recycler = child
        }
        val adapter = recycler?.adapter ?: return
        val filter = (adapter as? Filterable)?.filter
        if (filter == null) {
            adapter.notifyDataSetChanged()
            return
        }
        filter.filter(search?.editText?.text ?: "") { adapter.notifyDataSetChanged() }
    }

    private companion object {
        // Menu item ids of this fix's own; Aliucord's "Show built-in" has none (0).
        const val ENABLE_ITEM = 0x7F0F1A01
        const val DISABLE_ITEM = 0x7F0F1A02
    }
}
