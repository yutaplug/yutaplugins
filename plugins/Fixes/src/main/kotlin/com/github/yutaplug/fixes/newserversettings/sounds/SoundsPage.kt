package com.github.yutaplug.fixes.newserversettings.sounds

import android.content.Context
import android.content.res.Resources
import android.graphics.Color
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.fragments.SettingsPage
import com.discord.stores.StoreStream
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.activities.ActivityFiles
import com.github.yutaplug.fixes.channellist.ChannelListParts
import com.github.yutaplug.fixes.newserversettings.ExpressionRights
import com.github.yutaplug.fixes.newserversettings.ExpressionRows
import com.github.yutaplug.fixes.newserversettings.stickers.StickersPage.Companion.words
import com.github.yutaplug.fixes.onboarding.PickRow
import com.github.yutaplug.fixes.serverlinks.ServerPages
import com.github.yutaplug.fixes.serversettings.CommandTargets
import com.github.yutaplug.fixes.updater.UpdaterUi
import com.github.yutaplug.fixes.voice.SoundFiles
import com.github.yutaplug.fixes.voicemessages.VoiceFormat
import org.json.JSONObject

/** A server's soundboard sounds, as in newer Discord's app: a button to add one, then the sounds with who added them. */
internal class SoundsPage(private val guildId: Long, private val own: Resources?) : SettingsPage() {
    private val logger = Logger("Fixes/NewServerSettings")
    private val rights = ExpressionRights.of(guildId)
    private val names = CommandTargets(guildId)
    private val preview = SoundPreview()
    private var open = false
    private var reading = false

    /** The sound last tapped to play: another one can be tapped while it's still loading. */
    private var wanted = 0L

    /** Null until they're loaded. */
    private var sounds: ArrayList<ServerSound>? = null

    /** 0 when Discord didn't say. */
    private var slots = 0
    private var list: LinearLayout? = null

    override fun onViewBound(view: View) {
        super.onViewBound(view)
        open = true
        val context = linearLayout.context
        ServerPages.prepare(linearLayout)
        setActionBarTitle(words(context, "guild_settings_soundboard", "Soundboard"))
        StoreStream.getGuilds().getGuild(guildId)?.name?.let { setActionBarSubtitle(it) }
        if (rights.canCreate) addUpload(context)
        val place = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        addView(place)
        list = place
        if (sounds != null) return show()
        val status = ServerPages.note(context, "Loading sounds…")
        place.addView(status)
        ServerPages.load(
            {
                val answer = JSONObject(ServerPages.get("/guilds/$guildId/soundboard-sounds") ?: "{}")
                ServerPages.objects(answer.optJSONArray("items")).map { ServerSound.read(it) } to readSlots()
            },
            { (found, most) ->
                sounds = ArrayList(found)
                slots = most
                if (open) show()
            },
            { e ->
                logger.error("Couldn't load the sounds", e)
                if (open) status.text = "Couldn't load the sounds: ${e.message}"
            },
        )
    }

    override fun onDestroyView() {
        open = false
        list = null
        wanted = 0L
        preview.stop()
        super.onDestroyView()
    }

    override fun onPause() {
        wanted = 0L
        preview.stop()
        super.onPause()
    }

    /** The page is still useful without it. */
    private fun readSlots(): Int = try {
        ServerPages.get("/guilds/$guildId")?.let { SoundRules.slotsOf(JSONObject(it)) } ?: 0
    } catch (e: Throwable) {
        logger.warn("Couldn't load how many sounds a server can have", e)
        0
    }

