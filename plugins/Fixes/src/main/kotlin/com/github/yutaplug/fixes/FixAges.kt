package com.github.yutaplug.fixes

/**
 * Which release of Fixes each fix came in, for the settings' "Newest first". Add a new fix's id to the last list, or
 * start one for a new release; a fix that isn't here counts as newer than all of them.
 */
internal object FixAges {
    /** The ids of the fixes each release added, oldest release first. */
    private val releases = listOf(
        // 1.0.0
        listOf(
            "FontScaleFix", "FriendFix", "SettingsFix", "MessageLinkFix", "SearchHistoryFix", "ServerSheetFix",
            "ServerNicknameFix", "QRCodeLogin", "GifDownloadFix", "MarkdownFix", "ForumTagFix",
        ),
        // 1.0.1
        listOf(
            "ValidUser", "ServerSettingsFix", "MessageWidthFix", "GifStickerAnimationFix",
        ),
        // 1.0.3
        listOf(
            "ServerHoldFix", "AppActivityFix", "SearchMessageMenuFix",
        ),
        // 1.0.5
        listOf(
            "IPv4First",
        ),
        // 1.0.6
        listOf(
            "ScreenRefreshFix",
        ),
        // 1.0.7
        listOf(
            "NewBadges", "PasteImagesFix",
        ),
        // 1.0.8
        listOf(
            "GitHubUpdater",
        ),
        // 1.0.12
        listOf(
            "AttachmentPreviewFix",
        ),
        // 1.0.14
        listOf(
            "DaveVoice",
        ),
        // 1.1.0
        listOf(
            "VideoDecoderFallback", "VoiceOtherDevice",
        ),
        // 1.1.1
        listOf(
            "DeleteServerFix",
        ),
        // 1.1.2
        listOf(
            "LeaderboardMessagesFix", "MediaDimFix",
        ),
        // 1.1.5
        listOf(
            "TypingMarkdown", "GifPickerAnimation", "StickerPickerAnimation", "MediaPermissionFix", "NewLinks",
            "SlashCommandsFix", "ComponentsV2", "Forms", "GameMentions", "Time", "ImageDescriptions",
            "Notifications", "ReportForm", "ReportRaid", "ConnectionInfo", "Bio300", "VoiceChannelMenu",
            "InstantMessages", "StickerPaste", "KeepChannelScroll", "GifPickerCache",
        ),
        // 1.1.6
        listOf(
            "ReadOnlyKeyboard", "FixEditUpdates", "CopyWithMarkdown", "FixEmotes", "FullBio", "VideoResume",
            "TextFilePreview", "NewEmojis", "ForwardMessages",
        ),
        // 1.1.7
        listOf(
            "ForumPostSwipe",
        ),
        // 1.1.8
        listOf(
            "MessageBookmarks", "MessageReminders", "CloseDMs", "DMPins", "FavoriteChannels",
            "NativeFriendNicknames", "AccountSwitcher",
        ),
        // 1.1.11
        listOf(
            "ArchivedThreadsFix", "AudioPlayer",
        ),
        // 1.1.12
        listOf(
            "ProfileIdentity",
        ),
        // 1.1.13
        listOf(
            "InAppPopupsFix", "PluginsFilter", "VoiceMessages", "Devices", "SkinTones", "MediaGroups",
            "ExpandedSheets", "VideoZoom",
        ),
        // 1.1.14
        listOf(
            "TapTargets", "Logcat", "HideGiftButton", "HideInviteButton", "HideFindFriends",
        ),
        // 1.1.16
        listOf(
            "PasteGifs", "BetterSilentTyping", "1ClickDelete", "HideBlockedMessages", "NoLinkify", "NoCopyEmbeds",
            "SkipLinkWarning", "HideDmSearch", "HideCallButtons", "FixesShortcut",
        ),
        // 1.1.17
        listOf(
            "TotalCallTime", "TapTap", "SwipeToReplyAndEdit", "BlockCalls", "CopyUserInfo", "HideModActions",
            "BiggerMediaPicker",
        ),
        // 1.1.19
        listOf(
            "MessageApps", "ServerDiscovery", "SuperReactions", "HideMemberListInvite", "ReactionsSheet",
        ),
        // 1.1.21
        listOf(
            "CopyUrlInsteadOfShare", "PluginBrowser", "MemberListRoleNames", "Activities",
        ),
        // 1.1.22
        listOf(
            "olderMessagesScroll",
        ),
        // 1.1.23
        listOf(
            "threadPermissions", "deleteAppResponses", "RecentProfilePictures", "ReverseImageSearch", "ReadAll",
            "channelSpacing", "collapsedCategories",
        ),
        // 1.1.25
        listOf(
            "PluginInstallButtons", "screenShareResize", "PluginDownloaderEverywhere", "SquareServers",
        ),
        // 1.1.27
        listOf(
            "ViewRaw",
        ),
        // 1.2.0
        listOf(
            "ProfileEffects", "UserDetails", "ProfileBoard", "BetterStatusIndicators", "ViewProfileImages",
        ),
        // 1.2.2
        listOf(
            "MainProfile", "HideServerBanners",
        ),
        // 1.2.3
        listOf(
            "HideChannelBanner",
        ),
        // 1.2.7
        listOf(
            "MediaCopyLink", "Frecents",
        ),
        // 1.2.9
        listOf(
            "GifTileStates", "KlipySearchLabel", "ThemeShortcut",
        ),
        // 1.2.13
        listOf(
            "ForumSearch", "FriendsTabs", "CollapsibleEmojiSections", "CleanChannels",
        ),
        // 1.2.14
        listOf(
            "LinkParentheses", "RoundedSpoilers", "allPluginsToggle", "SilentLeave", "ProfileActivities",
            "ShortStatusLine", "HideCreateGroupDm",
        ),
        // 1.2.16
        listOf(
            "SecurityAlerts", "EmptyTextGap",
        ),
        // 1.2.17
        listOf(
            "HideProfileNote", "HideOwnerCrown", "HideWelcomeButton",
        ),
        // 1.2.18
        listOf(
            "CollapsibleSettings", "BlurredSpoilers",
        ),
        // 1.2.19
        listOf(
            "LargerGroups",
        ),
        // 1.2.20
        listOf(
            "VoiceDisplayNames", "HideReadOnlyChatBox", "EnhancedRoleColors",
        ),
        // 1.2.21
        listOf(
            "NewThemes",
        ),
        // 1.2.22
        listOf(
            "FirstUnread", "StatusEmoji", "CallMuteBadges", "ProfileInHeader", "WholeMessagePress",
        ),
        // 1.2.25
        listOf(
            "ServerRules",
        ),
        // 1.2.26
        listOf(
            "ReplyPreviews", "PickerIconBar", "NewMemberBadge", "UnreadPins",
        ),
        // 1.2.27
        listOf(
            "HideCallLogs",
        ),
        // 1.2.28
        listOf(
            "PolicyUpdatesFix",
        ),
        // 1.2.29
        listOf(
            "copyToken",
        ),
        // 1.2.31
        listOf(
            "LockThreads", "Onboarding", "RulesIcon", "ModernChannelList", "DiscoverableLabel", "CloneChannels",
            "EmojiCache",
        ),
        // 1.2.32
        listOf(
            "welcomeReplies", "AutoShowSpoilers", "UncappedTimestamps", "Scout", "NoBurnIn", "Caffeinate", "Clump",
        ),
        // 1.2.34
        listOf(
            "AlwaysAnimate", "systemNames", "forwardLook", "NewIcons", "HideChatScrollbar",
            "SearchPreview", "FolderLine", "ReplyKeyboard", "TapVibration",
            "SendScroll", "EasyDismiss",
        ),
        // 1.2.35
        listOf(
            "enableTwoFactor", "accountChanges", "mediaHold",
        ),
        // 1.2.36
        listOf(
            "SentSpoilers", "QuickDownload", "HideMessageChatActions", "MemberLookup",
            "EditMessagesLocally", "GroupIcons", "ChannelFlash",
            "NotificationText", "SearchKept", "ReplyEdits", "DmListTop", "ThemeSchedule", "LetMeRead", "IRC",
        ),
        // 1.2.37
        listOf(
            "ModernMessageMenu", "ModernChatBox", "ModernChannelMenu", "ChannelMenu", "CopyLinks", "CopyToast",
        ),
        // 1.2.39
        listOf("EmojiMenu", "NavigationBar", "ReactionWidth", "NitroSpoof", "FakeStickers", "UserPFP", "UserBG", "FakeDecor"),
        // 1.2.41
        listOf("WidePanels", "SettingsSearch"),
        // 1.2.42
        listOf("channelThreadIcons", "NsfwFlash", "JumpButton", "PickerTopBar", "Glance"),
        // 1.2.43
        listOf("QuietNotifications"),
        // 1.2.44
        listOf("GalleryOrder", "ReactionNotifier", "ModernProfileBar", "EmbedMentions", "MissingMessages", "ThreadMenu"),
        // 1.2.46
        listOf("FixBluetoothAudioQuality", "PostMenu", "ServerIconQuality"),
        // 1.2.47
        listOf("SafeLogin", "EditDraft"),
        // 1.2.48
        listOf("ProfilePickers", "FriendCodes"),
        // 1.2.51
        listOf("FileNames", "ModernTypingLine", "HideMutedMentions", "SpoilerTaps", "VoiceActivities", "ThreadsButton", "StatusBubble"),
        // 1.2.52
        listOf("ActivityCards", "QuickMessageActions"),
        // 1.2.53
        listOf("SmallScreenSearch", "ModernProfile", "FollowAnnouncements", "OwnTyping"),
        // 1.2.54
        listOf("ProfileCaptcha"),
        // 1.2.55
        listOf("FakeProfileColors"),
        // 1.2.56
        listOf("PlayEmbeds", "PlainSymbols", "SettingsCards", "AnyEmojiFavorites", "DiscordSettingsCards", "ProfilePrivacy", "ChangelogColors", "NewServerSettings"),
        // 1.2.57
        listOf("SquareAvatars", "BuiltInCommands", "TabletLayout"),
        // 1.2.58
        listOf("EmojiPanel", "StayConnected", "HideEditProfileButtons"),
        // 1.2.59
        listOf("NoReactions", "UsedEmojisFirst"),
        // 1.2.60
        listOf("CardColors"),
        // 1.2.61
        listOf("SearchGap", "DeletedStatus", "DeleteStatusButton", "PingCorners", "ChannelTabs", "SearchScrollSaver"),
        // 1.2.62
        listOf("PictureQuality", "RoundCrop", "BigChangelogVersions", "TallChatBox", "HideChatStrip", "MemberListSpeed", "NewerFont", "CallSounds", "HideMemberListButtons"),
        // 1.2.63
        listOf("DownloadNames", "NitroSources", "CloneStickers", "ShowPerms", "SlowmodeQueue", "DataSaver"),
    )

    private val places = HashMap<String, Int>().apply {
        releases.forEachIndexed { place, ids -> for (id in ids) put(id, place) }
    }

    /** Higher for newer fixes, the same for those of one release. */
    fun of(fix: Fix): Int = places[fix.id] ?: releases.size

    /** By name, or with [newestFirst] by release and then by name. */
    fun order(newestFirst: Boolean): Comparator<Fix> = Comparator { a, b ->
        val age = if (newestFirst) of(b).compareTo(of(a)) else 0
        if (age != 0) age else a.title.compareTo(b.title, ignoreCase = true)
    }
}
