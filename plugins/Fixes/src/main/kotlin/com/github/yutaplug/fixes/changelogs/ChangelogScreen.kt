package com.github.yutaplug.fixes.changelogs

import android.content.Context
import android.content.Intent
import android.text.Spannable
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.core.widget.NestedScrollView
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.api.PatcherAPI
import com.aliucord.patcher.Hook
import com.aliucord.utils.ChangelogUtils
import com.discord.utilities.view.text.LinkifiedTextView
import com.discord.widgets.changelog.ChangeLogParser
import com.discord.widgets.changelog.WidgetChangeLog
import com.discord.widgets.changelog.`WidgetChangeLog$onViewBound$1`
import com.github.yutaplug.fixes.ThemeUi
import de.robv.android.xposed.XC_MethodHook
import java.lang.ref.WeakReference
import java.util.UUID

/**
 * Makes the changelog screen open right away, whoever opens it (Fixes, Aliucord's plugin cards, the updater).
 *
 * Discord reads the whole changelog before it shows anything, and its parser copies all of the remaining text for every
 * one of its rules at every step, so the time grows with the square of the length: Fixes' own changelog, over 100,000
 * characters, took seconds. Here the screen gets only the first of the changelog's [ChangelogParts], and the next ones
 * are added below it, each in a text of its own, as you scroll towards them.
 *
 * [open] also shows a changelog before all of it is known, like its release dates, which are filled in afterwards.
 * Everything here runs on the main thread.
 */
internal object ChangelogScreen {
    private const val BODY = "INTENT_EXTRA_BODY"
    private const val LATER = "FIXES_CHANGELOG_LATER"

    private val logger = Logger("Fixes/Changelog")

