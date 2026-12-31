package com.github.yutaplug.fixes.newserversettings.sounds

import android.content.Context
import android.graphics.Color
import android.net.Uri
import android.text.InputFilter
import android.text.InputType
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.fragments.ConfirmDialog
import com.aliucord.fragments.InputDialog
import com.aliucord.fragments.SettingsPage
import com.aliucord.views.TextInput
import com.discord.models.domain.emoji.Emoji
import com.discord.models.domain.emoji.ModelEmojiCustom
import com.discord.models.domain.emoji.ModelEmojiUnicode
import com.discord.stores.StoreStream
import com.discord.widgets.chat.input.emoji.EmojiPickerContextType
import com.discord.widgets.chat.input.emoji.EmojiPickerListener
import com.discord.widgets.chat.input.emoji.EmojiPickerNavigator
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.CaptchaRequests
import com.github.yutaplug.fixes.FixOptionsPage
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.channellist.ChannelListParts
import com.github.yutaplug.fixes.newserversettings.ExpressionRows
import com.github.yutaplug.fixes.newserversettings.stickers.StickersPage
import com.github.yutaplug.fixes.newserversettings.stickers.StickersPage.Companion.words
import com.github.yutaplug.fixes.onboarding.PickRow
import com.github.yutaplug.fixes.serverlinks.ServerPages
import com.github.yutaplug.fixes.updater.UpdaterUi
import com.github.yutaplug.fixes.voice.SoundFiles
import com.github.yutaplug.fixes.voicemessages.VoiceFormat
import com.lytefast.flexinput.R
import org.json.JSONObject
import rx.functions.Func0
import java.util.Locale

/**
 * Makes a sound of [file], or changes [sound], whose audio can't be. [onDone] gets it as Discord saved it, or null when
 * it was deleted.
 */
