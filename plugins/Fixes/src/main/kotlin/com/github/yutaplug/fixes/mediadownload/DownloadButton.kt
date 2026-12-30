package com.github.yutaplug.fixes.mediadownload

import android.annotation.SuppressLint
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import com.aliucord.Utils
import com.discord.app.AppActivity
import com.discord.utilities.io.NetworkUtils
import com.github.yutaplug.fixes.OpenActivities
import com.github.yutaplug.fixes.ThemeUi
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.WeakHashMap

/**
 * The download button on a picture, video or GIF in chat: the look of Discord's volume button on inline videos, in the
 * opposite corner (the volume button and the ALT tag are at the bottom left, the GIF label at the top right). Added
 * once to a media view and kept with it when its row is reused.
 */
@SuppressLint("ViewConstructor")
internal class DownloadButton private constructor(context: Context) : ImageView(context), View.OnClickListener, View.OnLongClickListener {
    private var url: String? = null
    private var fileName: String? = null

    init {
        setBackgroundResource(Utils.getResId("drawable_circle_primary_900", "drawable"))
        setImageResource(Utils.getResId("ic_file_download_white_24dp", "drawable"))
        val padding = ThemeUi.dp(context, 8)
        setPadding(padding, padding, padding, padding)
        contentDescription = context.getString(Utils.getResId("download", "string"))
        setOnClickListener(this)
        setOnLongClickListener(this)
    }

    private fun point(to: String, name: String?) {
        visibility = VISIBLE
        if (to == url) return
        url = to
        fileName = name
        busy(false)
    }

    private fun busy(now: Boolean) {
        isEnabled = !now
        alpha = if (now) BUSY_ALPHA else ALPHA
    }

    override fun onClick(view: View) {
        val from = url ?: return
        // The download keeps this until it's done, longer than the chat may be open.
        val button = WeakReference(this)
        download(context, from, fileName) { now ->
            button.get()?.let { if (it.url == from) it.busy(now) }
        }
    }

    /** Holding it does what holding the media does: the message's menu. */
    override fun onLongClick(view: View): Boolean {
        var above = parent
        while (above is View) {
            if (above.isLongClickable) return above.performLongClick()
            above = above.parent
        }
        return false
    }

    companion object {
        private const val ALPHA = 0.6f
        private const val BUSY_ALPHA = 0.3f
        private const val SIZE_DP = 32
        private const val MARGIN_DP = 8

        /** Smaller media would be mostly button, with nothing left to tap. */
        private const val LEAST_DP = 80

        /**
         * The kinds of media that get the button, none while the fix is off. Media drawn by other fixes (Media groups,
         * Components) asks too.
         */
        @Volatile var shownOn: Set<MediaKind> = emptySet()

        private val buttons: MutableSet<DownloadButton> = Collections.newSetFromMap(WeakHashMap())

        /**
         * Shows the button in [media]'s corner for the file at [url], or hides it when there is none, it's turned off
         * for this [kind], or the media is too small ([width] and [height] in pixels). [name] is the file's name, or null to take it from the link.
         */
        fun show(media: FrameLayout, kind: MediaKind, url: String?, name: String?, width: Int, height: Int) {
            var button: DownloadButton? = null
            var i = media.childCount
            while (--i >= 0 && button == null) button = media.getChildAt(i) as? DownloadButton
            val context = media.context
            val least = ThemeUi.dp(context, LEAST_DP)
            if (kind !in shownOn || url == null || width < least || height < least) {
                button?.visibility = GONE
                return
            }
            if (button == null) {
                button = DownloadButton(context)
                val size = ThemeUi.dp(context, SIZE_DP)
                val params = FrameLayout.LayoutParams(size, size, Gravity.BOTTOM or Gravity.END)
                val margin = ThemeUi.dp(context, MARGIN_DP)
                params.setMargins(margin, margin, margin, margin)
                media.addView(button, params)
                buttons.add(button)
            }
            button.point(url, name)
        }

        /**
         * Downloads [from] the way the viewer's download button does, asking for storage access first when it's needed.
         * [busy] is told when it starts and when it's done, and mustn't hold a view.
         */
        fun download(context: Context, from: String, name: String?, busy: (Boolean) -> Unit) {
            var current: Context? = context
            while (current !is AppActivity && current is ContextWrapper) current = current.baseContext
            val screen = current as? AppActivity ?: OpenActivities.front() as? AppActivity ?: return
            val app = screen.applicationContext
            screen.x.requestMediaDownload {
                busy(true)
                NetworkUtils.downloadFile(
                    app,
                    Uri.parse(from),
                    name,
                    null,
                    { saved ->
                        busy(false)
                        Utils.showToast(app.getString(Utils.getResId("download_file_complete", "string")).replace("!!{fileName}!!", saved))
                    },
                    { _ ->
                        busy(false)
                        Utils.showToast(app.getString(Utils.getResId("download_failed", "string")))
                    },
                )
            }
        }

        fun removeAll() {
            for (button in ArrayList(buttons)) (button.parent as? ViewGroup)?.removeView(button)
            buttons.clear()
        }
    }
}
