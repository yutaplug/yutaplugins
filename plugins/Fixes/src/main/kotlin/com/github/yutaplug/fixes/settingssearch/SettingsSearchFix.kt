package com.github.yutaplug.fixes.settingssearch

import android.content.Context
import android.graphics.Color
import android.os.Build
import android.text.Editable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.widget.NestedScrollView
import com.discord.utilities.drawable.DrawableCompat
import com.discord.views.SearchInputView
import com.discord.widgets.settings.WidgetSettings
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.ThemeUi
import com.google.android.material.appbar.AppBarLayout
import com.lytefast.flexinput.R
import java.util.WeakHashMap

/**
 * A search box in User Settings, under the profile in the app bar, so it stays while the list scrolls. The matches are in
 * a list of their own that takes the place of Discord's while there's text in the box: Discord's list isn't touched, so
 * its rows, and what plugins and other fixes do with them, stay as they are. Nothing is looked up before something is typed.
 */
internal class SettingsSearchFix :
    Fix(
        "SettingsSearch",
        "Settings search",
        "Adds a search box to User Settings. It finds every row there, also ones added by plugins, the options on " +
            "Discord's own pages, Fixes' options, and plugins with settings by name.",
    ) {
    /** The settings screens with a search box. */
    private val screens = WeakHashMap<View, Boolean>()
    private val options = DiscordOptions()

    override fun start(context: Context) {
        // Also each time the screen comes back to the front, so turning this on applies to the one still open below.
        patcher.patch(
            WidgetSettings::class.java.getDeclaredMethod("onViewBoundOrOnResume"),
            com.aliucord.patcher.Hook { call ->
                val screen = (call.thisObject as WidgetSettings).view as? CoordinatorLayout ?: return@Hook
                try {
                    if (screen.findViewWithTag<View>(BOX_TAG) == null) addTo(screen)
                } catch (e: Throwable) {
                    logger.error("Couldn't add the search box to the settings", e)
                }
            },
        )
    }

    override fun stop(context: Context) {
        for (screen in ArrayList(screens.keys)) {
            if (screen !is CoordinatorLayout) continue
            for (tag in arrayOf(BOX_TAG, RESULTS_TAG)) {
                val view = screen.findViewWithTag<View>(tag) ?: continue
                (view.parent as? ViewGroup)?.removeView(view)
            }
            discordsList(screen)?.visibility = View.VISIBLE
        }
        screens.clear()
        options.forget()
    }

    private fun discordsList(screen: CoordinatorLayout): NestedScrollView? {
        var i = 0
        while (i < screen.childCount) {
            val view = screen.getChildAt(i++)
            if (view is NestedScrollView && view.tag != RESULTS_TAG) return view
        }
        return null
    }

    private fun addTo(screen: CoordinatorLayout) {
        val context = screen.context
        val bar = screen.getChildAt(0) as? AppBarLayout ?: return
        val scroller = discordsList(screen) ?: return
        val list = scroller.getChildAt(0) as? ViewGroup ?: return

        val box = SearchInputView(context, null)
        box.setHint("Search settings")
        val field = box.editText as EditText
        val holder = FrameLayout(context)
        holder.tag = BOX_TAG
        // Takes the focus older Android versions give the first field on a screen.
        holder.isFocusableInTouchMode = true
        val side = ThemeUi.dp(context, 12)
        holder.setPadding(side, ThemeUi.dp(context, 4), side, ThemeUi.dp(context, 8))
        holder.addView(box, FrameLayout.LayoutParams(-1, -2))
        // No scroll flags: it stays when the profile above it scrolls away.
        bar.addView(holder, AppBarLayout.LayoutParams(-1, -2))

        val matches = LinearLayout(context)
        matches.orientation = LinearLayout.VERTICAL
        val results = NestedScrollView(context)
        results.tag = RESULTS_TAG
        results.visibility = View.GONE
        results.addView(matches, FrameLayout.LayoutParams(-1, -2))
        val place = CoordinatorLayout.LayoutParams(-1, -1)
        place.behavior = AppBarLayout.ScrollingViewBehavior()
        screen.addView(results, place)
        screens[screen] = true

        val finder = SettingsFinder(plugin, options, logger)
        val search = Runnable {
            val wanted = field.text.toString().trim()
            if (wanted.isEmpty() || results.parent == null) return@Runnable
            try {
                show(matches, finder.find(list, wanted), wanted, field)
            } catch (e: Throwable) {
                logger.error("Couldn't search the settings", e)
            }
            results.scrollTo(0, 0)
            results.visibility = View.VISIBLE
            scroller.visibility = View.GONE
        }
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}

            override fun afterTextChanged(text: Editable?) {
                val now = text?.toString().orEmpty()
                // Its picture: a cross while there's text to clear.
                box.b(now)
                field.removeCallbacks(search)
                if (now.trim().isNotEmpty()) {
                    // Makes room for the matches above the keyboard.
                    if (results.visibility != View.VISIBLE) bar.setExpanded(false)
                    field.postDelayed(search, PAUSE_MS)
                } else if (results.visibility == View.VISIBLE) {
                    results.visibility = View.GONE
                    matches.removeAllViews()
                    scroller.visibility = View.VISIBLE
                    if (scroller.scrollY == 0) bar.setExpanded(true)
                }
            }
        })
    }

    private fun show(into: LinearLayout, found: List<Match>, wanted: String, field: EditText) {
        val context = into.context
        into.removeAllViews()
        if (found.isEmpty()) {
            val nothing = TextView(context, null, 0, R.i.UiKit_Settings_Item_SubText)
            nothing.text = "Nothing matches \"$wanted\"."
            into.addView(nothing, LinearLayout.LayoutParams(-1, -2))
            return
        }
        val muted = ThemeUi.color(context, "colorTextMuted", Color.GRAY)
        val ripple = TypedValue()
        context.theme.resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)
        for (match in found) {
            val row = TextView(context, null, 0, R.i.UiKit_Settings_Item_Icon)
            row.text = SpannableStringBuilder(match.title).apply {
                if (match.place.isNotEmpty()) {
                    append('\n')
                    val start = length
                    append(match.place)
                    setSpan(RelativeSizeSpan(0.8f), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    setSpan(ForegroundColorSpan(muted), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
            if (ripple.resourceId != 0) row.setBackgroundResource(ripple.resourceId)
            setIcon(row, match.icon)
            row.setOnClickListener {
                val keyboard = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                keyboard.hideSoftInputFromWindow(field.windowToken, 0)
                match.open(it.context)
            }
            into.addView(row, LinearLayout.LayoutParams(-1, -2))
        }
    }

    /** The same icon as the settings row it's from, in a copy, since a drawable can't be in two places. A cog otherwise. */
    private fun setIcon(row: TextView, from: TextView?) {
        val context = row.context
        val shown = from?.let { it.compoundDrawablesRelative[0] ?: it.compoundDrawables[0] }
        val copy = shown?.constantState?.newDrawable(context.resources)?.mutate()
        if (copy != null) {
            row.setCompoundDrawablesRelativeWithIntrinsicBounds(copy, null, null, null)
            if (Build.VERSION.SDK_INT >= 23) from.compoundDrawableTintList?.let { row.compoundDrawableTintList = it }
            return
        }
        val tint = ThemeUi.color(context, "colorInteractiveNormal", Color.LTGRAY)
        val cog = DrawableCompat.getDrawable(context, DiscordOptions.idOf(context, "ic_settings_24dp", "drawable"), tint)
        row.setCompoundDrawablesRelativeWithIntrinsicBounds(cog, null, null, null)
    }

    private companion object {
        const val BOX_TAG = "fixes.settingsSearch"
        const val RESULTS_TAG = "fixes.settingsSearchResults"

        /** How long typing has to pause before it searches. */
        const val PAUSE_MS = 150L
    }
}
