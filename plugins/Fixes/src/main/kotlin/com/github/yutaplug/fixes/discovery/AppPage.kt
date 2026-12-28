package com.github.yutaplug.fixes.discovery

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.fragments.SettingsPage
import com.discord.utilities.images.MGImages
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.RoundPicture
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.channellist.ChannelListParts
import com.github.yutaplug.fixes.updater.UpdaterUi
import com.lytefast.flexinput.R

/**
 * An app's page from Discover's Apps tab, like newer Discord: its icon and name, "Verified app" when it is, Add App,
 * and the directory's long description in Markdown (as a message shows it).
 *
 * Run by Aliucord's page proxy: never checks isAdded or view, and shows dialogs on the activity (see CLAUDE.md).
 */
internal class AppPage(private val listed: ListedApp) : SettingsPage() {
    private val logger = Logger("Fixes/ServerDiscovery")

    @Volatile private var open = false

    override fun onViewBound(view: View) {
        super.onViewBound(view)
        open = true
        setActionBarTitle(listed.name)
        val context = linearLayout.context
        linearLayout.setBackgroundColor(ThemeUi.color(context, "colorBackgroundPrimary", Color.DKGRAY))
        val side = ThemeUi.dp(context, 16)
        linearLayout.setPadding(side, ThemeUi.dp(context, 24), side, side)

        val icon = SimpleDraweeView(context)
        RoundPicture.apply(icon)
        listed.iconUrl?.let { MGImages.setImage(icon, it) }
        val size = ThemeUi.dp(context, ICON_DP)
        icon.layoutParams = LinearLayout.LayoutParams(size, size).apply { gravity = Gravity.CENTER_HORIZONTAL }
        linearLayout.addView(icon)

        linearLayout.addView(
            TextView(context, null, 0, R.i.UiKit_TextView_H1_Bold).apply {
                text = listed.name
                gravity = Gravity.CENTER
            },
            centered().apply { topMargin = ThemeUi.dp(context, 12) },
        )
        val verified = TextView(context, null, 0, R.i.UiKit_TextView_Subtext).apply {
            text = "Verified app"
            gravity = Gravity.CENTER
            visibility = View.GONE
        }
        linearLayout.addView(verified, centered().apply { topMargin = ThemeUi.dp(context, 4) })

        val add = UpdaterUi.button(context, "Add App", UpdaterUi.Kind.PRIMARY) {}.apply { visibility = View.GONE }
        linearLayout.addView(
            add,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ThemeUi.dp(context, 44)).apply { topMargin = ThemeUi.dp(context, 20) },
        )
        val status = TextView(context, null, 0, R.i.UiKit_Settings_Item_SubText).apply {
            text = "Loading…"
            gravity = Gravity.CENTER
        }
        addView(status)
        val about = AppAbout.addTo(linearLayout, logger)

        Utils.threadPool.execute {
            val details = try {
                AppDirectory.details(listed.id)
            } catch (e: Throwable) {
                logger.warn("Couldn't load ${listed.name}'s page: $e")
                Utils.mainThread.post { if (open) status.text = "Couldn't load this app: ${e.message}" }
                return@execute
            }
            Utils.mainThread.post {
                if (!open) return@post
                status.visibility = View.GONE
                if (details.verified) verified.visibility = View.VISIBLE
                if (AppInstall.canAdd(details)) {
                    add.visibility = View.VISIBLE
                    add.setOnClickListener { ChannelListParts.activityOf(linearLayout.context)?.let { AppInstall.start(it, details) } }
                }
                if (about != null && details.about.isNotEmpty()) AppAbout.show(about, details.about, logger)
            }
        }
    }

    override fun onDestroyView() {
        open = false
        super.onDestroyView()
    }

    private fun centered() =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

    private companion object {
        const val ICON_DP = 96
    }
}
