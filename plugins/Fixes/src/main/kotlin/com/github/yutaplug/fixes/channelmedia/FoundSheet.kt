package com.github.yutaplug.fixes.channelmedia

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.view.View
import com.aliucord.Utils
import com.aliucord.widgets.BottomSheet
import com.discord.stores.StoreStream
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.copytoast.CopiedMessage
import com.github.yutaplug.fixes.copyuserinfo.CopyInfoSheet
import com.github.yutaplug.fixes.mediadownload.DownloadButton
import b.a.d.j as Screens

/** What holding a picture, file or link offers. */
internal class FoundSheet(private val found: Found? = null) : BottomSheet() {
    override fun onViewCreated(view: View, bundle: Bundle?) {
        super.onViewCreated(view, bundle)
        // Android brings it back without one, after closing the app in the background.
        val found = found ?: return dismiss()
        val context = requireContext()
        addRow(context, "jump_to_message", "ic_open_in_new_white_24dp") { jump(context, found) }
        found.file?.let { file ->
            addRow(context, "download", "ic_file_download_white_24dp") {
                DownloadButton.download(context, file, found.title.takeIf { found.size >= 0 }) {}
            }
        }
        addRow(context, "copy_link", "ic_copy_24dp") { copy(context, found.link) }
    }

    private fun addRow(context: Context, text: String, icon: String, act: () -> Unit) {
        val label = context.getString(ThemeUi.resourceId(text, "string"))
        addView(
            CopyInfoSheet.menuRow(context, label, CopyInfoSheet.menuIcon(context, icon)) {
                act()
                dismiss()
            },
        )
    }

    private fun copy(context: Context, link: String) {
        try {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("Link", link))
            CopiedMessage.show("Copied link")
        } catch (_: Throwable) {
            Utils.showToast("Couldn't copy it")
        }
    }

    companion object {
        /** Opens the channel at [found]'s message. */
        fun jump(context: Context, found: Found) {
            StoreStream.getMessagesLoader().jumpToMessage(found.message.channelId, found.message.messageId)
            Screens.c(context, false, null, 6)
        }
    }
}
