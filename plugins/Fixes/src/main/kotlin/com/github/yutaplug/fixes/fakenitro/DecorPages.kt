package com.github.yutaplug.fixes.fakenitro

import android.content.Context
import android.text.TextUtils
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.fragments.ConfirmDialog
import com.aliucord.fragments.SettingsPage
import com.discord.stores.StoreStream
import com.discord.utilities.icon.IconUtils
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.FixOptionsPage
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.channellist.ChannelListParts
import com.github.yutaplug.fixes.serverlinks.ServerPages

private val logger = Logger("Fixes/Decor")

/** Decor's sets of decorations, each a row that opens a [DecorSetPage], after yours. Needs you to be signed in. */
internal class DecorPage : SettingsPage() {
    private var open = false

    override fun onViewBound(view: View) {
        super.onViewBound(view)
        open = true
        ServerPages.prepare(linearLayout)
        setActionBarTitle("Your Decor decoration")
        setActionBarSubtitle("Fixes")
        val status = ServerPages.note(linearLayout.context, "Loading the decorations…")
        addView(status)
        ServerPages.load(
            { DecorAccount.yours() to DecorAccount.sets() },
            { (yours, sets) ->
                if (open) {
                    status.text = "Pick a set, then tap a decoration to wear it. Everyone who uses Decor sees it. " +
                        "One from Discord is shown instead if you have it."
                    show(yours, sets)
                }
            },
            { e ->
                logger.warn("Couldn't load Decor's decorations: $e")
                if (open) status.text = "Couldn't load the decorations: ${e.message}"
            },
        )
    }

    override fun onDestroyView() {
        open = false
        super.onDestroyView()
    }

    private fun show(yours: List<Decoration>, sets: List<DecorationSet>) {
        row("Wear none", "") { wear(it, null) }
        if (yours.isNotEmpty()) addSet(DecorationSet("Sent in by you", "", yours))
        for (set in sets) if (set.decorations.isNotEmpty()) addSet(set)
        row("Sign out of Decor", "") {
            DecorAccount.signOut()
            Utils.showToast("Signed out. Your decoration stays")
            ChannelListParts.activityOf(it)?.onBackPressed()
        }
    }

    private fun addSet(set: DecorationSet) = row(set.name, set.decorations.size.toString()) {
        Utils.openPageWithProxy(it, DecorSetPage(set))
    }

    private fun row(title: String, shows: String, action: (Context) -> Unit) {
        val context = linearLayout.context
        val (row, value) = FixOptionsPage.makeValueRow(context, title) { action(context) }
        value.text = shows
        addView(row)
    }
}

/** One set's decorations in a grid, each shown on your avatar. The largest has about 50. */
internal class DecorSetPage(private val set: DecorationSet) : SettingsPage() {
    override fun onViewBound(view: View) {
        super.onViewBound(view)
        ServerPages.prepare(linearLayout)
        setActionBarTitle(set.name)
        setActionBarSubtitle("Your Decor decoration")
        val context = linearLayout.context
        if (set.description.isNotEmpty()) addView(ServerPages.note(context, set.description))
        val metrics = context.resources.displayMetrics
        val columns = Math.max(3, (metrics.widthPixels / metrics.density / CELL_DP).toInt())
        val avatar = IconUtils.getForUser(StoreStream.getUsers().me, false, 128)
        var line: LinearLayout? = null
        for ((place, decoration) in set.decorations.withIndex()) {
            if (place % columns == 0) line = LinearLayout(context).apply { weightSum = columns.toFloat() }.also { addView(it) }
            line!!.addView(cell(context, decoration, avatar), LinearLayout.LayoutParams(0, -2, 1f))
        }
    }

    private fun cell(context: Context, decoration: Decoration, avatar: String): View {
        val images = FrameLayout(context)
        // Discord's own round avatar, taken out of its layout.
        val copy = LayoutInflater.from(context).inflate(Utils.getResId("view_user_summary_item", "layout"), null)
        val face = copy.findViewById<SimpleDraweeView>(Utils.getResId("avatar", "id"))
        (face.parent as ViewGroup).removeView(face)
        IconUtils.setIcon(face, avatar)
        val size = ThemeUi.dp(context, 72)
        val inner = ThemeUi.dp(context, 60)
        images.addView(face, FrameLayout.LayoutParams(inner, inner, Gravity.CENTER))
        val over = SimpleDraweeView(context)
        IconUtils.setIcon(over, DecorFix.addressOf(decoration.hash))
        images.addView(over, FrameLayout.LayoutParams(size, size, Gravity.CENTER))

        val name = ServerPages.note(
            context,
            when {
                decoration.waiting -> "Waiting for Decor"
                decoration.animated -> "${decoration.name} (moves)"
                else -> decoration.name
            }.trim(),
        ).apply {
            val side = ThemeUi.dp(context, 4)
            setPadding(side, side, side, side)
            gravity = Gravity.CENTER_HORIZONTAL
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            val space = ThemeUi.dp(context, 8)
            setPadding(0, space, 0, space)
            addView(images, LinearLayout.LayoutParams(size, size))
            addView(name, LinearLayout.LayoutParams(-1, -2))
            contentDescription = name.text
            setOnClickListener {
                if (decoration.waiting) Utils.showToast("Decor hasn't accepted this one yet") else wear(context, decoration)
            }
        }
    }

    private companion object {
        const val CELL_DP = 92
    }
}

private fun wear(context: Context, decoration: Decoration?) {
    val me = StoreStream.getUsers().me.id
    ServerPages.load(
        { DecorAccount.wear(decoration) },
        {
            DecorFix.changed(me, decoration?.asset)
            Utils.showToast(if (decoration == null) "You're not wearing a decoration now" else "You're wearing ${if (decoration.name.isEmpty()) "it" else decoration.name} now")
        },
        { e ->
            logger.warn("Couldn't change the decoration: $e")
            Utils.showToast("Couldn't change it: ${e.message}")
            if (e is DecorAccount.SignedOut) ChannelListParts.activityOf(context)?.onBackPressed()
        },
    )
}

/** Opens [DecorPage], after asking to sign in when that's needed. */
internal fun openDecor(context: Context) {
    if (DecorAccount.signedIn) {
        Utils.openPageWithProxy(context, DecorPage())
        return
    }
    val activity = ChannelListParts.activityOf(context) ?: return
    val dialog = ConfirmDialog()
    dialog
        .setTitle("Sign in to Decor?")
        .setDescription(
            "This adds Decor to your Discord account's authorized apps. It can see your username and avatar, and " +
                "nothing else. You can remove it later in Discord's settings, under Authorized Apps.",
        )
        .setOnOkListener {
            dialog.dismiss()
            Utils.showToast("Signing in…")
            DecorAccount.signIn(activity) { error ->
                if (error != null) {
                    Utils.showToast(error)
                } else if (!activity.isFinishing) {
                    Utils.openPageWithProxy(activity, DecorPage())
                }
            }
        }
        .show(activity.supportFragmentManager, "FixesDecorSignIn")
}
