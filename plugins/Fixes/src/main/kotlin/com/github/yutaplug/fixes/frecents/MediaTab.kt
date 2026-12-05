package com.github.yutaplug.fixes.frecents

import android.annotation.SuppressLint
import android.content.Context
import android.content.ContextWrapper
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.fragment.app.FragmentActivity
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.StaggeredGridLayoutManager
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.fragments.SelectDialog
import com.aliucord.patcher.Hook
import com.discord.views.segmentedcontrol.CardSegment
import com.discord.views.segmentedcontrol.SegmentedControlContainer
import com.discord.widgets.chat.MessageManager
import com.discord.widgets.chat.input.expression.ExpressionTrayTab
import com.discord.widgets.chat.input.expression.ExpressionTrayViewModel
import com.discord.widgets.chat.input.expression.WidgetExpressionTray
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.FixPatcher
import com.github.yutaplug.fixes.OpenActivities
import com.github.yutaplug.fixes.SegmentedTabs
import com.github.yutaplug.fixes.ThemeUi
import java.lang.ref.WeakReference

/**
 * The expression tray's Media tab, after Emoji, GIFs and Stickers: your favorite pictures and videos
 * ([MediaFavorites]) in a grid like the GIF picker's. Tapping one sends its link, like a GIF; holding one offers to
 * remove it or copy its link.
 *
 * 126.21's tray only knows its three tabs (an enum), so the tab is drawn on top of them: its segment is a copy of
 * Stickers', and its page sits over the tray's content with Discord's pages hidden. Discord's own segments close it
 * before they do what they always do, and when Discord picks a tab itself (like the chat box's sticker suggestions) the
 * page closes too.
 */
internal object MediaTab {
    private val logger by lazy { Logger("Fixes/Frecents") }
    private val main = Handler(Looper.getMainLooper())

    private const val TITLE = "Media"
    private const val SEGMENT_TAG = "fixes.mediaTab.segment"
    private const val PAGE_TAG = "fixes.mediaTab.page"

    private val discordPages = arrayOf(
        "expression_tray_emoji_picker_content",
        "expression_tray_gif_picker_content",
        "expression_tray_sticker_picker_content",
    )

    fun patch(patcher: FixPatcher, isOn: () -> Boolean) {
        patcher.patch(
            WidgetExpressionTray::class.java.getDeclaredMethod("onViewBound", View::class.java),
            Hook { call ->
                if (!isOn()) return@Hook
                try {
                    install(call.thisObject as WidgetExpressionTray, call.args[0] as View)
                } catch (e: Throwable) {
                    logger.error("Couldn't add the Media tab", e)
                }
            },
        )
        // The tray's view state callback (jadx's invoke2; its real name is invoke), after Discord drew the state.
        // Not the private handleViewState it calls, which ART can inline.
        val callback = Class.forName("com.discord.widgets.chat.input.expression.WidgetExpressionTray\$onViewBoundOrOnResume\$1")
        val trayField = callback.getDeclaredField("this\$0").apply { isAccessible = true }
        patcher.patch(
            callback.getDeclaredMethod("invoke", ExpressionTrayViewModel.ViewState::class.java),
            Hook { call ->
                val state = call.args[0] as? ExpressionTrayViewModel.ViewState ?: return@Hook
                val root = (trayField.get(call.thisObject) as? WidgetExpressionTray)?.view ?: return@Hook
                val page = root.findViewWithTag<View>(PAGE_TAG) as? MediaPage ?: return@Hook
                try {
                    page.discordTab = state.selectedExpressionTab
                    if (page.visibility != View.VISIBLE) return@Hook
                    if (state.selectedExpressionTab != page.openedOver) {
                        close(root, state.selectedExpressionTab.ordinal)
                    } else {
                        cover(root, page)
                    }
                } catch (e: Throwable) {
                    logger.error("Couldn't keep the Media tab open", e)
                }
            },
        )
    }

    private fun id(name: String) = Utils.getResId(name, "id")

