package com.github.yutaplug.fixes.accounts

import android.content.Context
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.aliucord.Utils
import com.aliucord.fragments.ConfirmDialog
import com.aliucord.widgets.BottomSheet
import com.discord.stores.StoreStream
import com.discord.utilities.images.MGImages
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.squareavatars.AvatarPlace
import com.github.yutaplug.fixes.squareavatars.AvatarShape
import com.lytefast.flexinput.R

/**
 * The account switcher: your saved accounts as Discord's friend rows (the current one marked), tap one to switch
 * to it and hold one to remove it, then "Add Account". On the login screen ([loggedOut]) there's no current
 * account and no Add Account (that's the screen itself).
 */
internal class AccountsSheet(private val fix: AccountSwitcherFix, private val loggedOut: Boolean) : BottomSheet() {
    override fun onViewCreated(view: View, bundle: Bundle?) {
        super.onViewCreated(view, bundle)
        val context = requireContext()
        addView(
            TextView(context, null, 0, R.i.UiKit_Settings_Item_Header).apply {
                text = "Accounts"
                setPaddingRelative(paddingStart, paddingTop, paddingEnd, 0)
            },
        )
        // By token: the store's user is still the previous account's until READY.
        val currentToken = if (loggedOut) null else SavedAccounts.currentToken()
        for (account in SavedAccounts.all()) addView(accountRow(context, account, account.token == currentToken))
        if (!loggedOut) {
            addView(actionRow(context, "Add Account") { fix.addAccount(requireActivity()) })
        }
    }

    /** Discord's friend row: avatar, name, and a line under it (status, call and chat buttons hidden). */
    private fun accountRow(context: Context, account: SavedAccount, current: Boolean): View {
        val row = LayoutInflater.from(context).inflate(Utils.getResId("widget_friends_list_adapter_item_friend", "layout"), null)
        fun <T : View> find(name: String): T? = row.findViewById(Utils.getResId(name, "id"))
        find<SimpleDraweeView>("friends_list_item_avatar")?.let {
            AvatarShape.apply(it, AvatarPlace.ELSEWHERE)
            MGImages.setImage(it, account.avatarUrl)
        }
        find<View>("friends_list_item_status")?.visibility = View.GONE
        find<View>("friends_list_item_buttons_wrap")?.visibility = View.GONE
        find<TextView>("friends_list_item_name")?.text = account.name
        find<TextView>("friends_list_item_activity")?.apply {
            visibility = View.VISIBLE
            text = if (current) "Current account" else account.username
        }
        row.isClickable = true
        if (!current) {
            row.setOnClickListener {
                dismiss()
                fix.switchTo(requireActivity(), account)
            }
            row.setOnLongClickListener {
                val dialog = ConfirmDialog()
                dialog.setTitle("Remove ${account.name}?")
                    .setDescription("It's removed from the account switcher only; you stay logged in to it elsewhere.")
                    .setIsDangerous(true)
                    .setOnOkListener {
                        dialog.dismiss()
                        SavedAccounts.remove(account.id)
                        dismiss()
                    }
                    .show(parentFragmentManager, "FixesRemoveAccount")
                true
            }
        }
        return row
    }

    /** A copy of the message menu's Reply row, with the add icon for the theme. */
    private fun actionRow(context: Context, label: String, click: () -> Unit): View {
        val template = LayoutInflater.from(context).inflate(Utils.getResId("widget_chat_list_actions", "layout"), null) as ViewGroup
        val row = template.findViewById<TextView>(Utils.getResId("dialog_chat_actions_reply", "id"))
        (row.parent as ViewGroup).removeView(row)
        row.id = View.generateViewId()
        row.text = label
        // Discord's per-theme 60% icons, like the menu's own.
        val light = StoreStream.getUserSettingsSystem().theme == "light"
        val icon = Utils.getResId(if (light) "ic_add_circle_outline_grey_a60_24dp" else "ic_add_circle_outline_white_a60_24dp", "drawable")
        row.setCompoundDrawablesRelativeWithIntrinsicBounds(if (icon != 0) ContextCompat.getDrawable(context, icon) else null, null, null, null)
        row.setOnClickListener {
            dismiss()
            click()
        }
        return row
    }

    companion object {
        private const val TAG = "FixesAccounts"

        fun show(fix: AccountSwitcherFix, manager: androidx.fragment.app.FragmentManager, loggedOut: Boolean) {
            if (manager.findFragmentByTag(TAG) != null) return
            AccountsSheet(fix, loggedOut).show(manager, TAG)
        }
    }
}