    /** What screens opened with a `finish` are waiting for, by the id in their intent. Only the last few. */
    private val waiting = object : LinkedHashMap<String, Later>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Later>?) = size > 4
    }

    private class Later {
        var body: String? = null
        var pages: WeakReference<Pages>? = null
    }

    fun patch(patcher: PatcherAPI) {
        patcher.patch(
            WidgetChangeLog::class.java.getDeclaredMethod("onViewBound", View::class.java),
            object : XC_MethodHook() {
                /** The changelog of the screen being set up, while its intent has only the first part. */
                private var whole: String? = null

                override fun beforeHookedMethod(param: MethodHookParam) {
                    whole = null
                    val intent = (param.thisObject as WidgetChangeLog).mostRecentIntent
                    val body = intent.getStringExtra(BODY) ?: return
                    val text = waiting[intent.getStringExtra(LATER)]?.body ?: body
                    val first = ChangelogParts.split(text)[0]
                    whole = body
                    intent.putExtra(BODY, first)
                }

                override fun afterHookedMethod(param: MethodHookParam) {
                    val body = whole ?: return
                    whole = null
                    val screen = param.thisObject as WidgetChangeLog
                    // The screen is set up again from the same intent after a rotation.
                    val intent = screen.mostRecentIntent.putExtra(BODY, body)
                    if (param.throwable != null) return
                    try {
                        val later = waiting[intent.getStringExtra(LATER)]
                        val parts = ChangelogParts.split(later?.body ?: body)
                        if (parts.size == 1 && later == null) return
                        val pages = Pages(screen, param.args[0] as View, parts)
                        later?.pages = WeakReference(pages)
                    } catch (e: Throwable) {
                        logger.error("Couldn't show the rest of a changelog", e)
                    }
                }
            },
        )
        for (method in ChangeLogParser::class.java.declaredMethods) {
            if (method.name != "parse") continue
            patcher.patch(
                method,
                Hook { call ->
                    val text = call.result as? Spannable ?: return@Hook
                    try {
                        ChangelogVersions.enlarge(text)
                    } catch (e: Throwable) {
                        logger.error("Couldn't make a changelog's versions bigger", e)
                    }
                    try {
                        ChangelogGaps.add(call.args[0] as Context, text, ChangelogVersions.placesIn(text))
                    } catch (e: Throwable) {
                        logger.error("Couldn't add space to a changelog", e)
                    }
                },
            )
        }
    }

    /**
     * Opens the changelog screen with [body]. [finish] is then run off the main thread, and what it returns takes the
     * place of [body] (null leaves it as it is).
     */
    fun open(
        context: Context,
        title: String,
        media: String?,
        body: String,
        footer: Array<ChangelogUtils.FooterAction>,
        finish: () -> String?,
    ) {
        val id = UUID.randomUUID().toString()
        val later = Later()
        waiting[id] = later
        val intent = Intent()
            .putExtra("INTENT_EXTRA_VERSION", title)
            .putExtra("INTENT_EXTRA_REVISION", "1")
            .putExtra("INTENT_EXTRA_VIDEO", media)
            .putExtra(BODY, body)
            .putExtra("INTENT_EXTRA_FOOTER_ACTIONS", footer)
            .putExtra(LATER, id)
        Utils.openPage(context, WidgetChangeLog::class.java, intent)
        Utils.threadPool.execute {
            val finished = try {
                finish()
            } catch (e: Throwable) {
                logger.error("Couldn't finish a changelog", e)
                null
            }
            if (finished == null || finished == body) return@execute
            Utils.mainThread.post {
                later.body = finished
                try {
                    later.pages?.get()?.replace(ChangelogParts.split(finished))
                } catch (e: Throwable) {
                    logger.error("Couldn't update a changelog", e)
                }
            }
        }
    }

    /** The texts of one open changelog screen, which already shows the first of [parts]. Its views keep this alive. */
    private class Pages(screen: WidgetChangeLog, root: View, private var parts: List<String>) {
        private val first: LinkifiedTextView = root.findViewById(ThemeUi.resourceId("change_log_body", "id"))
        private val scroll: NestedScrollView = root.findViewById(ThemeUi.resourceId("change_log_scrollview", "id"))
        private val content = first.parent as LinearLayout
        private val onLink = `WidgetChangeLog$onViewBound$1`(screen)
        private val shown = arrayListOf(first)
        private val fill = Runnable { addNext() }

        init {
            // After each layout, also the one with the part that was just added, until there's enough below the screen.
            content.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> check() }
            scroll.viewTreeObserver.addOnScrollChangedListener { check() }
        }

        private fun needsMore(): Boolean =
            shown.size < parts.size && content.height - scroll.scrollY - scroll.height < scroll.height * 2

        private fun check() {
            if (!needsMore()) return
            content.removeCallbacks(fill)
            content.post(fill)
        }

        private fun addNext() {
            // With a layout still to come, the height is the one without the last part.
            if (content.isLayoutRequested || !needsMore()) return
            try {
                val text = copyOfFirst()
                render(text, parts[shown.size])
                content.addView(text, content.indexOfChild(shown[shown.size - 1]) + 1)
                shown.add(text)
            } catch (e: Throwable) {
                logger.error("Couldn't show the next part of a changelog", e)
                parts = parts.subList(0, shown.size)
            }
        }

        fun replace(newParts: List<String>) {
            var place = shown.size - 1
            while (place >= 0) {
                if (place >= newParts.size) {
                    content.removeView(shown.removeAt(place))
                } else if (parts[place] != newParts[place]) {
                    render(shown[place], newParts[place])
                }
                place--
            }
            parts = newParts
            check()
        }

        private fun render(view: LinkifiedTextView, text: String) {
            val parsed = ChangeLogParser.INSTANCE.parse(view.context, text, false, onLink)
            view.setDraweeSpanStringBuilder(parsed)
            if (view === first) return
            // ChangelogGaps leaves no space above a text's first line, which only the first part should start without.
            val above = if (0 in ChangelogVersions.placesIn(parsed)) ChangelogGaps.aboveVersion(view.context) else 0
            view.setPaddingRelative(view.paddingStart, above, view.paddingEnd, 0)
        }

        private fun copyOfFirst() = LinkifiedTextView(first.context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_PX, first.textSize)
            setTextColor(first.textColors)
            setLinkTextColor(first.linkTextColors)
            typeface = first.typeface
            letterSpacing = first.letterSpacing
            setLineSpacing(first.lineSpacingExtra, first.lineSpacingMultiplier)
            // The lines are as far apart as within one text.
            includeFontPadding = false
            setPaddingRelative(first.paddingStart, 0, first.paddingEnd, 0)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
    }
}
