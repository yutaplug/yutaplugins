package com.github.yutaplug.fixes.newserversettings.roles

import android.app.Activity
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentManager
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.widgets.BottomSheet
import com.discord.models.domain.emoji.Emoji
import com.discord.models.domain.emoji.ModelEmojiCustom
import com.discord.models.domain.emoji.ModelEmojiUnicode
import com.discord.widgets.chat.input.emoji.EmojiPickerContextType
import com.discord.widgets.chat.input.emoji.EmojiPickerListener
import com.discord.widgets.chat.input.emoji.EmojiPickerNavigator
import com.github.yutaplug.fixes.CaptchaRequests
import com.github.yutaplug.fixes.FixOptionsPage
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.activities.ActivityFiles
import com.github.yutaplug.fixes.onboarding.PickRow
import com.github.yutaplug.fixes.serverlinks.ServerPages
import com.github.yutaplug.fixes.voice.SheetRows
import com.google.android.material.bottomsheet.BottomSheetBehavior
import org.json.JSONObject
import java.lang.ref.WeakReference

/** Newer Discord's sheet for a role's icon: a picture, an emoji, or none. */
class RoleIconSheet : BottomSheet() {
    private val guildId get() = requireArguments().getLong(GUILD)
    private val roleId get() = requireArguments().getLong(ROLE)

    override fun onViewCreated(view: View, bundle: Bundle?) {
        super.onViewCreated(view, bundle)
        setBottomSheetCollapsedStateDisabled()
        setBottomSheetState(BottomSheetBehavior.STATE_EXPANDED)
        val context = requireContext()
        addView(SheetRows.header(context, StoredWords.of(context, "form_label_role_icon", "Role icon")))
        addView(FixOptionsPage.makeSubtext(context, StoredWords.of(context, "role_icon_help", HELP)))

        val card = RoleCards.card(context)
        (card.layoutParams as LinearLayout.LayoutParams).topMargin = ThemeUi.dp(context, 8)
        addRow(
            card,
            StoredWords.of(context, "role_icon_tab_upload_image", "Upload Image"),
            StoredWords.of(context, "role_icon_upload_files_info", "Choose a PNG or JPG to upload"),
        ) { pickImage() }
        addRow(card, StoredWords.of(context, "role_icon_tab_emoji", "Emoji"), "") { pickEmoji() }
        if (requireArguments().getBoolean(HAS_ICON)) {
            val red = ContextCompat.getColor(context, ThemeUi.resourceId("status_red", "color"))
            addRow(card, StoredWords.of(context, "remove_icon", "Remove Icon"), "") {
                RoleIconSaver(requireActivity(), guildId, roleId).save(null, null)
                dismiss()
            }.title.setTextColor(red)
        }
        addView(card)
    }

    private fun addRow(card: LinearLayout, title: String, text: String, onClick: () -> Unit): PickRow {
        val row = PickRow(card.context, title, text)
        row.withoutIcon()
        row.check.visibility = View.GONE
        RoleCards.highlight(row.view)
        row.view.setOnClickListener { onClick() }
        card.addView(row.view)
        return row
    }

    private fun pickImage() {
        val screen = requireActivity()
        val saver = RoleIconSaver(screen, guildId, roleId)
        ActivityFiles.pick(screen, "image/*") { uri ->
            if (uri != null) saver.make { RoleIconFile.ofFile(Utils.appContext, uri) }
        }
        dismiss()
    }

    private fun pickEmoji() {
        val saver = RoleIconSaver(requireActivity(), guildId, roleId)
        val listener = object : EmojiPickerListener {
            override fun onEmojiPicked(emoji: Emoji) {
                when (emoji) {
                    // Discord keeps a server's own emoji as a picture, so the icon stays when the emoji is deleted.
                    is ModelEmojiCustom -> emoji.id.let { id -> saver.make { RoleIconFile.ofEmoji(id) } }
                    is ModelEmojiUnicode -> saver.save(null, emoji.surrogates)
                }
            }
        }
        EmojiPickerNavigator.launchBottomSheet(parentFragmentManager, listener, EmojiPickerContextType.Guild(guildId), null)
        dismiss()
    }

    companion object {
        private const val GUILD = "guild"
        private const val ROLE = "role"
        private const val HAS_ICON = "hasIcon"
        private const val HELP = "Upload an image under 256 KB or pick a custom emoji from this server. We recommend at least " +
            "64x64 pixels. Members will see the icon for their highest role if they have multiple roles."

        fun show(manager: FragmentManager, guildId: Long, roleId: Long, hasIcon: Boolean) {
            val sheet = RoleIconSheet()
            sheet.arguments = Bundle().apply {
                putLong(GUILD, guildId)
                putLong(ROLE, roleId)
                putBoolean(HAS_ICON, hasIcon)
            }
            sheet.show(manager, "RoleIconSheet")
        }
    }
}

/** Saves a role's icon, also after the sheet it was picked in has closed. */
internal class RoleIconSaver(screen: Activity, private val guildId: Long, private val roleId: Long) {
    private val logger = Logger("Fixes/NewServerSettings")
    private val screen = WeakReference(screen)

    /** Saves the picture that [work] makes, in the background, as a data URI. */
    fun make(work: () -> String) {
        Utils.showToast("Uploading…")
        ServerPages.load(work, { save(it, null) }) { e ->
            logger.warn("Couldn't make a role icon", e)
            Utils.showToast(e.message ?: "Couldn't read the image", true)
        }
    }

    /** A role has a picture or an emoji, so the other one is taken away. */
    fun save(picture: String?, emoji: String?) {
        val body = JSONObject()
            .put("icon", picture ?: JSONObject.NULL)
            .put("unicode_emoji", emoji ?: JSONObject.NULL)
        CaptchaRequests.send({ screen.get() }, logger, "/guilds/$guildId/roles/$roleId", "PATCH", body) { response, problem ->
            // The page shows it once Discord tells everyone the role changed.
            val done = if (picture == null && emoji == null) "Role icon removed" else "Role icon saved"
            Utils.showToast(if (response != null) done else problem ?: "Something went wrong", response == null)
        }
    }
}
