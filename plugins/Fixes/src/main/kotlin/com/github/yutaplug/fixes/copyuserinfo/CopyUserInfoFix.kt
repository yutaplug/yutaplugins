package com.github.yutaplug.fixes.copyuserinfo

import android.content.Context
import android.graphics.PorterDuff
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.fragment.app.FragmentActivity
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.stores.StoreStream
import com.discord.widgets.user.usersheet.WidgetUserSheet
import com.discord.widgets.user.usersheet.WidgetUserSheetViewModel
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.ThemeUi
import b.a.a.d.a as UserActionsDialog

/**
 * "Copy User Info" in the ⋮ menu of a profile (`UserActionsDialog`, which gets the user and the channel the profile
 * was opened from). It loads the profile, with the server's profile when that channel is in a server, and opens
 * [CopyInfoSheet]. Your own profile, where Discord hides the ⋮ button, shows it as a copy button that opens the sheet
 * directly.
 */
internal class CopyUserInfoFix :
    Fix(
        "CopyUserInfo",
        "Copy user info",
        "Adds Copy User Info to the ⋮ menu of profiles: copy someone's username, display name, bio, custom status, or their " +
            "profile picture's or banner's link, or download them. Their server nickname, bio, profile picture and " +
            "banner too, when they have them.",
    ) {
    private val rowId = View.generateViewId()

    override fun start(context: Context) {
        patcher.patch(
            UserActionsDialog::class.java.getDeclaredMethod("onViewBound", View::class.java),
            Hook { call ->
                val dialog = call.thisObject as UserActionsDialog
                val root = call.args[0] as View
                val args = dialog.arguments ?: return@Hook
                val userId = args.getLong("com.discord.intent.extra.EXTRA_USER_ID", 0L)
                if (userId == 0L) return@Hook
                val channelId = args.getLong("com.discord.intent.extra.EXTRA_CHANNEL_ID", 0L)
                try {
                    val row = menuRow(root) ?: return@Hook
                    row.setOnClickListener {
                        val activity = dialog.activity
                        dialog.dismiss()
                        if (activity != null) open(activity, userId, channelId)
                    }
                } catch (e: Throwable) {
                    logger.error("Couldn't add Copy User Info", e)
                }
            },
        )
        // Your own profile has no ⋮ button (Discord hides it, as its menu is for other people): it's shown, and opens
        // Copy User Info straight away. After the sheet's view state callback (jadx's invoke2; its real name is
        // invoke), not the private configureUI it calls, which ART can inline.
        val callback = WidgetUserSheet::class.java.classLoader!!
            .loadClass("com.discord.widgets.user.usersheet.WidgetUserSheet\$bindSubscriptions\$1")
        patcher.patch(
            callback.getDeclaredMethod("invoke", WidgetUserSheetViewModel.ViewState::class.java),
            Hook { call ->
                val state = call.args[0] as? WidgetUserSheetViewModel.ViewState.Loaded ?: return@Hook
                if (!state.isMe) return@Hook
                try {
                    val sheet = receiverOf(call.thisObject) as? WidgetUserSheet ?: return@Hook
                    val more = sheet.view?.findViewById<View>(Utils.getResId("user_sheet_more_button", "id")) ?: return@Hook
                    val userId = state.user.id
                    val channelId = sheet.arguments?.getLong("ARG_CHANNEL_ID", 0L) ?: 0L
                    more.visibility = View.VISIBLE
                    if (more.getTag(more.id) == null) (more as? ImageView)?.setImageDrawable(copyButtonIcon(more.context))
                    // Loaded while the sheet opens, so the copy sheet shows as soon as the button is tapped.
                    val ready = more.getTag(more.id) as? Prefetch ?: Prefetch(userId, channelId).also {
                        more.setTag(more.id, it)
                        it.start()
                    }
                    more.contentDescription = "Copy User Info"
                    more.setOnClickListener {
                        val activity = sheet.activity ?: return@setOnClickListener
                        ready.whenLoaded { info -> if (info != null) show(activity, info) else open(activity, userId, channelId) }
                    }
                } catch (e: Throwable) {
                    logger.error("Couldn't add the ⋮ button to your profile", e)
                }
            },
        )
    }

    /** A copy of the menu's Remove Friend row, first after the header. */
    private fun menuRow(root: View): TextView? {
        root.findViewById<TextView>(rowId)?.let { return it }
        val removeId = Utils.getResId("user_actions_dialog_remove_friend_item", "id")
        val anchor = root.findViewById<View>(Utils.getResId("user_actions_dialog_block_item", "id")) ?: return null
        val container = anchor.parent as? ViewGroup ?: return null
        val template = LayoutInflater.from(root.context)
            .inflate(Utils.getResId("user_actions_dialog", "layout"), null) as ViewGroup
        val row = template.findViewById<TextView>(removeId) ?: return null
        (row.parent as ViewGroup).removeView(row)
        row.id = rowId
        row.text = "Copy User Info"
        row.visibility = View.VISIBLE
        row.setCompoundDrawablesRelativeWithIntrinsicBounds(CopyInfoSheet.copyIcon(root.context), null, null, null)
        container.addView(row, container.indexOfChild(anchor))
        return row
    }

    private fun open(activity: FragmentActivity, userId: Long, channelId: Long) {
        val guildId = guildOf(channelId)
        Utils.threadPool.execute {
            val info = try {
                ProfileInfo.load(userId, guildId)
            } catch (e: Throwable) {
                logger.error("Couldn't load the profile", e)
                null
            }
            Utils.mainThread.post {
                if (info == null) {
                    Utils.showToast("Couldn't load their profile")
                } else {
                    show(activity, info)
                }
            }
        }
    }

    private fun guildOf(channelId: Long): Long =
        if (channelId == 0L) 0L else StoreStream.getChannels().getChannel(channelId)?.i() ?: 0L

    private fun show(activity: FragmentActivity, info: ProfileInfo) {
        if (activity.isFinishing || activity.isDestroyed) return
        CopyInfoSheet(info).show(activity.supportFragmentManager, "FixesCopyUserInfo")
    }

    /**
     * Your profile's info, loaded once per profile sheet when it opens (kept in the button's tag, so it goes with the
     * sheet). A tap before it's loaded waits for it; one after a failed load tries again.
     */
    private inner class Prefetch(private val userId: Long, private val channelId: Long) {
        private var loaded = false
        private var info: ProfileInfo? = null
        private var waiting: ((ProfileInfo?) -> Unit)? = null

        fun start() {
            val guildId = guildOf(channelId)
            Utils.threadPool.execute {
                val result = try {
                    ProfileInfo.load(userId, guildId)
                } catch (e: Throwable) {
                    logger.warn("Couldn't load your profile ahead: ${e.message}")
                    null
                }
                Utils.mainThread.post {
                    info = result
                    loaded = true
                    waiting?.invoke(result)
                    waiting = null
                }
            }
        }

        /** Runs [then] now if loaded, or once it is (main thread; only the last tap waits). */
        fun whenLoaded(then: (ProfileInfo?) -> Unit) {
            if (loaded) then(info) else waiting = then
        }
    }

    /**
     * The copy icon in the ⋮ button's style: a see-through dark circle (Discord's `#202225` at half opacity) with the
     * icon in white, about the size of its dots.
     */
    private fun copyButtonIcon(context: Context): Drawable? {
        val glyph = CopyInfoSheet.copyIcon(context)?.mutate() ?: return null
        glyph.setColorFilter(0xffffffff.toInt(), PorterDuff.Mode.SRC_IN)
        val circle = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(0x80202225.toInt())
        }
        val inset = ThemeUi.dp(context, 8)
        return LayerDrawable(arrayOf(circle, InsetDrawable(glyph, inset)))
    }

    /** The object a Kotlin function reference calls (its `receiver`, kept by a superclass). */
    private fun receiverOf(reference: Any): Any? {
        var type: Class<*>? = reference.javaClass
        while (type != null) {
            try {
                return type.getDeclaredField("receiver").apply { isAccessible = true }.get(reference)
            } catch (_: NoSuchFieldException) {
                type = type.superclass
            }
        }
        return null
    }

    override fun stop(context: Context) {}
}
