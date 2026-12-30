package com.github.yutaplug.fixes.copyuserinfo

import android.app.DownloadManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.widgets.BottomSheet
import com.discord.stores.StoreStream
import com.discord.utilities.images.MGImages
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.copytoast.CopiedMessage
import com.github.yutaplug.fixes.squareavatars.AvatarShape

/**
 * The Copy User Info sheet: Discord's own profile ⋮ menu (`user_actions_dialog`), with its avatar and name at the
 * top and its rows turned into copy and download rows. Server profile rows follow when they have one in the server
 * the profile was opened from.
 */
internal class CopyInfoSheet(private val info: ProfileInfo? = null) : BottomSheet() {
    private val logger = Logger("Fixes/CopyUserInfo")

    override fun onViewCreated(view: View, bundle: Bundle?) {
        super.onViewCreated(view, bundle)
        val profile = info
        if (profile == null) {
            // Android brought the sheet back without its profile (after the app was closed in the background).
            dismiss()
            return
        }
        val context = requireContext()
        val menu = inflateMenu(context) ?: return
        val header = menu.findViewById<View>(Utils.getResId("user_actions_dialog_avatar", "id"))?.parent as? View
        menu.findViewById<SimpleDraweeView>(Utils.getResId("user_actions_dialog_avatar", "id"))
            ?.also(AvatarShape::apply)?.let { MGImages.setImage(it, profile.avatarUrl) }
        menu.findViewById<TextView>(Utils.getResId("user_actions_dialog_user_name", "id"))?.text = profile.name
        // Discord's rows are taken out: they become the template for this sheet's own.
        for (name in listOf("user_actions_dialog_block_item", "user_actions_dialog_unblock_item", "user_actions_dialog_remove_friend_item")) {
            menu.findViewById<View>(Utils.getResId(name, "id"))?.let { (it.parent as ViewGroup).removeView(it) }
        }
        val rows = (header?.parent as? ViewGroup) ?: menu
        addRows(context, rows, profile)
        addView(menu)
    }

    private fun inflateMenu(context: Context): ViewGroup? = try {
        LayoutInflater.from(context).inflate(Utils.getResId("user_actions_dialog", "layout"), null) as ViewGroup
    } catch (e: Throwable) {
        logger.error("Couldn't build the sheet", e)
        dismiss()
        null
    }

    private fun addRows(context: Context, rows: ViewGroup, profile: ProfileInfo) {
        fun copy(label: String, value: String?) {
            if (value != null) rows.addView(row(context, "Copy $label", COPY_ICON) { copyText(context, label, value) })
        }
        fun download(label: String, url: String?, fileStem: String) {
            if (url != null) rows.addView(row(context, "Download $label", DOWNLOAD_ICON) { download(context, url, fileStem) })
        }
        val stem = UNSAFE_NAME.matcher(profile.username).replaceAll("_")
        copy("Username", profile.username)
        copy("Display Name", profile.displayName)
        copy("Bio", profile.bio)
        copy("Status", CustomStatus.of(profile.userId))
        copy("Profile Picture URL", profile.avatarUrl)
        if (profile.hasAvatar) download("Profile Picture", profile.avatarUrl, "$stem-avatar")
        copy("Banner URL", profile.bannerUrl)
        download("Banner", profile.bannerUrl, "$stem-banner")
        if (!profile.hasServerProfile) return
        copy("Server Nickname", profile.nickname)
        copy("Server Bio", profile.guildBio)
        copy("Server Profile Picture URL", profile.guildAvatarUrl)
        download("Server Profile Picture", profile.guildAvatarUrl, "$stem-server-avatar")
        copy("Server Banner URL", profile.guildBannerUrl)
        download("Server Banner", profile.guildBannerUrl, "$stem-server-banner")
    }

    private fun row(context: Context, label: String, iconName: String, click: () -> Unit): View =
        menuRow(context, label, menuIcon(context, iconName)) {
            click()
            dismiss()
        }

    private fun copyText(context: Context, label: String, value: String) {
        try {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText(label, value))
            CopiedMessage.show("Copied ${label.lowercase()}")
        } catch (e: Throwable) {
            logger.error("Couldn't copy", e)
            Utils.showToast("Couldn't copy it")
        }
    }

    private fun download(context: Context, url: String, stem: String) {
        try {
            val name = stem + if (url.contains(".gif")) ".gif" else ".png"
            val request = DownloadManager.Request(Uri.parse(url))
                .setTitle(name)
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
            (context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(request)
            Utils.showToast("Downloading to Downloads/$name")
        } catch (e: Throwable) {
            logger.error("Couldn't download", e)
            Utils.showToast("Couldn't download it")
        }
    }

    companion object {
        private const val COPY_ICON = "ic_copy_24dp"
        private const val DOWNLOAD_ICON = "ic_file_download_white_24dp"

        /** Characters left out of downloaded files' names. */
        private val UNSAFE_NAME = java.util.regex.Pattern.compile("[^A-Za-z0-9._-]")

        /**
         * [name] in the color of the ⋮ menu's own icons, which are per-theme drawables: white at 60% in the dark
         * themes, #4f545c at 60% in the light one.
         */
        fun menuIcon(context: Context, name: String): Drawable? {
            val id = Utils.getResId(name, "drawable")
            if (id == 0) return null
            val icon = ContextCompat.getDrawable(context, id)?.mutate() ?: return null
            val light = try {
                StoreStream.getUserSettingsSystem().theme == "light"
            } catch (_: Throwable) {
                false
            }
            icon.setTint(if (light) 0x994f545c.toInt() else 0x99ffffff.toInt())
            return icon
        }

        fun copyIcon(context: Context): Drawable? = menuIcon(context, COPY_ICON)

        /** A copy of the ⋮ menu's Remove Friend row, with [label] and [icon] (a [menuIcon], to match that menu's own). */
        fun menuRow(context: Context, label: String, icon: Drawable?, click: () -> Unit): View {
            val menu = LayoutInflater.from(context).inflate(Utils.getResId("user_actions_dialog", "layout"), null) as ViewGroup
            val row = menu.findViewById<TextView>(Utils.getResId("user_actions_dialog_remove_friend_item", "id"))
            (row.parent as ViewGroup).removeView(row)
            row.id = View.generateViewId()
            row.text = label
            row.visibility = View.VISIBLE
            row.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, null, null, null)
            row.setOnClickListener { click() }
            return row
        }
    }
}
