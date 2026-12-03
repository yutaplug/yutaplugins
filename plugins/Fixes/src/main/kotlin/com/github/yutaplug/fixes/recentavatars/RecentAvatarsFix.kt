package com.github.yutaplug.fixes.recentavatars

import android.content.Context
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.constraintlayout.widget.ConstraintLayout
import b.a.y.b0
import b.a.y.c0
import com.aliucord.Utils
import com.aliucord.fragments.ConfirmDialog
import com.aliucord.patcher.Hook
import com.discord.api.user.PatchUserBody
import com.discord.nullserializable.NullSerializable
import com.discord.stores.StoreStream
import com.discord.utilities.images.MGImages
import com.discord.widgets.settings.profile.SettingsUserProfileViewModel
import com.discord.widgets.settings.profile.WidgetEditUserOrGuildMemberProfile
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.GsonFields
import com.github.yutaplug.fixes.ThemeUi
import com.google.gson.internal.bind.ReflectiveTypeAdapterFactory
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter

/**
 * Recent avatars, from newer Discord: the profile editor's avatar sheet (Change Avatar, Remove Avatar) gets a "Recent
 * Avatars" row with the account's six most recent profile pictures, from Discord, so it matches the official apps.
 *
 * Tapping one makes it the pending avatar in 126.21's own editor (previewed like a picked file); Save then sends it as
 * `avatar_id` instead of uploading the picture again, as Discord's apps do. Holding one removes it from the list.
 */