    private fun install(tray: WidgetExpressionTray, root: View) {
        val tabs = root.findViewById<SegmentedControlContainer>(id("expression_tray_segmented_control")) ?: return
        val content = root.findViewById<FrameLayout>(id("expression_tray_content_container")) ?: return
        if (tabs.findViewWithTag<View>(SEGMENT_TAG) != null) return
        val segment = copySegment(root.context) ?: return
        segment.tag = SEGMENT_TAG
        tabs.addView(segment)
        // Four tabs are narrower: every title stays on one line.
        var c = 0
        while (c < tabs.childCount) {
            (tabs.getChildAt(c) as? CardSegment)?.let { SegmentedTabs.fitOnOneLine(it) }
            c++
        }
        val page = MediaPage(root.context, tray)
        page.tag = PAGE_TAG
        page.visibility = View.GONE
        content.addView(page, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        segment.setOnClickListener { open(root, page) }
        // Discord's segments (set up just before) close the page, then do what they did.
        var i = 0
        while (i < discordPages.size && i < tabs.childCount) {
            val index = i
            (tabs.getChildAt(i) as? CardSegment)?.setOnClickListener {
                close(root, index)
                selectDiscordTab(tabs, index)
            }
            i++
        }
    }

    /**
     * The search bar, or the row it was moved into: Emoji skin tones puts it in a row with its hand button, which
     * would stay behind if only the bar were hidden. Discord's own parent also holds the tabs, so it's never hidden.
     */
    private fun searchArea(root: View): View? {
        val search = root.findViewById<View>(id("expression_tray_search_bar")) ?: return null
        val parent = search.parent as? ViewGroup ?: return search
        return if (parent.findViewById<View>(id("expression_tray_segmented_control")) == null) parent else search
    }

    /**
     * Adds the tab to every tray that's already open ([on]), or takes it away: the tray is made once per chat screen,
     * so turning the option or the fix on would otherwise wait for a restart.
     */
    fun refresh(on: Boolean) {
        val activities = ArrayList<android.app.Activity>(OpenActivities.inBackground())
        OpenActivities.front()?.let { if (!activities.contains(it)) activities.add(it) }
        for (activity in activities) {
            val fragments = (activity as? FragmentActivity)?.supportFragmentManager ?: continue
            for (tray in traysIn(fragments)) {
                val root = tray.view ?: continue
                try {
                    if (on) install(tray, root) else uninstall(root)
                } catch (e: Throwable) {
                    logger.error("Couldn't update the Media tab", e)
                }
            }
        }
    }

    private fun traysIn(manager: androidx.fragment.app.FragmentManager): List<WidgetExpressionTray> {
        val out = ArrayList<WidgetExpressionTray>()
        for (fragment in manager.fragments) {
            if (fragment is WidgetExpressionTray) out.add(fragment)
            if (fragment.isAdded) out.addAll(traysIn(fragment.childFragmentManager))
        }
        return out
    }

    /** Takes the tab and its page away, back on the Discord tab it was opened over. */
    private fun uninstall(root: View) {
        val page = root.findViewWithTag<View>(PAGE_TAG) as? MediaPage
        if (page != null) {
            (page.discordTab ?: page.openedOver)?.let { close(root, it.ordinal) }
            (page.parent as? ViewGroup)?.removeView(page)
        }
        val segment = root.findViewWithTag<View>(SEGMENT_TAG) ?: return
        (segment.parent as? ViewGroup)?.removeView(segment)
    }

    /** The Stickers segment from another copy of the tray's layout, titled Media. */
    private fun copySegment(context: Context): CardSegment? {
        val layout = Utils.getResId("widget_expression_tray", "layout")
        if (layout == 0) return null
        val tray = LayoutInflater.from(context).inflate(layout, null, false)
        val segment = tray.findViewById<CardSegment>(id("expression_tray_sticker_card")) ?: return null
        (segment.parent as? ViewGroup)?.removeView(segment)
        segment.id = View.NO_ID
        segment.visibility = View.VISIBLE
        segment.setText(TITLE)
        segment.contentDescription = TITLE
        return segment
    }

    /** What Discord's segment listener does for [index] (the tray's own listener, kept on the container). */
    private fun selectDiscordTab(tabs: SegmentedControlContainer, index: Int) {
        val listener = tabs.j ?: return
        listener.javaClass.getMethod("invoke", Any::class.java).invoke(listener, Integer.valueOf(index))
    }

    private fun open(root: View, page: MediaPage) {
        if (page.visibility == View.VISIBLE) return
        // Added to a tray that was already open: Discord's tab is the page it shows.
        if (page.discordTab == null) page.discordTab = shownDiscordTab(root)
        page.searchWasShown = searchArea(root)?.visibility == View.VISIBLE
        page.openedOver = page.discordTab
        page.reload()
        cover(root, page)
    }

    private fun shownDiscordTab(root: View): ExpressionTrayTab? {
        var i = 0
        while (i < discordPages.size) {
            if (root.findViewById<View>(id(discordPages[i]))?.visibility == View.VISIBLE) return ExpressionTrayTab.values()[i]
            i++
        }
        return null
    }

    /** Shows the page over Discord's, and its segment as the selected one. */
    private fun cover(root: View, page: MediaPage) {
        for (name in discordPages) root.findViewById<View>(id(name))?.visibility = View.GONE
        searchArea(root)?.visibility = View.GONE
        page.visibility = View.VISIBLE
        val tabs = root.findViewById<SegmentedControlContainer>(id("expression_tray_segmented_control")) ?: return
        val segment = tabs.findViewWithTag<View>(SEGMENT_TAG) ?: return
        tabs.setSelectedIndex(tabs.indexOfChild(segment))
    }

    /** Hides the page and shows Discord's page [index] as it was. */
    private fun close(root: View, index: Int) {
        val page = root.findViewWithTag<View>(PAGE_TAG) as? MediaPage ?: return
        if (page.visibility != View.VISIBLE) return
        page.visibility = View.GONE
        if (page.searchWasShown) searchArea(root)?.visibility = View.VISIBLE
        var i = 0
        while (i < discordPages.size) {
            root.findViewById<View>(id(discordPages[i]))?.visibility = if (i == index) View.VISIBLE else View.GONE
            i++
        }
        root.findViewById<SegmentedControlContainer>(id("expression_tray_segmented_control"))?.setSelectedIndex(index)
    }

    /** The picture a favorite's tile shows: its file, or a still of its video; null while the still is made. */
    private fun previewOf(media: FavoriteGif, ready: () -> Unit): String? {
        val file = AttachmentLinks.current(media.src, ready)
        if (!media.video) return file
        return VideoStills.stillOf(file, ready)
    }

    /** Sends the favorite's link, like the GIF picker sends a GIF's, then closes the tray as it does. */
    private fun send(tray: WidgetExpressionTray, media: FavoriteGif) {
        val context = tray.context?.applicationContext ?: return
        Utils.threadPool.execute {
            // An attachment's link may have expired; the message gets a working one.
            val link = AttachmentLinks.freshNow(media.url)
            main.post {
                try {
                    sendText(context, link)
                    WidgetExpressionTray::class.java.getDeclaredMethod("access\$onGifSelected", WidgetExpressionTray::class.java)
                        .invoke(null, tray)
                } catch (e: Throwable) {
                    logger.error("Couldn't send a favorite", e)
                    Utils.showToast("Couldn't send this")
                }
            }
        }
    }

    /** Discord's `MessageManager(context).sendMessage(text)`, through their default-argument versions. */
    private fun sendText(context: Context, text: String) {
        val make = MessageManager::class.java.declaredConstructors.first { it.parameterTypes.size == 11 }
        val manager = make.newInstance(context, null, null, null, null, null, null, null, null, 510, null)
        val send = MessageManager::class.java.declaredMethods.first { it.name == "sendMessage\$default" }
        send.invoke(null, manager, text, null, null, null, null, false, null, null, null, 510, null)
    }

    private fun showMenu(view: View, media: FavoriteGif, page: MediaPage) {
        var context: Context? = view.context
        while (context is ContextWrapper && context !is FragmentActivity) context = context.baseContext
        val activity = context as? FragmentActivity ?: Utils.appActivity ?: return
        SelectDialog().apply {
            items = arrayOf("Remove from favorites", "Copy link")
            onResultListener = { which ->
                if (which == 0) {
                    MediaFavorites.set(media, false)
                    Utils.showToast("Removed from favorite media")
                    page.reload()
                } else {
                    Utils.setClipboard("Link", AttachmentLinks.current(media.url) {})
                    Utils.showToast("Link copied")
                }
            }
        }.show(activity.supportFragmentManager, "FavoriteMediaMenu")
    }

    /** The tab's page: the grid of favorites, or a line saying how to add some. */
    @SuppressLint("ViewConstructor")
    private class MediaPage(context: Context, val tray: WidgetExpressionTray) : FrameLayout(context) {
        /** Discord's tab as its view state last said, and the one the page was opened over. */
        var discordTab: ExpressionTrayTab? = null
        var openedOver: ExpressionTrayTab? = null
        var searchWasShown = true

        private var items: List<FavoriteGif> = emptyList()
        private var shownVersion = -1L
        private val gap = ThemeUi.dp(context, 8)
        private val grid = RecyclerView(context)
        private val empty: TextView? = emptyText(context)

        /** Redraws once a still or a fresh link is ready; posted, as those come from other threads. */
        private val ready: () -> Unit = run {
            val self = WeakReference(this)
            val redraw: () -> Unit = { main.post { self.get()?.grid?.adapter?.notifyDataSetChanged() } }
            redraw
        }

        init {
            grid.layoutManager = StaggeredGridLayoutManager(2, StaggeredGridLayoutManager.VERTICAL)
            grid.itemAnimator = null
            grid.clipToPadding = false
            grid.setPadding(gap, gap, gap / 2, gap)
            grid.adapter = Tiles()
            addView(grid, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            empty?.let { addView(it, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.TOP)) }
        }

        fun reload() {
            val version = MediaFavorites.version
            if (version != shownVersion || items.isEmpty()) {
                items = MediaFavorites.list()
                shownVersion = version
                grid.adapter?.notifyDataSetChanged()
            }
            empty?.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        }

        private fun emptyText(context: Context): TextView? {
            val layout = Utils.getResId("expression_picker_header_item", "layout")
            if (layout == 0) return null
            val header = LayoutInflater.from(context).inflate(layout, null, false)
            val text = header.findViewById<TextView>(id("header_item_text")) ?: return null
            (text.parent as? ViewGroup)?.removeView(text)
            text.text = "Pictures and videos you favorite with the star in the media viewer show here."
            text.isAllCaps = false
            text.gravity = Gravity.CENTER
            text.setPadding(gap * 2, gap * 3, gap * 2, gap * 3)
            return text
        }

        private inner class Tiles : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun getItemCount() = items.size

            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
                // Discord's GIF tile: a rounded card with the picture in it.
                val tile = LayoutInflater.from(parent.context).inflate(Utils.getResId("gif_item_view", "layout"), parent, false)
                (tile.layoutParams as? ViewGroup.MarginLayoutParams)?.let {
                    it.bottomMargin = gap / 2
                    it.topMargin = gap / 2
                    it.marginEnd = gap / 2
                }
                return object : RecyclerView.ViewHolder(tile) {}
            }

            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                val media = items.getOrNull(position) ?: return
                val tile = holder.itemView
                val column = Math.max(1, (grid.width - grid.paddingLeft - grid.paddingRight) / 2 - gap / 2)
                val height = if (media.width > 0 && media.height > 0) column * media.height / media.width else column
                tile.layoutParams = tile.layoutParams.apply { this.height = Math.max(gap * 6, Math.min(height, column * 2)) }
                val image = tile.findViewById<SimpleDraweeView>(id("gif_item_image"))
                val preview = previewOf(media, ready)
                if (preview != null) image?.setImageURI(preview) else image?.setImageURI(null as String?)
                tile.setOnClickListener { send(tray, media) }
                tile.setOnLongClickListener {
                    showMenu(it, media, this@MediaPage)
                    true
                }
            }
        }
    }
}