    private fun addUpload(context: Context) {
        val limits = if (VoiceFormat.opus) {
            "Any audio file. Sounds can be up to 5 seconds long, and you can pick which part of a longer one to use."
        } else {
            "File should be MP3 or OGG, up to 5.2 seconds (512KB max)"
        }
        addView(ServerPages.note(context, limits))
        val button = UpdaterUi.button(
            context,
            words(context, "guild_settings_soundboard_upload_sound", "Upload Sound"),
            UpdaterUi.Kind.PRIMARY,
        ) { pickFile() }
        val side = ThemeUi.dp(context, 12)
        addView(button)
        button.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ThemeUi.dp(context, 44))
            .apply { setMargins(side, 0, side, ThemeUi.dp(context, 16)) }
    }

    /** The file comes first, then the page for its name and the rest. */
    private fun pickFile() {
        val context = linearLayout.context
        val screen = ChannelListParts.activityOf(context) ?: return
        if (reading) return
        val used = sounds?.size ?: 0
        if (slots > 0 && used >= slots) return Utils.showToast("This server has no soundboard slots left")
        ActivityFiles.pick(screen, "audio/*") { uri ->
            if (uri == null || !open) return@pick
            reading = true
            ServerPages.load(
                { PickedSound.read(context.applicationContext, uri) },
                { file ->
                    reading = false
                    if (open) edit(null, file)
                },
                { e ->
                    reading = false
                    logger.warn("Couldn't read a sound's file", e)
                    Utils.showToast(e.message ?: "Couldn't read the file", true)
                },
            )
        }
    }

    private fun show() {
        val place = list ?: return
        val all = sounds ?: return
        val context = place.context
        place.removeAllViews()
        if (slots > 0) place.addView(ServerPages.header(context, "${Math.max(0, slots - all.size)} of $slots slots available"))
        if (all.isEmpty()) return place.addView(ServerPages.note(context, "This server has no sounds yet"))
        val card = PickRow.card(context)
        for ((at, sound) in all.withIndex()) {
            if (at > 0) card.addView(ExpressionRows.line(context, TEXT_START))
            card.addView(soundRow(context, sound))
        }
        place.addView(card)
    }

    private fun soundRow(context: Context, sound: ServerSound): View {
        val side = ThemeUi.dp(context, 16)
        val grey = ThemeUi.color(context, "colorInteractiveNormal", Color.LTGRAY)
        val row = LinearLayout(context)
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(side, ThemeUi.dp(context, 8), ThemeUi.dp(context, 12), ThemeUi.dp(context, 8))
        val size = ThemeUi.dp(context, PICTURE)
        val emoji = SimpleDraweeView(context)
        val picture: View = if (SoundEmoji.show(emoji, guildId, sound.emojiId, sound.emoji, size)) {
            emoji
        } else {
            ImageView(context).apply { setImageDrawable(PickRow.ownIcon(own, "ic_soundboard_24dp", grey)) }
        }
        row.addView(picture, LinearLayout.LayoutParams(size, size).apply { marginEnd = side })
        val author = ExpressionRows.authorOf(sound.authorId, sound.author, logger)
        val texts = ExpressionRows.texts(context, sound.name, author) { names.nameOf(it) }
        row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (!sound.available) {
            picture.alpha = FADED
            texts.alpha = FADED
        }
        val touch = ThemeUi.dp(context, 40)
        val play = ImageView(context)
        play.setImageDrawable(PickRow.discordIcon(context, "ic_play_arrow_24dp", grey))
        play.scaleType = ImageView.ScaleType.CENTER_INSIDE
        play.contentDescription = "Play ${sound.name}"
        play.background = ExpressionRows.drawableOf(context, android.R.attr.selectableItemBackgroundBorderless)
        play.setOnClickListener { play(sound) }
        row.addView(play, LinearLayout.LayoutParams(touch, touch))
        if (rights.canChange(sound.authorId)) ExpressionRows.makeOpen(row) { edit(sound, null) }
        return row
    }

    private fun play(sound: ServerSound) {
        val context = linearLayout.context.applicationContext
        preview.stop()
        wanted = sound.id
        ServerPages.load(
            { SoundAudio.decode(context, Uri.fromFile(SoundFiles.get(sound.id)), 0, SoundRules.LONGEST_MS) },
            { samples -> if (wanted == sound.id) preview.play(samples, sound.volume) {} },
            { e ->
                logger.warn("Couldn't play a sound", e)
                if (wanted == sound.id) Utils.showToast("Couldn't play the sound")
            },
        )
    }

    private fun edit(sound: ServerSound?, file: PickedSound?) = Utils.openPageWithProxy(
        linearLayout.context,
        SoundEditPage(guildId, sound, file) { changed ->
            val all = sounds
            if (all != null) {
                val at = all.indexOfFirst { it.id == sound?.id }
                when {
                    changed == null -> if (at >= 0) all.removeAt(at)
                    at >= 0 -> all[at] = changed
                    else -> all.add(changed)
                }
                if (open) show()
            }
        },
    )

    private companion object {
        const val PICTURE = 28

        /** Where the names in the rows start: their margin, the picture and the space after it. */
        const val TEXT_START = 16 + PICTURE + 16
        const val FADED = 0.4f
    }
}
