package com.github.yutaplug.fixes.channelmedia

import android.content.Context
import android.graphics.Color
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import com.aliucord.Utils
import com.aliucord.fragments.SettingsPage
import com.aliucord.wrappers.ChannelWrapper
import com.discord.api.channel.ChannelUtils
import com.discord.stores.StoreStream
import com.discord.utilities.channel.GuildChannelIconUtilsKt
import com.discord.utilities.uri.UriHandler
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.channellist.ChannelListParts
import com.github.yutaplug.fixes.mediagroups.MediaViewer
import com.github.yutaplug.fixes.onboarding.PickRow
import com.github.yutaplug.fixes.profileboard.LineTabs
import com.github.yutaplug.fixes.searchpreview.PreviewPage
import com.github.yutaplug.fixes.searchpreview.SearchPreviewFix

/**
 * A channel's media, files and links, each in a tab with its own search, as newer Discord shows them. The button at the
 * top changes all of them between a grid and a list.
 *
 * Run by Aliucord's page proxy: never checks whether it's added (see CLAUDE.md).
 */
internal class ChannelMediaPage(private val fix: ChannelMediaFix, private val channelId: Long) : SettingsPage() {
    private val tabs = MediaTab.values()

    /** One for each tab that was opened. */
    private val searches = arrayOfNulls<MediaSearch>(tabs.size)
    private val lists = arrayOfNulls<MediaList>(tabs.size)

    /** The first tab's group in the viewer; the others follow. Each page has its own. */
    private var firstGroup = 0L
    private var tools: CellTools? = null
    private var toggle: MenuItem? = null

    override fun onViewBound(view: View) {
        super.onViewBound(view)
        val context = linearLayout.context
        val channel = StoreStream.getChannels().getChannel(channelId) ?: return close()
        val guildId = ChannelWrapper(channel).guildId
        val name = ChannelUtils.d(channel, context, false)
        setActionBarTitle("Media")
        setActionBarSubtitle(name)
        firstGroup = nextGroup
        nextGroup -= tabs.size
        val icon = if (guildId == 0L) 0 else GuildChannelIconUtilsKt.guildChannelIcon(channel)
        tools = CellTools(guildId, if (guildId == 0L) null else name, icon, fix.resources, ::tap, ::hold, ::openMessage)

        val titles = LineTabs(context, tabs.map { it.title }, packed = fix.hasLeftTabs)
        val pager = ViewPager2(context)
        pager.adapter = Pages(guildId)
        pager.isUserInputEnabled = fix.canSwipeTabs
        pager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) = titles.mark(position)
        })
        titles.onPick = { pager.setCurrentItem(it, true) }
        fill(context, titles, pager)
        addToggle(context)
    }

    override fun onResume() {
        super.onResume()
        // Spoilers may have been opened by swiping to them.
        for (list in lists) list?.redrawOpened()
    }

    override fun onDestroyView() {
        var i = 0
        while (i < tabs.size) {
            lists[i]?.close()
            searches[i]?.close()
            lists[i] = null
            searches[i] = null
            if (firstGroup != 0L) MediaViewer.forget(firstGroup - i)
            i++
        }
        tools = null
        toggle = null
        super.onDestroyView()
    }

    /** Puts the tabs in the place of the page's scrolling part, as each list scrolls by itself. */
    private fun fill(context: Context, titles: View, pager: View) {
        val scroller = linearLayout.parent as View
        val page = scroller.parent as ViewGroup
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            // Keeps clear of the system bars, as the part it replaces.
            fitsSystemWindows = true
            addView(titles, LinearLayout.LayoutParams(MATCH, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(pager, LinearLayout.LayoutParams(MATCH, 0, 1f))
        }
        val place = page.indexOfChild(scroller)
        page.removeView(scroller)
        page.addView(content, place, scroller.layoutParams)
    }

    // region grid or list

    private fun addToggle(context: Context) {
        val item = headerBar.menu.add(Menu.NONE, View.generateViewId(), Menu.NONE, "")
        item.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
        item.setOnMenuItemClickListener {
            fix.isGrid = !fix.isGrid
            for (list in lists) list?.showAs(fix.isGrid)
            showToggle(context, item)
            true
        }
        toggle = item
        showToggle(context, item)
    }

    /** What a tap changes it to. */
    private fun showToggle(context: Context, item: MenuItem) {
        val grid = fix.isGrid
        val color = ThemeUi.color(context, "colorInteractiveNormal", Color.LTGRAY)
        item.title = if (grid) "Show as a list" else "Show as a grid"
        item.icon = PickRow.ownIcon(fix.resources, if (grid) "new_icon_listbullets" else "new_icon_gridsquare", color)
            ?: PickRow.discordIcon(context, if (grid) "ic_menu_24dp" else "ic_video_grid_view_white", color)
    }

    // endregion

    // region taps

    private fun tap(found: Found) {
        val context = linearLayout.context
        if (found.isCovered) {
            found.uncover()
            for (list in lists) list?.redraw(found)
            return
        }
        if (!found.canView) {
            UriHandler.INSTANCE.handle(context, found.link, false, false, null)
            return
        }
        var i = 0
        while (i < tabs.size) {
            val search = searches[i]
            val place = search?.viewable?.indexOf(found) ?: -1
            if (search != null && place >= 0) {
                MediaViewer.open(context, firstGroup - i, search.viewable, place) { search.more() }
                return
            }
            i++
        }
    }

    private fun hold(found: Found) {
        val screen = ChannelListParts.activityOf(linearLayout.context) ?: return
        FoundSheet(found).show(screen.supportFragmentManager, "FixesChannelMedia")
    }

    /** Shows the message on a page of its own while Search preview is on, as tapping a search result does. */
    private fun openMessage(found: Found) {
        val context = linearLayout.context
        if (fix.plugin.fixes.any { it is SearchPreviewFix && it.started }) {
            Utils.openPageWithProxy(context, PreviewPage(found.message.channelId, found.message.messageId))
        } else {
            FoundSheet.jump(context, found)
        }
    }

    // endregion

    /** The tabs' lists. Each is made once it's opened, and only then asks Discord for anything. */
    private inner class Pages(private val guildId: Long) : RecyclerView.Adapter<Page>() {
        override fun getItemCount() = tabs.size

        // A list is never used for another tab.
        override fun getItemViewType(position: Int) = position

        override fun onCreateViewHolder(parent: ViewGroup, type: Int): Page {
            val search = searches[type] ?: MediaSearch(guildId, channelId, tabs[type]).also { searches[type] = it }
            lists[type]?.close()
            val list = MediaList(parent.context, search, tools!!, fix.isGrid)
            lists[type] = list
            list.view.layoutParams = RecyclerView.LayoutParams(MATCH, MATCH)
            return Page(list.view)
        }

        override fun onBindViewHolder(holder: Page, position: Int) {}
    }

    private class Page(view: View) : RecyclerView.ViewHolder(view)

    private companion object {
        const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT

        /** Negative, so it's never a message's. */
        var nextGroup = -1L
    }
}
