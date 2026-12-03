package com.github.yutaplug.fixes.imagesearch

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.text.TextUtils
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.widgets.BottomSheet
import com.discord.utilities.images.MGImages
import com.discord.utilities.uri.UriHandler
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.ThemeUi

/** An image that can be searched: its address, a name for it, and a smaller address to show it with. */
internal class SearchableImage(val url: String, val name: String, val previewUrl: String = url)

/**
 * Reverse image search results, in a sheet built from Discord's select menu sheet (its header and rows). With several
 * images (a message with more than one), it first lists them to pick from. Results come from [TinEye] and show the
 * copy's thumbnail, its site, the page it's on, its size and when it was first seen. Tap one to open its page, hold
 * it to copy the link, and "Show more results" loads the next page.
 */
internal class ImageSearchSheet(private val images: List<SearchableImage> = emptyList()) : BottomSheet() {
    private val logger = Logger("Fixes/ImageSearch")

    private lateinit var list: LinearLayout
    private var subtitle: TextView? = null

    @Volatile private var open = false

    override fun onViewCreated(view: View, bundle: Bundle?) {
        super.onViewCreated(view, bundle)
        if (images.isEmpty()) {
            // Android brought the sheet back without its images (after the app was closed in the background).
            dismiss()
            return
        }
        open = true
        val context = requireContext()
        header(context)?.let { addView(it) }
        list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        addView(list)
        if (images.size == 1) search(images[0]) else pick()
    }

    override fun onDestroyView() {
        open = false
        super.onDestroyView()
    }

    // region states

    /** The message's images, to choose which one to search. */
    private fun pick() {
        val context = list.context
        list.removeAllViews()
        setSubtitle("Pick an image to search")
        images.forEachIndexed { index, image ->
            row(context, image.previewUrl, image.name, "Image ${index + 1} of ${images.size}", 40)?.let { row ->
                row.setOnClickListener { search(image) }
                list.addView(row)
            }
        }
    }

    private fun search(image: SearchableImage) {
        val context = list.context
        list.removeAllViews()
        setSubtitle("Searching TinEye…")
        row(context, image.previewUrl, image.name, "Searching for this image…", 40)?.let { list.addView(it) }
        Utils.threadPool.execute {
            val result = try {
                TinEye.search(image.url)
            } catch (e: Throwable) {
                logger.warn("Couldn't search ${image.url}: ${e.message}")
                Utils.mainThread.post { if (open) failed(image, e) }
                return@execute
            }
            Utils.mainThread.post { if (open) showFirst(image, result) }
        }
    }

    private fun failed(image: SearchableImage, error: Throwable) {
        val context = list.context
        list.removeAllViews()
        setSubtitle("TinEye")
        val reason = (error as? SearchError)?.message ?: "Couldn't reach TinEye. Check your connection."
        row(context, image.previewUrl, "Search failed", reason, 40)?.let { list.addView(it) }
        textRow(context, "Try again")?.let { retry ->
            retry.setOnClickListener { search(image) }
            list.addView(retry)
        }
        if (images.size > 1) {
            textRow(context, "Pick another image")?.let { back ->
                back.setOnClickListener { pick() }
                list.addView(back)
            }
        }
    }

    private fun showFirst(image: SearchableImage, page: MatchPage) {
        val context = list.context
        list.removeAllViews()
        setSubtitle(if (page.total == 1) "TinEye · 1 match" else "TinEye · ${page.total} matches")
        if (page.matches.isEmpty()) {
            row(context, image.previewUrl, "No matches", "TinEye hasn't seen this image anywhere else on the web.", 40)
                ?.let { list.addView(it) }
        }
        if (images.size > 1) {
            textRow(context, "Pick another image")?.let { back ->
                back.setOnClickListener { pick() }
                list.addView(back)
            }
        }
        append(page)
    }