internal class SoundEditPage(
    private val guildId: Long,
    private val sound: ServerSound?,
    private val file: PickedSound?,
    private val onDone: (ServerSound?) -> Unit,
) : SettingsPage() {
    private val logger = Logger("Fixes/NewServerSettings")
    private val preview = SoundPreview()
    private var open = false
    private var sending = false

    private val firstName = sound?.name ?: file?.name ?: ""
    private var name = firstName
    private var volume = sound?.volume ?: 100
    private var emojiId = sound?.emojiId ?: 0L
    private var emoji = sound?.emoji ?: ""

    /** The part of [file] to use, in milliseconds. */
    private var start = 0
    private var length = file?.longest ?: 0

    /** The part that was last played, so it isn't read from the file each time. */
    private var part: ShortArray? = null

    /** Raised when what should play changes, so a part that's still being read doesn't. */
    private var turn = 0

    private var nameBox: EditText? = null
    private var emojiName: TextView? = null
    private var emojiPicture: SimpleDraweeView? = null
    private var emojiRemove: View? = null
    private var playText: TextView? = null
    private var startSlider: Slider? = null
    private var lengthSlider: Slider? = null
    private var save: MenuItem? = null

    override fun onViewBound(view: View) {
        super.onViewBound(view)
        open = true
        val context = linearLayout.context
        ServerPages.prepare(linearLayout)
        setActionBarTitle(if (sound == null) "Upload Sound" else "Edit Sound")
        StoreStream.getGuilds().getGuild(guildId)?.name?.let { setActionBarSubtitle(it) }
        addSave(context)
        addAudio(context)
        addName(context)
        addEmoji(context)
        if (sound != null) addDelete(context, sound)
        setOnBackPressed(
            Func0<Boolean> {
                readName()
                val stay = isChanged()
                if (stay) askToDiscard()
                stay
            },
            0,
        )
    }

    override fun onDestroyView() {
        // Kept for when Android makes the view again.
        readName()
        open = false
        stopPlaying()
        nameBox = null
        emojiName = null
        emojiPicture = null
        emojiRemove = null
        playText = null
        startSlider = null
        lengthSlider = null
        save = null
        super.onDestroyView()
    }

    override fun onPause() {
        stopPlaying()
        super.onPause()
    }

    private fun addSave(context: Context) {
        val label = SpannableString(words(context, "save", "Save"))
        label.setSpan(ForegroundColorSpan(ThemeUi.color(context, "colorTextLink", UpdaterUi.BRAND)), 0, label.length, 0)
        val item = headerBar.menu.add(Menu.NONE, View.generateViewId(), Menu.NONE, label)
        item.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
        item.setOnMenuItemClickListener {
            save()
            true
        }
        item.isEnabled = !sending
        save = item
    }

    // region the sound

    private fun addAudio(context: Context) {
        val card = PickRow.card(context)
        card.addView(playRow(context))
        // Cutting one makes a new file, which not every phone can.
        if (file != null && VoiceFormat.opus && file.millis > SHORTEST) {
            card.addView(ExpressionRows.line(context, 16))
            val startAt = Slider(context) { moved ->
                start = moved * STEP
                partChanged()
            }
            startAt.label.setOnClickListener { typeStart() }
            card.addView(startAt.view)
            val lasts = Slider(context) { moved ->
                // To the end of its bar means all of it, which needn't be a whole step.
                length = if (moved == steps(file.longest)) file.longest else Math.max(SHORTEST, moved * STEP)
                start = Math.min(start, file.millis - length)
                partChanged()
            }
            card.addView(lasts.view)
            startSlider = startAt
            lengthSlider = lasts
            showPart()
        }
        card.addView(ExpressionRows.line(context, 16))
        val loudness = Slider(context) { moved ->
            volume = moved
            preview.setVolume(moved)
        }
        val volumeName = words(context, "form_label_volume", "Volume")
        loudness.show(100, volume) { "$volumeName: $volume%" }
        card.addView(loudness.view)
        addView(card)
    }

    private fun playRow(context: Context): View {
        val side = ThemeUi.dp(context, 16)
        val row = LinearLayout(context)
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(side, side, side, side)
        val icon = ImageView(context)
        icon.setImageDrawable(
            PickRow.discordIcon(context, "ic_play_arrow_24dp", ThemeUi.color(context, "colorInteractiveNormal", Color.LTGRAY)),
        )
        val size = ThemeUi.dp(context, 24)
        row.addView(icon, LinearLayout.LayoutParams(size, size).apply { marginEnd = side })
        val text = TextView(context, null, 0, R.i.UiKit_TextView_Semibold)
        text.textSize = 16f
        text.text = PLAY
        row.addView(text)
        row.background = ExpressionRows.drawableOf(context, android.R.attr.selectableItemBackground)
        row.setOnClickListener { if (text.text == PLAY) play() else stopPlaying() }
        playText = text
        return row
    }

    private fun play() {
        val context = linearLayout.context.applicationContext
        val asked = ++turn
        playText?.text = "Stop"
        val known = part
        val (from, lasting) = start to length
        ServerPages.load(
            {
                known ?: file?.part(context, from, lasting)
                    ?: SoundAudio.decode(context, Uri.fromFile(SoundFiles.get(sound!!.id)), 0, SoundRules.LONGEST_MS)
            },
            { samples ->
                if (asked == turn) {
                    part = samples
                    preview.play(samples, volume) { playText?.text = PLAY }
                }
            },
            { e ->
                logger.warn("Couldn't play a sound", e)
                if (asked == turn) {
                    playText?.text = PLAY
                    Utils.showToast("Couldn't play the sound")
                }
            },
        )
    }

    private fun stopPlaying() {
        turn++
        preview.stop()
        playText?.text = PLAY
    }

    private fun partChanged() {
        stopPlaying()
        part = null
        showPart()
    }

    private fun showPart() {
        val whole = file ?: return
        startSlider?.show(steps(whole.millis - length), steps(start)) { "Starts at: ${seconds(start)} s (tap to type)" }
        lengthSlider?.show(steps(whole.longest), steps(length)) { "Length: ${seconds(length)} s" }
    }

    /** A long file's slider moves by more than a tenth of a second. */
    private fun typeStart() {
        val whole = file ?: return
        val manager = fragments() ?: return
        val latest = whole.millis - length
        val dialog = InputDialog()
        dialog.setTitle("Start at")
            .setDescription("In seconds, up to ${seconds(latest)}")
            .setPlaceholderText("Seconds")
            .setInputType(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
            .setOnOkListener {
                val typed = try {
                    java.lang.Double.parseDouble(dialog.input.trim().replace(',', '.'))
                } catch (_: NumberFormatException) {
                    null
                }
                dialog.dismiss()
                if (typed != null) {
                    start = Math.max(0.0, Math.min(latest.toDouble(), typed * 1000)).toInt()
                    partChanged()
                }
            }
            .show(manager, "SoundStart")
    }

    private fun steps(millis: Int) = (millis + STEP / 2) / STEP

    private fun seconds(millis: Int) = String.format(Locale.US, "%.1f", millis / 1000.0)

    /** Discord's own volume slider, with its value in the text above it. */
    private class Slider(context: Context, private val moved: (Int) -> Unit) {
        val view: ViewGroup
        val label: TextView
        private val bar: SeekBar
        private var text: () -> String = { "" }

        init {
            val page = LayoutInflater.from(context)
                .inflate(Utils.getResId("widget_settings_voice", "layout"), FrameLayout(context), false)
            view = page.findViewById(Utils.getResId("settings_voice_output_volume_wrap", "id"))
            (view.parent as ViewGroup).removeView(view)
            view.id = View.NO_ID
            // The card is behind it.
            view.background = null
            label = view.getChildAt(0) as TextView
            bar = view.findViewById(Utils.getResId("settings_voice_output_volume", "id"))
            // Android would give all of them the last one's place when the page is made again.
            bar.id = View.generateViewId()
            bar.isSaveEnabled = false
            bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    moved(progress)
                    label.text = text()
                }

                override fun onStartTrackingTouch(bar: SeekBar) {}

                override fun onStopTrackingTouch(bar: SeekBar) {}
            })
        }

        fun show(most: Int, at: Int, text: () -> String) {
            this.text = text
            if (bar.max != most) bar.max = most
            if (bar.progress != at) bar.progress = at
            bar.isEnabled = most > 0
            label.text = text()
        }
    }

    // endregion

    // region its name and emoji

    private fun addName(context: Context) {
        addView(ServerPages.header(context, "Sound Name"))
        val input = TextInput(context, "ex: airhorn", name)
        val side = ThemeUi.dp(context, 12)
        addView(input)
        input.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { setMargins(side, 0, side, ThemeUi.dp(context, 16)) }
        val box = input.editText
        box.isSaveEnabled = false
        box.setSingleLine(true)
        box.filters = arrayOf<InputFilter>(InputFilter.LengthFilter(SoundRules.LONGEST_NAME))
        nameBox = box
    }

    private fun readName() {
        nameBox?.let { name = it.text.toString().trim() }
    }

    private fun addEmoji(context: Context) {
        val card = PickRow.card(context)
        val title = words(context, "guild_sticker_upload_related_emoji_title", "Related Emoji")
        val (row, shown) = FixOptionsPage.makeValueRow(context, title) { pickEmoji() }
        val size = ThemeUi.dp(context, 24)
        val picture = SimpleDraweeView(context)
        val parts = shown.parent as LinearLayout
        parts.addView(
            picture,
            parts.indexOfChild(shown),
            LinearLayout.LayoutParams(size, size).apply { gravity = Gravity.CENTER_VERTICAL },
        )
        // The title takes the free space then, or the picture would be far from the emoji's name.
        val label = parts.getChildAt(0)
        label.layoutParams = LinearLayout.LayoutParams(0, label.layoutParams.height, 1f)
        shown.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, shown.layoutParams.height)
        shown.setPaddingRelative(ThemeUi.dp(context, 8), shown.paddingTop, shown.paddingEnd, shown.paddingBottom)
        card.addView(row)
        val (remove, _) = FixOptionsPage.makeValueRow(context, "Remove Emoji") {
            emojiId = 0L
            emoji = ""
            showEmoji()
        }
        card.addView(remove)
        emojiName = shown
        emojiPicture = picture
        emojiRemove = remove
        showEmoji()
        addView(card)
    }

    private fun showEmoji() {
        val picture = emojiPicture ?: return
        val shown = SoundEmoji.show(picture, guildId, emojiId, emoji, picture.layoutParams.width)
        picture.visibility = if (shown) View.VISIBLE else View.GONE
        val none = emojiId == 0L && emoji.isEmpty()
        emojiRemove?.visibility = if (none) View.GONE else View.VISIBLE
        val found = SoundEmoji.find(guildId, emojiId, emoji)
        emojiName?.text = when {
            found != null -> ":${found.firstName}:"
            none -> "None"
            emojiId != 0L -> "Custom emoji"
            else -> emoji
        }
    }

    private fun pickEmoji() {
        val manager = fragments() ?: return
        val listener = object : EmojiPickerListener {
            override fun onEmojiPicked(picked: Emoji) {
                when (picked) {
                    is ModelEmojiCustom -> {
                        emojiId = picked.id
                        emoji = ""
                    }
                    is ModelEmojiUnicode -> {
                        emojiId = 0L
                        emoji = picked.surrogates
                    }
                }
                showEmoji()
            }
        }
        EmojiPickerNavigator.launchBottomSheet(manager, listener, EmojiPickerContextType.Guild(guildId), null)
    }

    // endregion

    // region saving

    private fun isChanged() = name != firstName.trim() || volume != (sound?.volume ?: 100) ||
        emojiId != (sound?.emojiId ?: 0L) || emoji != (sound?.emoji ?: "") || start != 0 || length != (file?.longest ?: 0)

    private fun save() {
        readName()
        if (sending) return
        if (name.length < SoundRules.SHORTEST_NAME) {
            return Utils.showToast("The name needs at least ${SoundRules.SHORTEST_NAME} characters")
        }
        val body = JSONObject()
            .put("name", name)
            .put("volume", volume / 100.0)
            .put("emoji_id", if (emojiId == 0L) JSONObject.NULL else emojiId.toString())
            .put("emoji_name", if (emoji.isEmpty()) JSONObject.NULL else emoji)
        if (sound == null) return create(body)
        if (!isChanged()) return leave()
        send("PATCH", "/${sound.id}", body) { response ->
            onDone(ServerSound.read(JSONObject(response), sound.author))
            Utils.showToast("Sound saved")
        }
    }

    private fun create(body: JSONObject) {
        val picked = file ?: return
        val context = linearLayout.context.applicationContext
        stopPlaying()
        setSending(true)
        Utils.showToast("Uploading…")
        val (from, lasting) = start to length
        ServerPages.load(
            { body.put("sound", picked.upload(context, from, lasting)) },
            { ready ->
                setSending(false)
                // Closed meanwhile, which was asked about if something had been changed.
                if (open) {
                    send("POST", "", ready) { response ->
                        onDone(ServerSound.read(JSONObject(response), StickersPage.me()))
                        Utils.showToast("Sound uploaded")
                    }
                }
            },
            { e ->
                setSending(false)
                logger.warn("Couldn't prepare a sound", e)
                Utils.showToast(e.message ?: "Something went wrong", true)
            },
        )
    }

    private fun addDelete(context: Context, sound: ServerSound) {
        val button = UpdaterUi.button(context, "Delete Sound", UpdaterUi.Kind.RED) {
            confirm("Delete this sound?", "\"${sound.name}\" will be gone for good.") {
                send("DELETE", "/${sound.id}", JSONObject()) {
                    onDone(null)
                    Utils.showToast("Sound deleted")
                }
            }
        }
        val side = ThemeUi.dp(context, 12)
        addView(button)
        button.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ThemeUi.dp(context, 44))
            .apply { setMargins(side, ThemeUi.dp(context, 8), side, ThemeUi.dp(context, 8)) }
    }

    /** Closes the page once it worked. */
    private fun send(method: String, path: String, body: JSONObject, worked: (String) -> Unit) {
        if (sending) return
        setSending(true)
        val context = linearLayout.context
        val whole = "/guilds/$guildId/soundboard-sounds$path"
        CaptchaRequests.send({ ChannelListParts.activityOf(context) }, logger, whole, method, body) { response, problem ->
            setSending(false)
            if (response == null) {
                Utils.showToast(problem ?: "Something went wrong", true)
            } else {
                worked(response)
                if (open) leave()
            }
        }
    }

    private fun setSending(now: Boolean) {
        sending = now
        save?.isEnabled = !now
    }

    // endregion

    /** Not `close()`, which goes back like the user does and would ask about unsaved changes. */
    private fun leave() {
        ChannelListParts.activityOf(linearLayout.context)?.finish()
    }

    private fun askToDiscard() {
        val context = linearLayout.context
        confirm(
            words(context, "discard_changes", "Discard unsaved changes?"),
            words(context, "discard_changes_description", "You have unsaved changes, are you sure you want to discard them?"),
        ) { leave() }
    }

    private fun fragments() = ChannelListParts.activityOf(linearLayout.context)?.supportFragmentManager

    private fun confirm(title: String, about: String, then: () -> Unit) {
        val manager = fragments() ?: return
        val dialog = ConfirmDialog()
        dialog.setTitle(title)
            .setDescription(about)
            .setIsDangerous(true)
            .setOnOkListener {
                dialog.dismiss()
                then()
            }
            .show(manager, "SoundConfirm")
    }

    private companion object {
        const val PLAY = "Play"

        /** What the sliders move by, and the shortest part they give, in milliseconds. */
        const val STEP = 100
        const val SHORTEST = 300
    }
}
