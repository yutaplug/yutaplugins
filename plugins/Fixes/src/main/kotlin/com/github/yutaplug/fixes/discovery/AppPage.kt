package com.github.yutaplug.fixes.discovery

import android.graphics.Color
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.fragments.SettingsPage
import com.discord.utilities.images.MGImages
import com.discord.utilities.view.text.SimpleDraweeSpanTextView
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.channellist.ChannelListParts
import com.github.yutaplug.fixes.componentsv2.V2Views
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
        MGImages.setRoundingParams(icon, 0f, true, null, null, null)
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
        val about = aboutView()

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
                if (about != null && details.about.isNotEmpty()) {
                    try {
                        about.setDraweeSpanStringBuilder(V2Views.markdown(about.context, details.about, 0L))
                    } catch (e: Throwable) {
                        logger.error("Couldn't show the description as Markdown", e)
                        about.text = details.about
                    }
                    about.visibility = View.VISIBLE
                }
            }
        }
    }

    override fun onDestroyView() {
        open = false
        super.onDestroyView()
    }

    /** The message text view (Markdown, links, emoji), for the description. */
    private fun aboutView(): SimpleDraweeSpanTextView? = try {
        val context = linearLayout.context
        val holder = FrameLayout(context)
        LayoutInflater.from(context).inflate(Utils.getResId("widget_chat_list_adapter_item_text", "layout"), holder, true)
        val text = holder.findViewById<SimpleDraweeSpanTextView>(Utils.getResId("chat_list_adapter_item_text", "id"))
        (text.parent as ViewGroup).removeView(text)
        text.setPadding(0, 0, 0, 0)
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        text.visibility = View.GONE
        linearLayout.addView(
            text,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = ThemeUi.dp(context, 20) },
        )
        text
    } catch (e: Throwable) {
        logger.error("Couldn't add the description", e)
        null
    }

    private fun centered() =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

    private companion object {
        const val ICON_DP = 96
    }
}
