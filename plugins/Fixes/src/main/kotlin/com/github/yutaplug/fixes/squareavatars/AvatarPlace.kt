package com.github.yutaplug.fixes.squareavatars

import android.util.SparseArray
import android.view.View
import com.discord.views.user.UserAvatarPresenceView
import com.discord.widgets.user.profile.UserProfileHeaderView
import com.github.yutaplug.fixes.ThemeUi

/** Where an avatar is, which decides whether it's square: each place has its own switch. */
internal enum class AvatarPlace {
    CHAT,
    MEMBERS,
    DMS,
    FRIENDS,
    PROFILES,
    SETTINGS,
    BOTTOM_BAR,
    CALLS,
    ELSEWHERE,
    ;

    companion object {
        /** By the id of the avatar's view. */
        private val byId by lazy {
            val places = SparseArray<AvatarPlace>()
            fun put(place: AvatarPlace, vararg names: String) {
                for (name in names) ThemeUi.resourceId(name, "id").let { if (it != 0) places.put(it, place) }
            }
            put(
                CHAT,
                "chat_list_adapter_item_text_avatar", "chat_list_adapter_item_text_decorator_avatar",
                "thread_embed_most_recent_message_avatar", "private_channel_start_image",
            )
            put(MEMBERS, "channel_members_list_item_avatar")
            put(DMS, "channels_list_item_private_avatar", "guilds_item_dm_avatar")
            put(FRIENDS, "friends_list_item_avatar", "add_friend_user_item_avatar", "suggested_friend_avatar", "friend_suggestion_avatar")
            put(PROFILES, "user_profile_adapter_item_friend_avatar", "guild_member_avatar")
            put(
                CALLS,
                "voice_user_avatar", "channels_item_voice_user_avatar", "widget_collapsed_user_imageview",
                "stage_channel_audience_member_icon", "stage_raised_hands_item_user_avatar",
            )
            places
        }

        private val pictureId by lazy { ThemeUi.resourceId("avatar", "id") }
        private val tabId by lazy { ThemeUi.resourceId("tabs_host_bottom_nav_user_avatar_presence_view", "id") }
        private val settingsId by lazy { ThemeUi.resourceId("user_settings_profile_header_view", "id") }

        /** Runs each time an avatar is loaded. Only the big ones with a status are looked for by what they're in. */
        fun of(avatar: View): AvatarPlace {
            byId.get(avatar.id)?.let { return it }
            if (avatar.id != pictureId) return ELSEWHERE
            var parent = avatar.parent as? View
            var inPresence = false
            while (parent != null) {
                if (parent is UserAvatarPresenceView) {
                    if (parent.id == tabId) return BOTTOM_BAR
                    inPresence = true
                } else if (parent is UserProfileHeaderView) {
                    return if (parent.id == settingsId) SETTINGS else PROFILES
                }
                parent = parent.parent as? View
            }
            return if (inPresence) PROFILES else ELSEWHERE
        }
    }
}
