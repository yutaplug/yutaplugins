package com.github.yutaplug.fixes.pluginsfilter

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.Filter
import android.widget.Filterable
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.PluginManager
import com.aliucord.entities.Plugin
import com.aliucord.patcher.Hook
import com.aliucord.settings.Plugins
import com.aliucord.views.TextInput
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.SegmentedTabs
import com.github.yutaplug.fixes.ThemeUi

/**
 * All, Enabled and Disabled tabs under the search bar of Aliucord's Plugins page, to see only the enabled or the
 * disabled plugins. Search works within the chosen tab. The tab is remembered.
 */
internal class PluginsFilterFix :
    Fix(
        "PluginsFilter",
        "Plugins page filter",
        "Adds All, Enabled and Disabled tabs to Aliucord's Plugins page, to see only the plugins you have on or off.",
    ) {
    /** 0 all, 1 enabled, 2 disabled. */
    @Volatile private var mode = 0

    /** Aliucord's search filter class, hooked the first time the page opens (it's an anonymous class). */
    private var hookedFilter: Class<*>? = null

    override fun start(context: Context) {
        mode = settings.getInt(MODE_KEY, 0)
        hookedFilter = null
        patcher.patch(
            Plugins::class.java.getDeclaredMethod("onViewBound", View::class.java),
            Hook { call ->
                try {
                    addTabs(call.thisObject as Plugins)
                } catch (e: Throwable) {
                    logger.error("Couldn't add the plugin tabs", e)
                }
            },
        )
    }

    override fun stop(context: Context) {
        hookedFilter = null
    }

    private fun addTabs(page: Plugins) {
        val list = page.linearLayout
        var search: TextInput? = null
        var recycler: RecyclerView? = null
        var i = 0
        while (i < list.childCount) {
            val child = list.getChildAt(i++)
            if (child is TextInput && search == null) search = child
            if (child is RecyclerView && recycler == null) recycler = child
        }
        val input = search ?: return
        val adapter = recycler?.adapter as? Filterable ?: return
        val filter = adapter.filter
        hookFilter(filter)
        val text: EditText = input.editText

        val tabs = SegmentedTabs.make(list.context, listOf("All", "Enabled", "Disabled")) ?: return
        tabs.setOnSegmentSelectedChangeListener { index ->
            tabs.setSelectedIndex(index)
            mode = index
            settings.setInt(MODE_KEY, index)
            filter.filter(text.text)
        }
        tabs.a(mode)
        val side = ThemeUi.dp(list.context, 8)
        list.addView(
            tabs,
            list.indexOfChild(input) + 1,
            ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins(0, side, 0, 0)
            },
        )
        // The page starts with every plugin: the remembered tab applies right away.
        if (mode != 0) filter.filter(text.text)
    }

    /** After Aliucord's search, keeps only the plugins the chosen tab shows. */
    private fun hookFilter(filter: Filter) {
        val type = filter.javaClass
        if (hookedFilter === type) return
        hookedFilter = type
        patcher.patch(
            type.getDeclaredMethod("performFiltering", CharSequence::class.java),
            Hook { call ->
                val wanted = mode
                if (wanted == 0) return@Hook
                // Filter.FilterResults is a protected class: its public fields are reached by reflection.
                val results = call.result ?: return@Hook
                val valuesField = results.javaClass.getField("values")
                val plugins = valuesField.get(results) as? List<*> ?: return@Hook
                val kept = ArrayList<Plugin>(plugins.size)
                for (plugin in plugins) {
                    if (plugin !is Plugin) continue
                    val enabled = PluginManager.isPluginEnabled(plugin.name)
                    if (enabled == (wanted == 1)) kept.add(plugin)
                }
                valuesField.set(results, kept)
                results.javaClass.getField("count").setInt(results, kept.size)
            },
        )
    }

    private companion object {
        const val MODE_KEY = "pluginsPageFilter"
    }
}
