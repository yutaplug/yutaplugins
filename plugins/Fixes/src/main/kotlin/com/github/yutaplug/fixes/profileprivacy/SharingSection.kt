package com.github.yutaplug.fixes.profileprivacy

import android.annotation.SuppressLint
import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.aliucord.Logger
import com.aliucord.Utils
import com.discord.stores.StoreStream
import com.discord.views.CheckedSetting
import com.github.yutaplug.fixes.PreloadedSettings
import com.github.yutaplug.fixes.ThemeUi
import com.lytefast.flexinput.R

/** Newer Discord's "Share my full profile with" in Privacy & Safety. Greyed out until the account's choice is known. */
@SuppressLint("ViewConstructor", "SetTextI18n")
internal class SharingSection(context: Context, private val logger: Logger) : LinearLayout(context) {
    private val audiences = LinkedHashMap<Audience, CheckedSetting>()
    private val tellFriends: CheckedSetting

    /** What the account has, once read. */
    private var saved: ProfileSharing? = null

    /** What was picked and isn't sent yet. */
    private var picked = NOTHING
    private var sending = false

    /** The rows are being set, not tapped. */
    private var filling = false
    private val sendLater = Runnable { send() }

    init {
        orientation = VERTICAL
        layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        addView(TextView(context, null, 0, R.i.UiKit_Settings_Item_Header).apply { text = "Share my full profile with" })
        for (audience in Audience.values()) {
            val row = Utils.createCheckedSetting(context, CheckedSetting.ViewType.RADIO, audience.title, audience.description)
            row.setOnCheckedListener { on ->
                if (filling) return@setOnCheckedListener
                // The one that's picked can't be turned off, only another one picked.
                if (on) pick(ProfileSharing(audience, picked.tellFriends)) else fill()
            }
            audiences[audience] = row
            addView(row)
        }
        addView(
            TextView(context, null, 0, R.i.UiKit_Settings_Item_SubText).apply {
                text = "Control who can see your profile info, like your bio and connected accounts."
            },
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        tellFriends = Utils.createCheckedSetting(
            context,
            CheckedSetting.ViewType.SWITCH,
            "Share when I update my profile",
            "Allow friends to receive a push notification when you update your profile.",
        )
        tellFriends.setOnCheckedListener { on -> if (!filling) pick(ProfileSharing(picked.audience, on)) }
        addView(tellFriends)
        addView(
            View(context, null, 0, R.i.UiKit_Settings_Divider),
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ThemeUi.dp(context, 1)),
        )
        fill()
    }

    /** Reads what the account has: it can be changed on another device too. */
    fun load() {
        if (sending) return
        Utils.threadPool.execute {
            val now = try {
                ProfileSharing.of(PreloadedSettings.get())
            } catch (e: Throwable) {
                logger.warn("Couldn't read who sees your full profile", e)
                null
            }
            Utils.mainThread.post {
                if (now == null) {
                    if (saved == null) Utils.showToast("Couldn't load who sees your full profile")
                } else if (!sending) {
                    saved = now
                    fill()
                }
            }
        }
    }

    private fun pick(change: ProfileSharing) {
        if (saved == null) return
        picked = change
        fill()
        // Changes made one after another go out together.
        Utils.mainThread.removeCallbacks(sendLater)
        Utils.mainThread.postDelayed(sendLater, SEND_DELAY_MS)
    }

    private fun send() {
        if (sending || picked.isEmpty) return
        val change = picked
        val account = myId()
        sending = true
        Utils.threadPool.execute {
            var problem: String? = null
            val now = try {
                if (myId() != account) throw IllegalStateException("you switched accounts")
                ProfileSharing.of(PreloadedSettings.update { change.changeTo(it) })
            } catch (e: Throwable) {
                logger.warn("Couldn't save who sees your full profile", e)
                problem = e.message
                null
            }
            // Discord can also accept a change and keep the old choice.
            if (now != null && !change.isIn(now)) problem = "Discord kept your old choice"
            Utils.mainThread.post {
                sending = false
                if (now != null) saved = now
                // Picked again meanwhile: that still goes out.
                picked = ProfileSharing(
                    picked.audience.takeIf { it != change.audience },
                    picked.tellFriends.takeIf { it != change.tellFriends },
                )
                if (problem != null || now == null) Utils.showToast("Couldn't save: ${problem ?: "unknown error"}", true)
                fill()
                send()
            }
        }
    }

    private fun fill() {
        filling = true
        try {
            val audience = picked.audience ?: saved?.audience
            for ((which, row) in audiences) {
                row.isChecked = which == audience
                enable(row)
            }
            tellFriends.isChecked = picked.tellFriends ?: saved?.tellFriends ?: false
            enable(tellFriends)
        } finally {
            filling = false
        }
    }

    private fun enable(row: View) {
        val on = saved != null
        row.alpha = if (on) 1f else 0.5f
        setEnabled(row, on)
    }

    /** A row's button has to be turned off too, not only the row. */
    private fun setEnabled(view: View, on: Boolean) {
        view.isEnabled = on
        if (view !is ViewGroup) return
        var at = 0
        while (at < view.childCount) setEnabled(view.getChildAt(at++), on)
    }

    private fun myId(): Long = StoreStream.getUsers().me?.id ?: 0L

    private companion object {
        const val SEND_DELAY_MS = 500L
        val NOTHING = ProfileSharing(null, null)
    }
}
