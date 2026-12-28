package com.github.yutaplug.fixes.audioplayer

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.aliucord.Utils
import com.aliucord.widgets.BottomSheet
import com.github.yutaplug.fixes.copytoast.CopiedMessage
import com.github.yutaplug.fixes.copyuserinfo.CopyInfoSheet

/** What [TrackSheet] shows about an audio file: its whole name, its link, and how to download it. */
internal class Track(val name: String, val url: String, val save: () -> Unit)

/**
 * Opened by holding the time on an audio player: the file's whole name, then Download and Copy Link. It's the sheet
 * Discord shows for a held link (`widget_url_actions`), with its "Open in browser" row turned into Download.
 */
internal class TrackSheet(private val track: Track? = null) : BottomSheet() {
    override fun onViewCreated(view: View, bundle: Bundle?) {
        super.onViewCreated(view, bundle)
        val shown = track
        if (shown == null) {
            // Android brought the sheet back without its file (after the app was closed in the background).
            dismiss()
            return
        }
        val context = requireContext()
        val rows = LayoutInflater.from(context).inflate(Utils.getResId("widget_url_actions", "layout"), null, false) as ViewGroup
        rows.findViewById<TextView>(Utils.getResId("dialog_url_actions_url", "id")).apply {
            // A name like "song.com.mp3" isn't a link.
            autoLinkMask = 0
            text = shown.name
        }
        val copy = rows.findViewById<TextView>(Utils.getResId("dialog_url_actions_copy", "id"))
        copy.setOnClickListener {
            Utils.setClipboard("Audio link", shown.url)
            CopiedMessage.show("Link copied")
            dismiss()
        }
        val download = rows.findViewById<TextView>(Utils.getResId("dialog_url_actions_open", "id"))
        rows.removeView(download)
        rows.addView(download, rows.indexOfChild(copy))
        val label = context.resources.getIdentifier("download", "string", "com.discord")
        download.text = if (label != 0) context.getString(label) else "Download"
        val icon = CopyInfoSheet.menuIcon(context, "ic_file_download_white_24dp")
        download.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, null, null, null)
        download.setOnClickListener {
            shown.save()
            dismiss()
        }
        rows.findViewById<View>(Utils.getResId("dialog_url_actions_share", "id"))?.visibility = View.GONE
        addView(rows)
    }
}