internal class RecentAvatarsFix :
    Fix(
        "RecentProfilePictures",
        "Recent avatars",
        "Pick one of your recent profile pictures when changing your avatar, synced with Discord. Hold one to remove it.",
    ) {
    /** The picked recent avatar: the `data:` URI given to the editor, and the avatar's id to save instead. */
    @Volatile private var picked: Pair<String, String>? = null

    private val avatarField: java.lang.reflect.Field by lazy {
        PatchUserBody::class.java.getDeclaredField("avatar").apply { isAccessible = true }
    }

    /** Teaches Gson's `PATCH /users/@me` body to send a picked recent avatar as `avatar_id` (see [GsonFields]). */
    private val json by lazy {
        GsonFields(logger, { names -> names == setOf("avatar", "banner", "banner_color", "bio") }) { fields ->
            val original = fields["avatar"] ?: return@GsonFields
            fields["avatar"] = SkippedWhenPicked(original)
            fields["avatar_id"] = PickedId()
        }
    }

    override fun start(context: Context) {
        json.start(patcher)
        patcher.patch(
            b0::class.java.getDeclaredMethod("onViewCreated", View::class.java, Bundle::class.java),
            Hook { call ->
                try {
                    addSection(call.thisObject as b0, call.args[0] as View)
                } catch (e: Throwable) {
                    logger.error("Couldn't add recent avatars", e)
                }
            },
        )
    }

    override fun stop(context: Context) {
        json.stop()
        picked = null
    }

    /** The recent avatar id to save for [body], when its avatar is the one picked here. */
    private fun pickedIdFor(body: Any?): String? {
        val choice = picked ?: return null
        if (body !is PatchUserBody) return null
        val value = (avatarField.get(body) as? NullSerializable<*>)?.a() as? String ?: return null
        return if (value == choice.first) choice.second else null
    }

    private inner class SkippedWhenPicked(private val original: ReflectiveTypeAdapterFactory.a) :
        ReflectiveTypeAdapterFactory.a(original.a, true, original.c) {
        override fun a(reader: JsonReader, value: Any) = original.a(reader, value)

        override fun b(writer: JsonWriter, value: Any) = original.b(writer, value)

        override fun c(value: Any) = pickedIdFor(value) == null && original.c(value)
    }

    private inner class PickedId : ReflectiveTypeAdapterFactory.a("avatar_id", true, false) {
        override fun a(reader: JsonReader, value: Any) {}

        override fun b(writer: JsonWriter, value: Any) {
            // H() is JsonWriter.value(String) in Discord's renamed Gson.
            writer.H(pickedIdFor(value) ?: return)
        }

        override fun c(value: Any) = pickedIdFor(value) != null
    }

    // region the sheet

    /** Adds the Recent Avatars row above the options, when [sheet] is the user avatar's (not a server avatar's). */
    private fun addSection(sheet: b0, root: View) {
        val editor = sheet.parentFragment as? WidgetEditUserOrGuildMemberProfile ?: return
        val context = root.context
        val first = ((sheet.arguments?.getSerializable("simple_bottom_sheet_options") as? List<*>)?.firstOrNull() as? c0)?.e()
        val userTitles = listOf("user_settings_change_avatar", "user_settings_upload_avatar")
            .map { context.getString(Utils.getResId(it, "string")) }
        if (first == null || first !in userTitles) return
        val layout = root as? ConstraintLayout ?: return
        val header = root.findViewById<View>(Utils.getResId("widget_simple_bottom_sheet_selector_header", "id")) ?: return
        val list = root.findViewById<View>(Utils.getResId("widget_simple_bottom_sheet_selector_recycler", "id")) ?: return

        val section = LinearLayout(context).apply {
            id = View.generateViewId()
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        val title = sectionTitle(context) ?: return
        title.text = "Recent Avatars"
        section.addView(title)
        val strip = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            val side = ThemeUi.dp(context, 16)
            setPadding(side, ThemeUi.dp(context, 4), side, ThemeUi.dp(context, 8))
        }
        section.addView(
            HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                addView(strip)
            },
        )
        layout.addView(
            section,
            ConstraintLayout.LayoutParams(ConstraintLayout.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topToBottom = header.id
                startToStart = ConstraintLayout.LayoutParams.PARENT_ID
                endToEnd = ConstraintLayout.LayoutParams.PARENT_ID
            },
        )
        (list.layoutParams as ConstraintLayout.LayoutParams).topToBottom = section.id
        list.requestLayout()

        val userId = StoreStream.getUsers().me.id
        Utils.threadPool.execute {
            val avatars = try {
                RecentAvatarsApi.list()
            } catch (e: Throwable) {
                logger.warn("Couldn't load recent avatars: ${e.message}")
                return@execute
            }
            Utils.mainThread.post {
                if (!sheet.isAdded || avatars.isEmpty()) return@post
                for (avatar in avatars) strip.addView(avatarView(context, sheet, editor, strip, section, userId, avatar))
                section.visibility = View.VISIBLE
            }
        }
    }

    /** A bold title like the sheet's own header text, from a fresh copy of the sheet's layout. */
    private fun sectionTitle(context: Context): TextView? {
        val copy = LayoutInflater.from(context).inflate(Utils.getResId("bottom_sheet_simple_selector", "layout"), null)
        val text = copy.findViewById<TextView>(Utils.getResId("widget_simple_bottom_sheet_selector_placeholder", "id"))
            ?: return null
        (text.parent as ViewGroup).removeView(text)
        val side = ThemeUi.dp(context, 16)
        text.setPadding(side, ThemeUi.dp(context, 16), side, ThemeUi.dp(context, 8))
        text.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        return text
    }

    private fun avatarView(
        context: Context,
        sheet: b0,
        editor: WidgetEditUserOrGuildMemberProfile,
        strip: LinearLayout,
        section: View,
        userId: Long,
        avatar: RecentAvatar,
    ): View {
        // Discord's own round avatar (the user summary pile's), taken out of its layout.
        val copy = LayoutInflater.from(context).inflate(Utils.getResId("view_user_summary_item", "layout"), null)
        val image = copy.findViewById<SimpleDraweeView>(Utils.getResId("avatar", "id"))
        (image.parent as ViewGroup).removeView(image)
        val size = ThemeUi.dp(context, 64)
        image.layoutParams = LinearLayout.LayoutParams(size, size).apply {
            if (strip.childCount > 0) marginStart = ThemeUi.dp(context, 12)
        }
        MGImages.setImage(image, avatar.imageUrl(userId, 128))
        image.contentDescription = "Recent avatar"

        image.setOnClickListener {
            if (!image.isEnabled) return@setOnClickListener
            image.isEnabled = false
            image.alpha = 0.5f
            Utils.threadPool.execute {
                val uri = try {
                    RecentAvatarsApi.dataUri(userId, avatar)
                } catch (e: Throwable) {
                    logger.warn("Couldn't load recent avatar ${avatar.id}: ${e.message}")
                    null
                }
                Utils.mainThread.post {
                    image.isEnabled = true
                    image.alpha = 1f
                    if (uri == null) {
                        Utils.showToast("Couldn't load that avatar")
                        return@post
                    }
                    if (!editor.isAdded) return@post
                    picked = uri to avatar.id
                    viewModelOf(editor)?.updateAvatar(uri)
                    if (sheet.isAdded) sheet.dismiss()
                }
            }
        }
        image.setOnLongClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            val activity = editor.activity ?: return@setOnLongClickListener true
            val dialog = ConfirmDialog()
            dialog.setTitle("Remove Recent Avatar")
                .setDescription("This picture will no longer be in your recent avatars, here and in Discord's other apps.")
                .setIsDangerous(true)
                .setOnOkListener {
                    dialog.dismiss()
                    remove(avatar, image, strip, section)
                }
                .show(activity.supportFragmentManager, "FixesRecentAvatarRemove")
            true
        }
        return image
    }

    private fun remove(avatar: RecentAvatar, image: View, strip: LinearLayout, section: View) {
        Utils.threadPool.execute {
            val failure = try {
                RecentAvatarsApi.delete(avatar)
                null
            } catch (e: Throwable) {
                e.message ?: "Couldn't remove it"
            }
            Utils.mainThread.post {
                if (failure != null) {
                    Utils.showToast("Couldn't remove that avatar: $failure")
                    return@post
                }
                strip.removeView(image)
                if (strip.childCount == 0) {
                    section.visibility = View.GONE
                } else {
                    (strip.getChildAt(0).layoutParams as LinearLayout.LayoutParams).marginStart = 0
                    strip.requestLayout()
                }
            }
        }
    }

    private fun viewModelOf(editor: WidgetEditUserOrGuildMemberProfile): SettingsUserProfileViewModel? = try {
        WidgetEditUserOrGuildMemberProfile::class.java
            .getDeclaredMethod("access\$getViewModel\$p", WidgetEditUserOrGuildMemberProfile::class.java)
            .invoke(null, editor) as SettingsUserProfileViewModel
    } catch (e: Throwable) {
        logger.error("Couldn't reach the profile editor", e)
        null
    }

    // endregion
}