    /** Adds [page]'s matches at the end, then "Show more results" when there are more pages. */
    private fun append(page: MatchPage) {
        val context = list.context
        for (match in page.matches) {
            val details = ArrayList<String>()
            if (match.width > 0 && match.height > 0) details.add("${match.width} × ${match.height}")
            if (match.firstSeen.isNotEmpty()) details.add("first seen ${match.firstSeen}")
            if (match.morePages > 0) details.add(if (match.morePages == 1) "on 1 more site" else "on ${match.morePages} more sites")
            val line = match.pageUrl + if (details.isEmpty()) "" else "\n" + details.joinToString(" · ")
            val row = row(context, match.thumbnailUrl, match.domain, line, 56) ?: continue
            row.setOnClickListener { v -> UriHandler.INSTANCE.handle(v.context, match.pageUrl, false, false, null) }
            row.setOnLongClickListener { v ->
                copy(v.context, match.pageUrl)
                true
            }
            list.addView(row)
        }
        if (page.page >= page.pages) return
        val more = textRow(context, "Show more results") ?: return
        more.setOnClickListener {
            more.isEnabled = false
            more.findViewById<TextView>(Utils.getResId("select_component_sheet_item_title", "id"))?.text = "Loading…"
            Utils.threadPool.execute {
                val next = try {
                    TinEye.page(page.searchKey, page.page + 1)
                } catch (e: Throwable) {
                    logger.warn("Couldn't load page ${page.page + 1}: ${e.message}")
                    Utils.mainThread.post {
                        if (!open) return@post
                        more.isEnabled = true
                        more.findViewById<TextView>(Utils.getResId("select_component_sheet_item_title", "id"))?.text =
                            "Couldn't load more. Tap to try again"
                    }
                    return@execute
                }
                Utils.mainThread.post {
                    if (!open) return@post
                    list.removeView(more)
                    append(next)
                }
            }
        }
        list.addView(more)
    }

    // endregion

    // region views

    private fun setSubtitle(text: String) {
        subtitle?.apply {
            this.text = text
            visibility = View.VISIBLE
        }
    }

    /** The select menu sheet's header: "Reverse Image Search" and what's happening. Its Select button isn't used. */
    private fun header(context: Context): View? = try {
        val sheet = LayoutInflater.from(context)
            .inflate(Utils.getResId("widget_select_component_bottom_sheet", "layout"), null) as ViewGroup
        val header = sheet.findViewById<ViewGroup>(Utils.getResId("widget_sheet_component_bottom_sheet_header", "id"))
        sheet.removeView(header)
        header.findViewById<TextView>(Utils.getResId("widget_sheet_component_bottom_sheet_placeholder", "id"))?.text =
            "Reverse Image Search"
        subtitle = header.findViewById(Utils.getResId("widget_sheet_component_bottom_sheet_subtitle", "id"))
        header.findViewById<View>(Utils.getResId("widget_sheet_component_bottom_sheet_select", "id"))?.visibility = View.GONE
        header
    } catch (e: Throwable) {
        logger.error("Couldn't build the header", e)
        null
    }

    /** A row of Discord's select menu sheet with a picture [size] dp wide, a title and lines under it. */
    private fun row(context: Context, imageUrl: String?, title: String, line: String, size: Int): View? {
        val row = inflateRow(context) ?: return null
        fun <T : View> part(name: String): T? = row.findViewById(Utils.getResId(name, "id"))
        part<TextView>("select_component_sheet_item_title")?.apply {
            text = title
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        part<TextView>("select_component_sheet_item_description")?.apply {
            text = line
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
            visibility = if (line.isEmpty()) View.GONE else View.VISIBLE
        }
        part<SimpleDraweeView>("select_component_sheet_item_icon")?.let { icon ->
            if (imageUrl.isNullOrEmpty()) {
                icon.visibility = View.GONE
            } else {
                icon.layoutParams = icon.layoutParams.apply {
                    width = ThemeUi.dp(context, size)
                    height = ThemeUi.dp(context, size)
                }
                MGImages.setRoundingParams(icon, ThemeUi.dp(context, 4).toFloat(), false, null, null, null)
                MGImages.setImage(icon, imageUrl)
            }
        }
        return row
    }

    /** A row with only its title, for actions like "Show more results". */
    private fun textRow(context: Context, title: String): View? {
        val row = inflateRow(context) ?: return null
        row.findViewById<TextView>(Utils.getResId("select_component_sheet_item_title", "id"))?.text = title
        row.findViewById<View>(Utils.getResId("select_component_sheet_item_description", "id"))?.visibility = View.GONE
        row.findViewById<View>(Utils.getResId("select_component_sheet_item_icon", "id"))?.visibility = View.GONE
        return row
    }

    private fun inflateRow(context: Context): View? {
        val row = try {
            LayoutInflater.from(context).inflate(Utils.getResId("widget_select_component_bottom_sheet_item", "layout"), list, false)
        } catch (e: Throwable) {
            logger.error("Couldn't build a row", e)
            return null
        }
        row.findViewById<View>(Utils.getResId("select_component_sheet_item_selected", "id"))?.visibility = View.GONE
        row.findViewById<View>(Utils.getResId("select_component_sheet_item_divider", "id"))?.visibility = View.GONE
        row.findViewById<View>(Utils.getResId("select_component_sheet_item_divider_icon", "id"))?.visibility = View.GONE
        return row
    }

    private fun copy(context: Context, url: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText("Link", url))
        Utils.showToast("Copied link")
    }

    // endregion
}
