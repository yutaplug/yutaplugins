package com.github.yutaplug.fixes.onboarding

import android.content.Context
import android.graphics.Color
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.fragments.SettingsPage
import com.discord.stores.StoreStream
import com.discord.views.SearchInputView
import com.github.yutaplug.fixes.SegmentedTabs
import com.github.yutaplug.fixes.ThemeUi
import com.google.android.material.appbar.AppBarLayout
import com.lytefast.flexinput.R

/**
 * Browse Channels, or Channels & Roles in servers with onboarding questions: the questions on a Customize tab, the
 * channels on All Channels. Answers are saved a moment after the last one is picked.
 *
 * Run by Aliucord's page proxy: keeps its own [open] flag (see CLAUDE.md).
 */
internal class ChannelsPage(private val guildId: Long, private val startOnChannels: Boolean = false) : SettingsPage() {
    private val logger = Logger("Fixes/Onboarding")

    private var open = false
    private var browser: ChannelBrowser? = null
    private var searchBox: SearchInputView? = null

    private var customize: LinearLayout? = null
    private var onboarding: ServerOnboarding? = null
    private var cards: QuestionCards? = null

    /** The answers Discord has. */
    private var saved: Set<Long> = emptySet()
    private var saving = false
    private val saveLater = Runnable { saveAnswers() }

    override fun onViewBound(view: View) {
        super.onViewBound(view)
        open = true
        val context = linearLayout.context
        val background = ThemeUi.color(context, "colorBackgroundPrimary", Color.DKGRAY)
        linearLayout.setBackgroundColor(background)
        linearLayout.setPadding(0, ThemeUi.dp(context, 4), 0, ThemeUi.dp(context, 8))
        val fix = OnboardingFix.current
        val guild = StoreStream.getGuilds().getGuild(guildId)
        if (fix == null || guild == null) {
            setActionBarTitle("Browse Channels")
            addView(note(context, "This server's channels can't be shown right now."))
            return
        }
        setActionBarTitle(ServerChannels.pageTitle(guild))

        val pinned = pinnedArea(context, background)
        val channels = ChannelBrowser(context, guildId, fix) { open }
        browser = channels
        fix.followed.onTakenBack = { if (open) channels.refresh() }
        searchBox = searchBox(context) { channels.search(it) }

        val questions = ServerChannels.hasQuestions(guild)
        val tabs = if (questions) SegmentedTabs.make(context, listOf("Customize", "All Channels")) else null
        if (questions) {
            val holder = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            customize = holder
            addView(holder)
            loadQuestions(holder)
        }
        if (tabs != null) {
            val side = ThemeUi.dp(context, 12)
            tabs.setOnSegmentSelectedChangeListener { index ->
                tabs.setSelectedIndex(index)
                showTab(index == 1)
            }
            tabs.a(if (startOnChannels) 1 else 0)
            pinned.addView(
                tabs,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { setMargins(side, ThemeUi.dp(context, 4), side, ThemeUi.dp(context, 8)) },
            )
        }
        searchBox?.let { pinned.addView(it) }
        addView(channels.view)
        if (tabs != null) showTab(startOnChannels)
    }

    override fun onDestroyView() {
        open = false
        Utils.mainThread.removeCallbacks(saveLater)
        saveAnswers()
        OnboardingFix.current?.followed?.onTakenBack = null
        browser = null
        super.onDestroyView()
    }

    private fun showTab(channels: Boolean) {
        val shown = if (channels) View.VISIBLE else View.GONE
        browser?.view?.visibility = shown
        searchBox?.visibility = shown
        customize?.visibility = if (channels) View.GONE else View.VISIBLE
        // An answer may have added channels.
        if (channels) browser?.refresh()
    }

    // region questions

    private fun loadQuestions(holder: LinearLayout) {
        val status = note(holder.context, "Loading the questions…")
        holder.addView(status)
        Utils.threadPool.execute {
            val loaded = try {
                OnboardingApi.load(guildId)
            } catch (e: Throwable) {
                logger.error("Couldn't load the onboarding of server $guildId", e)
                Utils.mainThread.post { if (open) status.text = "Couldn't load the questions: ${e.message}" }
                return@execute
            }
            Utils.mainThread.post { if (open) showQuestions(holder, loaded) }
        }
    }

    private fun showQuestions(holder: LinearLayout, loaded: ServerOnboarding) {
        val context = holder.context
        onboarding = loaded
        saved = HashSet(loaded.chosen)
        holder.removeAllViews()
        val side = ThemeUi.dp(context, 12)
        holder.addView(
            TextView(context, null, 0, R.i.UiKit_TextView_Semibold).apply {
                text = "Customization Questions"
                textSize = 18f
                setPadding(side, ThemeUi.dp(context, 8), side, 0)
            },
        )
        holder.addView(
            TextView(context, null, 0, R.i.UiKit_TextView_Subtext).apply {
                text = if (loaded.questions.isEmpty()) {
                    "This server has no questions right now."
                } else {
                    "Answer questions to get access to more channels and roles."
                }
                setPadding(side, 0, side, ThemeUi.dp(context, 12))
            },
        )
        val made = QuestionCards(context, loaded.questions, loaded.chosen) {
            Utils.mainThread.removeCallbacks(saveLater)
            Utils.mainThread.postDelayed(saveLater, SAVE_DELAY_MS)
        }
        cards = made
        holder.addView(made.view)
    }

    private fun saveAnswers() {
        val server = onboarding ?: return
        val picked = HashSet((cards ?: return).chosen)
        // While one save is on its way, the next one waits for its answer.
        if (saving || picked == saved) return
        val added = picked.filter { it !in saved }
        saving = true
        OnboardingApi.answer(logger, guildId, server, server.questions, picked, false) { error ->
            saving = false
            if (error != null) {
                Utils.showToast("Couldn't save your answers: $error")
                return@answer
            }
            saved = picked
            // In a server that only lists what you follow, the answers' channels have to be followed to show.
            val followed = OnboardingFix.current?.followed
            if (followed != null && followed.hidesOthers(guildId)) followed.follow(guildId, server.channelsOf(added), false)
            saveAnswers()
        }
    }

    // endregion

    private fun note(context: Context, text: String) = TextView(context, null, 0, R.i.UiKit_Settings_Item_SubText).apply {
        this.text = text
    }

    /** A place under the toolbar, in its app bar, that stays on screen while the page scrolls. */
    private fun pinnedArea(context: Context, background: Int): LinearLayout {
        val area = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(background)
        }
        val bar = headerBar.parent as? AppBarLayout
        val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        if (bar == null) addView(area) else bar.addView(area, params)
        return area
    }

    private fun searchBox(context: Context, onType: (String) -> Unit): SearchInputView? = try {
        SearchInputView(context, null).also { box ->
            box.setHint("Search")
            (box.editText as EditText).addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}

                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}

                override fun afterTextChanged(text: Editable?) {
                    val typed = text?.toString() ?: ""
                    // Shows or hides the box's clear button.
                    box.b(typed)
                    onType(typed.trim())
                }
            })
            val side = ThemeUi.dp(context, 12)
            box.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { setMargins(side, ThemeUi.dp(context, 4), side, ThemeUi.dp(context, 8)) }
        }
    } catch (e: Throwable) {
        logger.error("Couldn't add the search box", e)
        null
    }

    private companion object {
        const val SAVE_DELAY_MS = 1_000L
    }
}
