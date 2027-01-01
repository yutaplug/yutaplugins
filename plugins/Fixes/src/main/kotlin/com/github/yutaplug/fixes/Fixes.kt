package com.github.yutaplug.fixes

import android.content.Context
import com.aliucord.PluginManager
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.annotations.AliucordPlugin
import com.aliucord.api.CommandsAPI
import com.aliucord.api.SettingsAPI
import com.aliucord.entities.Plugin
import java.util.Locale
import com.github.yutaplug.fixes.devicestatus.DeviceStatusFix
import com.github.yutaplug.fixes.activities.ActivitiesFix
import com.github.yutaplug.fixes.addfriend.AddFriendFix
import com.github.yutaplug.fixes.anyemoji.AnyEmojiFavoritesFix
import com.github.yutaplug.fixes.appactivity.AppActivityFix
import com.github.yutaplug.fixes.attachmentpreview.AttachmentPreviewFix
import com.github.yutaplug.fixes.biolength.BioLengthFix
import com.github.yutaplug.fixes.builtincommands.BuiltInCommandsFix
import com.github.yutaplug.fixes.callmutebadges.CallMuteBadgesFix
import com.github.yutaplug.fixes.callsounds.CallSoundsFix
import com.github.yutaplug.fixes.changelogs.BigVersionsFix
import com.github.yutaplug.fixes.changelogs.ChangelogColorsFix
import com.github.yutaplug.fixes.changelogs.ChangelogScreen
import com.github.yutaplug.fixes.christmas.ChristmasFix
import com.github.yutaplug.fixes.compactmessages.CompactMessagesFix
import com.github.yutaplug.fixes.componentsv2.ComponentsV2Fix
import com.github.yutaplug.fixes.customstatus.StatusEmojiFix
import com.github.yutaplug.fixes.dmheader.DmHeaderFix
import com.github.yutaplug.fixes.dmlist.DmListTopFix
import com.github.yutaplug.fixes.dmlist.MessageRequestsList
import com.github.yutaplug.fixes.connectioninfo.ProfileConnections
import com.github.yutaplug.fixes.copyraw.CopyRawFix
import com.github.yutaplug.fixes.copytoast.CopyToastFix
import com.github.yutaplug.fixes.galleryorder.GalleryOrderFix
import com.github.yutaplug.fixes.datasaver.DataSaverFix
import com.github.yutaplug.fixes.deletedstatus.DeleteStatusButtonFix
import com.github.yutaplug.fixes.deletedstatus.DeletedStatusFix
import com.github.yutaplug.fixes.deleteserver.DeleteServerFix
import com.github.yutaplug.fixes.downloadnames.DownloadNamesFix
import com.github.yutaplug.fixes.embedmentions.EmbedMentionsFix
import com.github.yutaplug.fixes.embedplayer.PlayEmbedsFix
import com.github.yutaplug.fixes.missingmessages.MissingMessagesFix
import com.github.yutaplug.fixes.emojimenu.EmojiMenuFix
import com.github.yutaplug.fixes.navigationbar.NavigationBarFix
import com.github.yutaplug.fixes.reactionwidth.ReactionWidthFix
import com.github.yutaplug.fixes.twofactor.EnableTwoFactorFix
import com.github.yutaplug.fixes.accountchanges.AccountChangesFix
import com.github.yutaplug.fixes.editdraft.EditDraftFix
import com.github.yutaplug.fixes.editupdates.EditUpdatesFix
import com.github.yutaplug.fixes.replacedplugins.ReplacedPlugins
import com.github.yutaplug.fixes.replyedits.ReplyEditsFix
import com.github.yutaplug.fixes.emojinames.EmojiNamesFix
import com.github.yutaplug.fixes.filenames.FileNamesFix
import com.github.yutaplug.fixes.fontscale.TextSizeFromAppearance
import com.github.yutaplug.fixes.fakenitro.DecorFix
import com.github.yutaplug.fixes.fakenitro.FakeColorsFix
import com.github.yutaplug.fixes.fakenitro.FakeEmojisFix
import com.github.yutaplug.fixes.fakenitro.FakeStickersFix
import com.github.yutaplug.fixes.fakenitro.SourceLabelsFix
import com.github.yutaplug.fixes.fakenitro.UserBgFix
import com.github.yutaplug.fixes.fakenitro.UserPfpFix
import com.github.yutaplug.fixes.forward.ForwardFix
import com.github.yutaplug.fixes.forwardlook.ForwardLookFix
import com.github.yutaplug.fixes.forumbrowse.ForumBrowseFix
import com.github.yutaplug.fixes.forumtag.ForumTagsFix
import com.github.yutaplug.fixes.emojisections.EmojiSectionsFix
import com.github.yutaplug.fixes.friendstabs.FriendsTabsFix
import com.github.yutaplug.fixes.forms.FormsFix
import com.github.yutaplug.fixes.friend.FriendRequestsFix
import com.github.yutaplug.fixes.fullbio.FullBioFix
import com.github.yutaplug.fixes.gamementions.GameMentionsFix
import com.github.yutaplug.fixes.gifdownload.GifSaving
import com.github.yutaplug.fixes.gifpicker.GifPickerAnimationFix
import com.github.yutaplug.fixes.gifpicker.GifPickerCacheFix
import com.github.yutaplug.fixes.gifpicker.GifTileStatesFix
import com.github.yutaplug.fixes.gifpicker.KlipySearchLabelFix
import com.github.yutaplug.fixes.gifpicker.StickerPickerAnimationFix
import com.github.yutaplug.fixes.gifsticker.GifStickerFix
import com.github.yutaplug.fixes.accounts.AccountSwitcherFix
import com.github.yutaplug.fixes.channellist.CloseDmFix
import com.github.yutaplug.fixes.channellist.DmPinsFix
import com.github.yutaplug.fixes.channellist.FavoriteChannelsFix
import com.github.yutaplug.fixes.forumswipe.ForumPostSwipe
import com.github.yutaplug.fixes.friendnicknames.FriendNicknamesFix
import com.github.yutaplug.fixes.hapticfeedback.TapVibrationFix
import com.github.yutaplug.fixes.identity.DisplayNamePronounsFix
import com.github.yutaplug.fixes.imagedescriptions.AltText
import com.github.yutaplug.fixes.instantmessages.InstantSend
import com.github.yutaplug.fixes.ipv4first.IPv4FirstFix
import com.github.yutaplug.fixes.keepchannelscroll.ChannelListScroll
import com.github.yutaplug.fixes.layout.FixesShortcutFix
import com.github.yutaplug.fixes.messageapps.MessageAppsFix
import com.github.yutaplug.fixes.mediahold.MediaHoldFix
import com.github.yutaplug.fixes.messagepress.MessagePressFix
import com.github.yutaplug.fixes.discovery.ServerDiscoveryFix
import com.github.yutaplug.fixes.superreactions.SuperReactionsFix
import com.github.yutaplug.fixes.layout.HideCallButtonsFix
import com.github.yutaplug.fixes.layout.HideCallLogsFix
import com.github.yutaplug.fixes.layout.FolderLineFix
import com.github.yutaplug.fixes.layout.HideChatScrollbarFix
import com.github.yutaplug.fixes.layout.HideChatStripFix
import com.github.yutaplug.fixes.layout.HideDmSearchFix
import com.github.yutaplug.fixes.layout.HideChannelBannerFix
import com.github.yutaplug.fixes.layout.HideEditButtonsFix
import com.github.yutaplug.fixes.layout.HideFindFriendsFix
import com.github.yutaplug.fixes.layout.HideGiftButtonFix
import com.github.yutaplug.fixes.layout.HideInviteButtonFix
import com.github.yutaplug.fixes.layout.HideMemberButtonsFix
import com.github.yutaplug.fixes.layout.HideMemberListInviteFix
import com.github.yutaplug.fixes.layout.HideCreateGroupDmFix
import com.github.yutaplug.fixes.layout.HideMutedMentionsFix
import com.github.yutaplug.fixes.layout.HideNoteFix
import com.github.yutaplug.fixes.layout.HideOwnerCrownFix
import com.github.yutaplug.fixes.readonlychatbox.HideReadOnlyChatBoxFix
import com.github.yutaplug.fixes.emojiorder.UsedEmojisFirstFix
import com.github.yutaplug.fixes.layout.HideReactionsFix
import com.github.yutaplug.fixes.layout.HideTopBarItemsFix
import com.github.yutaplug.fixes.layout.HideWelcomeButtonFix
import com.github.yutaplug.fixes.silentleave.SilentLeaveFix
import com.github.yutaplug.fixes.sentspoilers.SentSpoilersFix
import com.github.yutaplug.fixes.groupicons.GroupIconsFix
import com.github.yutaplug.fixes.channelflash.ChannelFlashFix
import com.github.yutaplug.fixes.channelmedia.ChannelMediaFix
import com.github.yutaplug.fixes.unreadchat.UnreadMessagesFix
import com.github.yutaplug.fixes.serverrules.ServerRulesFix
import com.github.yutaplug.fixes.linkparens.LinkParenthesesFix
import com.github.yutaplug.fixes.emptytext.EmptyTextGapFix
import com.github.yutaplug.fixes.securityalerts.SecurityAlertsFix
import com.github.yutaplug.fixes.spoilercorners.SpoilerBlurFix
import com.github.yutaplug.fixes.spoilercorners.SpoilerCornersFix
import com.github.yutaplug.fixes.activitycards.ActivityCardsFix
import com.github.yutaplug.fixes.profileactivities.ProfileActivitiesFix
import com.github.yutaplug.fixes.squareavatars.SquareAvatarsFix
import com.github.yutaplug.fixes.statusbubble.StatusBubbleFix
import com.github.yutaplug.fixes.statusline.StatusLineFix
import com.github.yutaplug.fixes.stayconnected.StayConnectedFix
import com.github.yutaplug.fixes.tabletlayout.TabletLayoutFix
import com.github.yutaplug.fixes.tallchatbox.TallChatBoxFix
import com.github.yutaplug.fixes.reactionsheet.ReactionsSheetFix
import com.github.yutaplug.fixes.layout.SkipLinkWarningFix
import com.github.yutaplug.fixes.largergroups.LargerGroupsFix
import com.github.yutaplug.fixes.newthemes.NewThemesFix
import com.github.yutaplug.fixes.leaderboard.LeaderboardMessagesFix
import com.github.yutaplug.fixes.logs.DebugPageSwapFix
import com.github.yutaplug.fixes.logs.HomeScreenLog
import com.github.yutaplug.fixes.logs.ImageLoadLog
import com.github.yutaplug.fixes.markdown.MarkdownLook
import com.github.yutaplug.fixes.membersince.MemberSinceFix
import com.github.yutaplug.fixes.profileboard.ProfileBoardFix
import com.github.yutaplug.fixes.profileimages.ProfileImagesFix
import com.github.yutaplug.fixes.profilepickers.ProfilePickersFix
import com.github.yutaplug.fixes.markdown.ModernMarkdown
import com.github.yutaplug.fixes.mediapermission.MediaPermissionFix
import com.github.yutaplug.fixes.mediadim.MediaDimFix
import com.github.yutaplug.fixes.mediadownload.MediaDownloadFix
import com.github.yutaplug.fixes.mentionedusers.MentionedUsersFix
import com.github.yutaplug.fixes.messagelink.InAppLinks
import com.github.yutaplug.fixes.localedits.LocalEditsFix
import com.github.yutaplug.fixes.memberlookup.MemberLookupFix
import com.github.yutaplug.fixes.messagelinkcopy.CopyLinkFix
import com.github.yutaplug.fixes.messagemenu.MenuFix
import com.github.yutaplug.fixes.messagemenu.MessageMenuFix
import com.github.yutaplug.fixes.channelmenu.ChannelLinkFix
import com.github.yutaplug.fixes.channelmenu.ChannelMenuFix
import com.github.yutaplug.fixes.channelmenu.FollowRowFix
import com.github.yutaplug.fixes.channelmenu.PostMenuFix
import com.github.yutaplug.fixes.channelmenu.ThreadMenuFix
import com.github.yutaplug.fixes.pluginbrowser.PluginBrowserFix
import com.github.yutaplug.fixes.themeschedule.ThemeScheduleFix
import com.github.yutaplug.fixes.themeshortcut.ThemeShortcutFix
import com.github.yutaplug.fixes.plugininstall.InstallAnywhereFix
import com.github.yutaplug.fixes.plugininstall.PluginInstallFix
import com.github.yutaplug.fixes.screenshare.ScreenShareResizeFix
import com.github.yutaplug.fixes.archivedthreads.ArchivedThreadsFix
import com.github.yutaplug.fixes.messagewidth.FullWidthRows
import com.github.yutaplug.fixes.newbadges.NewBadgesFix
import com.github.yutaplug.fixes.newerfont.NewerFontFix
import com.github.yutaplug.fixes.newemojis.NewEmojisFix
import com.github.yutaplug.fixes.newicons.NewIconsFix
import com.github.yutaplug.fixes.nsfwflash.NsfwFlashFix
import com.github.yutaplug.fixes.spoilertaps.SpoilerTapsFix
import com.github.yutaplug.fixes.jumpbutton.JumpButtonFix
import com.github.yutaplug.fixes.pickertopbar.PickerTopBarFix
import com.github.yutaplug.fixes.emojipanel.EmojiPanelFix
import com.github.yutaplug.fixes.dmpreviews.DmPreviewsFix
import com.github.yutaplug.fixes.profileprivacy.ProfilePrivacyFix
import com.github.yutaplug.fixes.reactionpopups.ReactionPopupsFix
import com.github.yutaplug.fixes.newlinks.DiscordLinkMentions
import com.github.yutaplug.fixes.notificationtext.NotificationTextFix
import com.github.yutaplug.fixes.notifications.NotificationSettings
import com.github.yutaplug.fixes.pasteimages.PasteImagesFix
import com.github.yutaplug.fixes.pictureupload.PictureQualityFix
import com.github.yutaplug.fixes.pictureupload.RoundCropFix
import com.github.yutaplug.fixes.pingcorners.PingCornersFix
import com.github.yutaplug.fixes.profilecaptcha.ProfileCaptchaFix
import com.github.yutaplug.fixes.profilestyles.ProfileStylesFix
import com.github.yutaplug.fixes.readablenames.ReadableNamesFix
import com.github.yutaplug.fixes.rolecolors.EnhancedRoleColorsFix
import com.github.yutaplug.fixes.voicenames.VoiceDisplayNamesFix
import com.github.yutaplug.fixes.qrlogin.QrLoginFix
import com.github.yutaplug.fixes.quickbar.QuickBarFix
import com.github.yutaplug.fixes.quietnotifications.QuietNotificationsFix
import com.github.yutaplug.fixes.readonlykeyboard.ReadOnlyKeyboardFix
import com.github.yutaplug.fixes.reportmenus.ReportMenusBackport
import com.github.yutaplug.fixes.reportraid.RaidReportRow
import com.github.yutaplug.fixes.savedmessages.BookmarksFix
import com.github.yutaplug.fixes.savedmessages.RemindersFix
import com.github.yutaplug.fixes.screenrefresh.ScreenRefreshFix
import com.github.yutaplug.fixes.searchfilters.SearchFiltersFix
import com.github.yutaplug.fixes.searchgap.SearchGapFix
import com.github.yutaplug.fixes.searchhistory.ClearedSearchHistory
import com.github.yutaplug.fixes.searchkept.SearchKeptFix
import com.github.yutaplug.fixes.searchmenu.SearchMessageMenuFix
import com.github.yutaplug.fixes.searchplace.SearchPlaceFix
import com.github.yutaplug.fixes.searchpreview.SearchPreviewFix
import com.github.yutaplug.fixes.serverhold.ServerHoldFix
import com.github.yutaplug.fixes.servericons.ServerIconQualityFix
import com.github.yutaplug.fixes.servernickname.NicknameWithoutNitro
import com.github.yutaplug.fixes.serversettings.ServerSettingsLists
import com.github.yutaplug.fixes.serversheet.ServerSheetLayout
import com.github.yutaplug.fixes.showspoilers.ShowSpoilersFix
import com.github.yutaplug.fixes.settings.SavedSettings
import com.github.yutaplug.fixes.signin.SafeLoginFix
import com.github.yutaplug.fixes.smallscreensearch.SmallScreenSearchFix
import com.github.yutaplug.fixes.slashcommands.SlashCommandsFix
import com.github.yutaplug.fixes.stickerpaste.StickerInChatBox
import com.github.yutaplug.fixes.taptargets.TapTargetsFix
import com.github.yutaplug.fixes.textpreview.TextPreviewFix
import com.github.yutaplug.fixes.audioplayer.AudioPlayerFix
import com.github.yutaplug.fixes.time.TimeMention
import com.github.yutaplug.fixes.typingmarkdown.TypingMarkdownFix
import com.github.yutaplug.fixes.inapppopups.InAppPopupsFix
import com.github.yutaplug.fixes.policyupdates.PolicyUpdatesFix
import com.github.yutaplug.fixes.voicemessages.VoiceMessagesFix
import com.github.yutaplug.fixes.expandedsheets.ExpandedSheetsFix
import com.github.yutaplug.fixes.easysheets.EasyDismissFix
import com.github.yutaplug.fixes.sendscroll.SendScrollFix
import com.github.yutaplug.fixes.mediagroups.MediaGroupsFix
import com.github.yutaplug.fixes.pastegifs.PasteGifsFix
import com.github.yutaplug.fixes.silenttyping.SilentTypingFix
import com.github.yutaplug.fixes.slowmodequeue.SlowmodeQueueFix
import com.github.yutaplug.fixes.owntyping.OwnTypingFix
import com.github.yutaplug.fixes.nodeleteconfirm.NoDeleteConfirmFix
import com.github.yutaplug.fixes.hideblocked.HideBlockedMessagesFix
import com.github.yutaplug.fixes.nolinkify.NoNumberLinksFix
import com.github.yutaplug.fixes.olderscroll.OlderMessagesScrollFix
import com.github.yutaplug.fixes.imagesearch.ReverseImageSearchFix
import com.github.yutaplug.fixes.appresponses.DeleteAppResponsesFix
import com.github.yutaplug.fixes.markallread.MarkAllReadFix
import com.github.yutaplug.fixes.threadperms.ThreadPermissionsFix
import com.github.yutaplug.fixes.recentavatars.RecentAvatarsFix
import com.github.yutaplug.fixes.frecents.FrecentsFix
import com.github.yutaplug.fixes.nocopyembeds.NoCopyEmbedsFix
import com.github.yutaplug.fixes.memberlistroles.RoleHeaderNames
import com.github.yutaplug.fixes.memberlistspeed.MemberListSpeedFix
import com.github.yutaplug.fixes.messagegestures.SwipeToReplyFix
import com.github.yutaplug.fixes.messagegrouping.MessageGroupingFix
import com.github.yutaplug.fixes.messagegestures.TapTapFix
import com.github.yutaplug.fixes.blockcalls.HideIncomingCallsFix
import com.github.yutaplug.fixes.copyuserinfo.CopyUserInfoFix
import com.github.yutaplug.fixes.copytoken.CopyTokenFix
import com.github.yutaplug.fixes.lockthread.LockThreadFix
import com.github.yutaplug.fixes.mainprofile.MainProfileFix
import com.github.yutaplug.fixes.mediacopylink.MediaCopyLinkFix
import com.github.yutaplug.fixes.serverbanners.HideServerBannersFix
import com.github.yutaplug.fixes.modactions.HideModActionsFix
import com.github.yutaplug.fixes.calltime.CallTimeFix
import com.github.yutaplug.fixes.layout.BiggerMediaPickerFix
import com.github.yutaplug.fixes.layout.ChannelSpacingFix
import com.github.yutaplug.fixes.layout.ChannelThreadIconsFix
import com.github.yutaplug.fixes.layout.SpacedChannelNamesFix
import com.github.yutaplug.fixes.layout.ThreadsButtonFix
import com.github.yutaplug.fixes.layout.UncappedTimestampsFix
import com.github.yutaplug.fixes.layout.CollapsedCategoriesFix
import com.github.yutaplug.fixes.layout.CollapsibleSettingsFix
import com.github.yutaplug.fixes.layout.ServerIconShapeFix
import com.github.yutaplug.fixes.layout.DiscordCardsFix
import com.github.yutaplug.fixes.layout.SettingsCardsFix
import com.github.yutaplug.fixes.videozoom.VideoZoomFix
import com.github.yutaplug.fixes.devices.DevicesFix
import com.github.yutaplug.fixes.skintones.SkinTonesFix
import com.github.yutaplug.fixes.pluginsfilter.PluginsFilterFix
import com.github.yutaplug.fixes.allplugins.AllPluginsToggleFix
import com.github.yutaplug.fixes.alwaysanimate.AlwaysAnimateFix
import com.github.yutaplug.fixes.bluetoothcalls.BluetoothCallsFix
import com.github.yutaplug.fixes.newmember.NewMemberBadgeFix
import com.github.yutaplug.fixes.onboarding.OnboardingFix
import com.github.yutaplug.fixes.rulesicon.RulesIconFix
import com.github.yutaplug.fixes.pickericons.PickerIconBarFix
import com.github.yutaplug.fixes.replypreviews.ReplyPreviewFix
import com.github.yutaplug.fixes.modernlayout.CardColorsFix
import com.github.yutaplug.fixes.modernlayout.ModernChannelMenuFix
import com.github.yutaplug.fixes.modernlayout.ModernChatBoxFix
import com.github.yutaplug.fixes.modernlayout.ModernMessageMenuFix
import com.github.yutaplug.fixes.modernlayout.ProfileBarFix
import com.github.yutaplug.fixes.modernlayout.TypingLineFix
import com.github.yutaplug.fixes.modernlist.ModernListFix
import com.github.yutaplug.fixes.modernprofile.ModernProfileFix
import com.github.yutaplug.fixes.discoverable.DiscoverableLabelFix
import com.github.yutaplug.fixes.clonechannel.CloneChannelFix
import com.github.yutaplug.fixes.clonesticker.CloneStickerFix
import com.github.yutaplug.fixes.showperms.ShowPermissionsFix
import com.github.yutaplug.fixes.emojicache.EmojiCacheFix
import com.github.yutaplug.fixes.replykeyboard.ReplyKeyboardFix
import com.github.yutaplug.fixes.plainsymbols.PlainSymbolsFix
import com.github.yutaplug.fixes.unreadpins.UnreadPinsFix
import com.github.yutaplug.fixes.systemnames.SystemNamesFix
import com.github.yutaplug.fixes.updater.UpdaterFix
import com.github.yutaplug.fixes.videodecoder.VideoDecoderFix
import com.github.yutaplug.fixes.videoawake.VideoAwakeFix
import com.github.yutaplug.fixes.videoresume.VideoResumeFix
import com.github.yutaplug.fixes.viewraw.ViewRawFix
import com.github.yutaplug.fixes.voice.VoiceFix
import com.github.yutaplug.fixes.voiceactivities.VoiceActivitiesFix
import com.github.yutaplug.fixes.voicechannelmenu.VoiceChannelSheet
import com.github.yutaplug.fixes.voiceself.VoiceSelfFix
import com.github.yutaplug.fixes.welcomereplies.WelcomeRepliesFix
import com.github.yutaplug.fixes.widepanels.WidePanelsFix
import com.github.yutaplug.fixes.settingssearch.SettingsSearchFix
import com.github.yutaplug.fixes.newserversettings.NewServerSettingsFix

@AliucordPlugin(requiresRestart = true)
class Fixes : Plugin() {
    /** These two work together: a scheduled theme is drawn by New themes while that's on. */
    internal val newThemes = NewThemesFix()
    internal val themeSchedule = ThemeScheduleFix()

    /** Asked by the settings' pages. */
    internal val settingsCards = SettingsCardsFix()

    /** Newer server settings puts its list on cards with this one. */
    private val discordCards = DiscordCardsFix()

    /** Fixes for what's broken in Discord 126.21. On by default. */
    private val essential: List<Fix> = listOf(
        UpdaterFix(),
        MissingMessagesFix(),
        MessagePressFix(),
        MediaHoldFix(),
        EmojiMenuFix(),
        NavigationBarFix(),
        ReactionWidthFix(),
        WidePanelsFix(),
        StatusEmojiFix(),
        DeletedStatusFix(),
        DeleteStatusButtonFix(),
        VoiceFix(),
        VoiceDisplayNamesFix(),
        NewBadgesFix(),
        ViewRawFix(),
        LinkParenthesesFix(),
        SpoilerCornersFix(),
        SentSpoilersFix(),
        SpoilerTapsFix(),
        GroupIconsFix(),
        FileNamesFix(),
        PingCornersFix(),
        ChannelFlashFix(),
        NsfwFlashFix(),
        DmListTopFix(),
        SecurityAlertsFix(),
        CopyTokenFix(),
        TextSizeFromAppearance(),
        FriendRequestsFix(),
        SavedSettings(),
        InAppLinks(),
        ArchivedThreadsFix(),
        LockThreadFix(),
        WelcomeRepliesFix(),
        SystemNamesFix(),
        VideoAwakeFix(),
        ThreadPermissionsFix(),
        MentionedUsersFix(),
        ReplyPreviewFix(),
        ClearedSearchHistory(),
        SearchKeptFix(),
        SearchGapFix(),
        SmallScreenSearchFix(),
        ServerSheetLayout(),
        NicknameWithoutNitro(),
        ServerSettingsLists(),
        DeleteServerFix(),
        EnableTwoFactorFix(),
        AccountChangesFix(),
        ProfileCaptchaFix(),
        ServerHoldFix(),
        ServerIconQualityFix(),
        PictureQualityFix(),
        ServerRulesFix(),
        QrLoginFix(),
        SafeLoginFix(),
        FullWidthRows(),
        GifSaving(),
        DownloadNamesFix(),
        GifStickerFix(),
        TypingMarkdownFix(),
        GifPickerAnimationFix(),
        GifTileStatesFix(),
        KlipySearchLabelFix(),
        StickerPickerAnimationFix(),
        PickerIconBarFix(),
        MediaPermissionFix(),
        AttachmentPreviewFix(),
        GalleryOrderFix(),
        EmbedMentionsFix(),
        VideoDecoderFix(),
        IPv4FirstFix(),
        ScreenRefreshFix(),
        AppActivityFix(),
        ReadOnlyKeyboardFix(),
        HideReadOnlyChatBoxFix(),
        EditUpdatesFix(),
        EditDraftFix(),
        ReplyEditsFix(),
        CopyRawFix(),
        CopyLinkFix(),
        ChannelLinkFix(),
        CopyToastFix(),
        PluginBrowserFix(),
        PluginInstallFix(),
        ThemeShortcutFix(),
        ScreenShareResizeFix(),
        EmojiNamesFix(),
        FullBioFix(),
        ForumPostSwipe(),
        InAppPopupsFix(),
        NotificationTextFix(),
        QuietNotificationsFix(),
        PolicyUpdatesFix(),
        PluginsFilterFix(),
        AllPluginsToggleFix(),
        TapTargetsFix(),
        DebugPageSwapFix(),
        RoleHeaderNames(),
        MemberListSpeedFix(),
        OlderMessagesScrollFix(),
        MainProfileFix(),
        MediaCopyLinkFix(),
        PlayEmbedsFix(),
        ChristmasFix(),
    )

    /** Features from newer Discord. Off until turned on: asked once with [BackportsDialog], and again for new ones. */
    private val backports: List<Fix> = listOf(
        SettingsSearchFix(),
        ModernMarkdown(),
        DiscordLinkMentions(),
        SlashCommandsFix(),
        BuiltInCommandsFix(),
        ComponentsV2Fix(),
        FormsFix(),
        GameMentionsFix(),
        SilentLeaveFix(),
        ProfileActivitiesFix(),
        StatusLineFix(),
        StatusBubbleFix(),
        TimeMention(),
        AltText(),
        ForumTagsFix(),
        ForumBrowseFix(),
        PostMenuFix(),
        FriendsTabsFix(),
        EmojiSectionsFix(),
        UsedEmojisFirstFix(),
        NotificationSettings(),
        ReportMenusBackport(),
        RaidReportRow(),
        ProfileConnections(),
        BioLengthFix(),
        LeaderboardMessagesFix(),
        VoiceSelfFix(),
        VoiceChannelSheet(),
        PasteImagesFix(),
        VideoResumeFix(),
        TextPreviewFix(),
        AudioPlayerFix(),
        NewEmojisFix(),
        PlainSymbolsFix(),
        ForwardFix(),
        MessageAppsFix(),
        DeleteAppResponsesFix(),
        ServerDiscoveryFix(),
        SuperReactionsFix(),
        ActivitiesFix(),
        RecentAvatarsFix(),
        RoundCropFix(),
        FrecentsFix(),
        BookmarksFix(),
        RemindersFix(),
        CloseDmFix(),
        DmPinsFix(),
        FavoriteChannelsFix(),
        FriendNicknamesFix(),
        AddFriendFix(),
        AccountSwitcherFix(),
        DisplayNamePronounsFix(),
        ProfilePickersFix(),
        VoiceMessagesFix(),
        DevicesFix(),
        SkinTonesFix(),
        MediaGroupsFix(),
        ChannelMediaFix(),
        CallTimeFix(),
        CallSoundsFix(),
        VoiceActivitiesFix(),
        ProfileStylesFix(),
        EnhancedRoleColorsFix(),
        MemberSinceFix(),
        NewMemberBadgeFix(),
        UnreadPinsFix(),
        ProfileBoardFix(),
        LargerGroupsFix(),
        newThemes,
        CallMuteBadgesFix(),
        DmHeaderFix(),
        OnboardingFix(),
        RulesIconFix(),
        DiscoverableLabelFix(),
        CloneChannelFix(),
        FollowRowFix(),
        SearchFiltersFix(),
        SearchPreviewFix(),
        MessageGroupingFix(),
        TapVibrationFix(),
        SendScrollFix(),
        JumpButtonFix(),
        PickerTopBarFix(),
        DmPreviewsFix(),
        ReactionPopupsFix(),
        ProfilePrivacyFix(),
        NewServerSettingsFix(discordCards),
    )

    /** "Favorite any emoji" sends its emojis with this one's options. */
    private val fakeEmojis = FakeEmojisFix()

    /** Nitro features without Nitro: behind one "Fake Nitro" row on the Other tab. */
    private val fakeNitro: List<Fix> = listOf(
        fakeEmojis,
        FakeStickersFix(),
        UserPfpFix(),
        UserBgFix(),
        DecorFix(),
        FakeColorsFix(),
        SourceLabelsFix(),
    )

    /** Optional changes. Off until turned on. */
    private val other: List<Fix> = fakeNitro + listOf(
        AnyEmojiFavoritesFix(fakeEmojis),
        CloneStickerFix(),
        InstantSend(),
        StickerInChatBox(),
        SearchMessageMenuFix(),
        SearchPlaceFix(),
        MediaDimFix(),
        ChannelListScroll(),
        ExpandedSheetsFix(),
        EasyDismissFix(),
        VideoZoomFix(),
        // Was Essential; made optional and off for everyone.
        GifPickerCacheFix(),
        EmojiCacheFix(),
        DataSaverFix(),
        PasteGifsFix(),
        SilentTypingFix(),
        OwnTypingFix(),
        SlowmodeQueueFix(),
        NoDeleteConfirmFix(),
        HideBlockedMessagesFix(),
        NoNumberLinksFix(),
        ShowSpoilersFix(),
        NoCopyEmbedsFix(),
        TapTapFix(),
        QuickBarFix(),
        SwipeToReplyFix(),
        ReplyKeyboardFix(),
        TallChatBoxFix(),
        ReverseImageSearchFix(),
        MarkAllReadFix(),
        UnreadMessagesFix(),
        SkipLinkWarningFix(),
        HideIncomingCallsFix(),
        CopyUserInfoFix(),
        ShowPermissionsFix(),
        MemberLookupFix(),
        LocalEditsFix(),
        InstallAnywhereFix(),
        DeviceStatusFix(),
        ProfileImagesFix(),
        HideServerBannersFix(),
        AlwaysAnimateFix(),
        BluetoothCallsFix(),
        StayConnectedFix(),
    )

    /** Layout fixes that hide a part of the app: listed behind one "Hide elements" row on the Layout tab. */
    private val hiding: List<Fix> = listOf(
        HideGiftButtonFix(),
        HideInviteButtonFix(),
        HideMemberListInviteFix(),
        HideCreateGroupDmFix(),
        HideFindFriendsFix(),
        HideDmSearchFix(),
        HideChannelBannerFix(),
        HideCallButtonsFix(),
        HideCallLogsFix(),
        HideModActionsFix(),
        HideMutedMentionsFix(),
        HideNoteFix(),
        HideEditButtonsFix(),
        HideOwnerCrownFix(),
        HideReactionsFix(),
        HideWelcomeButtonFix(),
        HideTopBarItemsFix(),
        HideMemberButtonsFix(),
        HideChatScrollbarFix(),
        HideChatStripFix(),
        ChannelThreadIconsFix(),
    )

    /** Newer Discord's look for parts of the app, one fix per part: behind one "Modern layout" row on the Layout tab. */
    private val modern: List<Fix> = listOf(
        ModernListFix(),
        ModernChatBoxFix(),
        EmojiPanelFix(),
        TypingLineFix(),
        ModernMessageMenuFix(),
        ModernChannelMenuFix(),
        ProfileBarFix(),
        ActivityCardsFix(),
        ModernProfileFix(),
        NewerFontFix(),
    )

    /** Settings on rounded cards: behind one "Cards" row on the Layout tab, with the parts of [modern] that are cards. */
    private val cards: List<Fix> = listOf(CardColorsFix(), settingsCards, discordCards)

    /**
     * How the app looks: hidden buttons and other layouts. Off until turned on. Tablet layout starts first, as it always
     * did before Floating profile bar, which uses the same row. Card colors is before what it colors.
     */
    private val layout: List<Fix> = listOf<Fix>(TabletLayoutFix()) + hiding + cards + modern + listOf(
        ReactionsSheetFix(),
        FixesShortcutFix(),
        ChangelogColorsFix(),
        BigVersionsFix(),
        BiggerMediaPickerFix(),
        ChannelMenuFix(),
        ThreadMenuFix(),
        ChannelSpacingFix(),
        CollapsedCategoriesFix(),
        CollapsibleSettingsFix(),
        CompactMessagesFix(),
        FolderLineFix(),
        ServerIconShapeFix(),
        SquareAvatarsFix(),
        SpacedChannelNamesFix(),
        ThreadsButtonFix(),
        UncappedTimestampsFix(),
        EmptyTextGapFix(),
        ForwardLookFix(),
        MediaDownloadFix(),
        MessageMenuFix(),
        NewIconsFix(),
        ReadableNamesFix(),
        SpoilerBlurFix(),
        themeSchedule,
    )

    internal val fixes: List<Fix> = essential + backports + other + layout

    internal val markdown: ModernMarkdown get() = fixes.first { it is ModernMarkdown } as ModernMarkdown

    /** The plugin's slash commands, for fixes that add one (Plugin.commands is protected). */
    internal val commandsApi: CommandsAPI get() = commands

    /** The way back to the plugins Fixes replaces, on a page of the settings. */
    internal val replacedPlugins = ReplacedPlugins(this)

    @Volatile private var running = false

    /** Turned-on fixes still waiting for the plugins they replace to be disabled, with those plugins. */
    private val waiting = LinkedHashMap<Fix, List<String>>()

    init {
        ResourceIds.install()
        saveSafely()
        for (fix in essential) fix.category = Category.ESSENTIAL
        for (fix in backports) fix.category = Category.BACKPORTS
        for (fix in other) fix.category = Category.OTHER
        for (fix in layout) fix.category = Category.LAYOUT
        for (fix in hiding) fix.group = FixGroup.HIDE
        for (fix in modern) fix.group = FixGroup.MODERN
        for (fix in cards) {
            fix.group = FixGroup.CARDS
            if (fix is CardColorsFix) fix.alsoInGroup = FixGroup.MODERN
        }
        // Modern layout's that are cards too.
        for (fix in modern) {
            if (fix is ModernChatBoxFix || fix is ModernMessageMenuFix || fix is ModernChannelMenuFix || fix is ProfileBarFix) {
                fix.alsoInGroup = FixGroup.CARDS
            }
        }
        // A backport, but it changes how a screen looks too.
        for (fix in backports) if (fix is NewServerSettingsFix) fix.alsoInGroup = FixGroup.MODERN
        for (fix in fakeNitro) fix.group = FixGroup.NITRO
        settingsTab = SettingsTab(FixesSettings::class.java, SettingsTab.Type.PAGE).withArgs(this)
    }

    /** Replaces the settings Aliucord made for the plugin, before anything reads them. */
    private fun saveSafely() {
        try {
            Plugin::class.java.getDeclaredField("settings").apply { isAccessible = true }.set(this, SafeSettings("Fixes"))
        } catch (e: Throwable) {
            logger.error("Couldn't switch to the safe settings", e)
        }
    }

    /** Saves all settings [change] sets in one go, so a crash can't leave only some of them saved. */
    private fun saveTogether(change: () -> Unit) {
        val safe = settings as? SafeSettings
        if (safe != null) safe.together(change) else change()
    }

    override fun start(context: Context) {
        running = true
        OpenActivities.start()
        ReplacePluginsDialog.patch(patcher)
        ReplacePluginsDialog.uninstallByDefault = uninstallReplaced
        BackportsDialog.patch(patcher)
        fixes.forEach { it.attach(this, patcher) }
        // Before anything else writes settings: whether Fixes ran before (an update) or was just installed.
        var askBackports = false
        saveTogether {
            askBackports = prepareBackportsQuestion()
            migrateMarkdownSettings()
            importLegacySettings()
            mediaGroupsBackOn()
            turnOffOnce("GifPickerCache", GIF_CACHE_TURNED_OFF)
            oldAudioLayoutMerged()
            copyMediaMerged()
            threadIconsSplitOff()
            typingLineSplitOff()
            UnreadMessagesFix.mergeOldSwitches(settings)
            EmojiPanelFix.splitOldOption(settings)
        }
        ImageLoadLog.patch(patcher)
        HomeScreenLog.start(patcher)
        GuildListDrag.patch(patcher)
        MessageRequestsList.patch(patcher)
        ChangelogScreen.patch(patcher)
        for (fix in fixes) if (fix is MenuFix) fix.watchRows(patcher)
        RestartBar.patch(patcher)
        followConflicts()

        // A fix never runs next to the plugin it replaces, so the two don't patch the same things. A plugin is
        // only replaced once the fix is on, and after you confirm it from the popup (or the fix's switch).
        val enabled = LegacyPlugins.enabled(fixes.flatMap { it.replaces })
        // A kept plugin that was since uninstalled or disabled is forgotten, so installing it again asks again.
        val kept = keptPlugins()
        if (kept.any { it !in enabled }) settings.setString(KEPT_PLUGINS, kept.filter { it in enabled }.joinToString(","))
        waiting.clear()
        for (fix in fixes) {
            if (!isFixEnabled(fix)) continue
            // Off while a plugin it can't run with is on (a custom theme plugin for New themes), without asking.
            if (enabledConflicts(fix).isNotEmpty()) {
                logger.info("${fix.title} stays off: ${enabledConflicts(fix).joinToString()} is enabled")
                continue
            }
            val plugins = fix.replaces.filter { it in enabled }
            if (plugins.isEmpty()) startFix(fix, context) else waiting[fix] = plugins
        }
        themeSchedule.restoreLeftover()
        // The backports question comes first: picking a backport there replaces its plugin without asking again.
        if (askBackports) askBackports() else if (waiting.isNotEmpty()) askToReplace()
    }

    override fun stop(context: Context) {
        running = false
        fixes.forEach { stopFix(it, context) }
        waiting.clear()
        BackportsDialog.cancel()
        ReplacePluginsDialog.cancel()
        patcher.unpatchAll()
        HomeScreenLog.stop()
        OpenActivities.stop()
    }

    internal fun isFixEnabled(fix: Fix): Boolean =
        fix.disabledReason == null &&
            if (fix.secret) fix.enabledByDefault else settings.getBool(enabledKey(fix), fix.enabledByDefault)

    /** Whether Discord's icons are the newer ones: Newer icons, or the old NewIcons plugin it replaced, is on. */
    internal fun hasNewIcons(): Boolean =
        fixes.any { it is NewIconsFix && it.started } ||
            // Aliucord says a plugin that isn't installed is enabled.
            (PluginManager.plugins.containsKey("NewIcons") && PluginManager.isPluginEnabled("NewIcons"))

    /** Whether [fix] is on and running, or about to: on, and not waiting for a plugin to be replaced. */
    internal fun isFixActive(fix: Fix): Boolean =
        isFixEnabled(fix) && enabledReplaced(fix).isEmpty() && enabledConflicts(fix).isEmpty()

    /** The enabled plugins [fix] replaces, which are disabled when it's turned on. */
    internal fun enabledReplaced(fix: Fix): List<String> {
        val enabled = LegacyPlugins.enabled(fix.replaces)
        return fix.replaces.filter { it in enabled }
    }

    /** The enabled plugins [fix] can't run with ([Fix.conflictsWith]): it stays off while there are any. */
    internal fun enabledConflicts(fix: Fix): List<String> {
        if (fix.conflictsWith.isEmpty()) return emptyList()
        val enabled = LegacyPlugins.enabled(fix.conflictsWith)
        return fix.conflictsWith.filter { it in enabled }
    }

    /** Called by the Themes plugin (by name) when what its custom themes set changed, before it restarts the screens. */
    @Suppress("unused")
    fun customThemeChanged() {
        if (!running) return
        for (fix in fixes) if (fix is NewThemesFix && fix.started) fix.customThemeChanged()
    }

    /**
     * A plugin [Fix.conflictsWith] names can be turned on or off while the app runs (the Plugins page, Enable all):
     * a fix it blocks stops as it starts, and starts again once it's stopped. Aliucord calls these only then (and once
     * per plugin at startup, already accounted for), so they cost nothing otherwise.
     */
    private fun followConflicts() {
        val conflicting = fixes.flatMap { it.conflictsWith }.map { it.lowercase(Locale.ROOT) }.toSet()
        if (conflicting.isEmpty()) return
        patcher.patch(
            PluginManager::class.java.getDeclaredMethod("startPlugin", String::class.java),
            Hook { call ->
                val name = (call.args[0] as? String)?.lowercase(Locale.ROOT) ?: return@Hook
                if (!running || name !in conflicting) return@Hook
                for (fix in fixes) {
                    if (!fix.started || fix.conflictsWith.none { it.lowercase(Locale.ROOT) == name }) continue
                    logger.info("${fix.title} stops: the ${call.args[0]} plugin was turned on")
                    stopFix(fix, Utils.appContext)
                }
            },
        )
        patcher.patch(
            PluginManager::class.java.getDeclaredMethod("stopPlugin", String::class.java),
            Hook { call ->
                val name = (call.args[0] as? String)?.lowercase(Locale.ROOT) ?: return@Hook
                if (running && name in conflicting) startUnblocked()
            },
        )
    }

    /**
     * Turns [fix] on or off. Turning it on disables the plugins it replaces, so confirm that first. With
     * [disableConflicts] (its own switch, after a confirmation) it also disables the plugins it can't run with, never
     * uninstalling them; otherwise it stays off while they're enabled.
     */
    internal fun setFixEnabled(fix: Fix, enabled: Boolean, disableConflicts: Boolean = false) {
        settings.setBool(enabledKey(fix), enabled)
        waiting.remove(fix)
        if (running) {
            if (enabled) {
                val replaced = enabledReplaced(fix)
                if (uninstallReplaced) uninstall(replaced) else disable(replaced)
                if (disableConflicts) disable(enabledConflicts(fix))
                if (enabledConflicts(fix).isEmpty()) startFix(fix, Utils.appContext)
            } else {
                stopFix(fix, Utils.appContext)
            }
            try {
                fix.onToggled()
            } catch (error: Throwable) {
                logger.error("Could not apply ${fix.title}", error)
            }
        }
        fix.refreshSwitches()
        refreshOptionRows()
        // Aliucord's own "A restart is required. Restart now?" snackbar.
        if (fix.requiresRestart) Utils.promptRestart()
    }

    /**
     * Saves an option of a fix that's only its options ([Fix.onlyOptions]): it turns on with the first one, which
     * disables the plugins it replaces (confirm that first), and off with the last.
     */
    internal fun setOnlyOption(fix: Fix, option: FixOption, on: Boolean) {
        if (option.sharedFix != null) {
            setSharedOption(option, on)
            return
        }
        settings.setBool(option.key, on)
        if (fix.fixOptions.none { it.sharedFix == null && fix.isOptionOn(it) }) {
            setFixEnabled(fix, false)
        } else if (on && !isFixActive(fix)) {
            setFixEnabled(fix, true)
        } else if (fix.started) {
            fix.onOptionChanged(option)
        }
        refreshOptionRows()
    }

    /** The fix [option] really belongs to, for one shown in a second place ([FixOption.sharedFix]). */
    internal fun ownerOf(option: FixOption): Fix? = fixes.firstOrNull { it.id == option.sharedFix }

    internal fun isSharedOptionOn(option: FixOption): Boolean {
        val owner = ownerOf(option) ?: return false
        return isFixActive(owner) && owner.fixOptions.any { it.key == option.key && owner.isOptionOn(it) }
    }

    /**
     * Changes a shared option where it belongs. Turning it on while its fix is off turns on that option alone, not
     * everything the fix does by default; turning off the fix's last option turns the fix off.
     */
    private fun setSharedOption(option: FixOption, on: Boolean) {
        val owner = ownerOf(option) ?: return
        val own = owner.fixOptions.firstOrNull { it.key == option.key } ?: return
        if (on && !isFixEnabled(owner)) for (other in owner.fixOptions) settings.setBool(other.key, false)
        settings.setBool(own.key, on)
        if (on && !isFixActive(owner)) {
            setFixEnabled(owner, true)
        } else if (owner.fixOptions.none { owner.isOptionOn(it) }) {
            setFixEnabled(owner, false)
            // Back to the usual ones, or its own switch would do nothing the next time it's turned on.
            for (other in owner.fixOptions) settings.setBool(other.key, other.default)
        } else if (owner.started) {
            owner.onOptionChanged(own)
        }
        refreshOptionRows()
    }

    /** Shows how many options are on again, on the rows of fixes that are only their options. */
    internal fun refreshOptionRows() {
        for (fix in fixes) if (fix.onlyOptions) fix.refreshOptionRows()
    }

    /** Restarts a running fix so it picks up changes to its own options. */
    internal fun restartFix(fix: Fix) {
        if (!running || !fix.started) return
        stopFix(fix, Utils.appContext)
        startFix(fix, Utils.appContext)
    }

    /**
     * Asks which plugins to disable or uninstall for the fixes waiting on them (a switch each, all off). Plugins the
     * user already chose to keep aren't asked about again; the settings page's warning still offers them.
     */
    private fun askToReplace() {
        // "Don't ask again" means never at startup, also for plugins a later update replaces.
        if (conflictWarningHidden) return
        val kept = keptPlugins()
        val choices = conflicts().filter { it.plugin !in kept }
        if (choices.isEmpty()) return
        ReplacePluginsDialog.ask(choices) { answer -> answerReplace(answer, choices) }
    }

    /**
     * Backports are off until turned on, and asked about once ([BackportsDialog]). Whoever updates from a version where
     * they were on by default keeps the ones they had: those are saved as turned on, so nothing changes until they
     * answer. Once answered, it's asked again only for backports added since ([newBackports]). Returns whether to ask.
     */
    private fun prepareBackportsQuestion(): Boolean {
        if (settings.getBool(BACKPORTS_ASKED, false)) {
            return !settings.getBool(BACKPORTS_NEVER_ASK, false) && newBackports().isNotEmpty()
        }
        // Every earlier version saved this on its first start.
        val updating = settings.exists(MARKDOWN_MIGRATED)
        if (!settings.getBool(BACKPORTS_KEPT, false)) {
            // Once only, decided on the first start of this version: a new user who answers Later stays at none.
            if (updating) for (fix in backports) if (!settings.exists(enabledKey(fix))) settings.setBool(enabledKey(fix), true)
            settings.setBool(BACKPORTS_KEPT, true)
        }
        return !settings.getBool(BACKPORTS_NEVER_ASK, false)
    }

    /**
     * Backports nobody chose on or off yet: added in an update after the question was answered. Save stores a choice
     * for every backport it offers, and so does a switch in the settings, so a backport without one is new.
     */
    private fun newBackports(): List<Fix> =
        backports.filter { it.disabledReason == null && !settings.exists(enabledKey(it)) }

    private fun askBackports() {
        val onlyNew = settings.getBool(BACKPORTS_ASKED, false)
        val offered = (if (onlyNew) newBackports() else backports.filter { it.disabledReason == null })
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.title })
        if (offered.isEmpty()) {
            if (waiting.isNotEmpty()) askToReplace()
            return
        }
        val choices = offered.map { BackportsDialog.Choice(it, enabledReplaced(it)) }
        // What's actually running: a backport whose plugin is still enabled never ran (the plugin was kept, often with
        // "Don't ask again"), so it starts off, and Save keeps that plugin instead of disabling it.
        val picked = offered.filter { isFixEnabled(it) && enabledReplaced(it).isEmpty() }.toSet()
        BackportsDialog.ask(choices, picked, uninstallReplaced, onlyNew) { answer ->
            if (answer?.never == true) {
                // Nothing changes: backports keep their switches, and the settings page still lists every one.
                settings.setBool(BACKPORTS_NEVER_ASK, true)
            } else if (answer != null && running) {
                answerBackports(answer, offered)
            }
            // Later (or closed): asked again next start, with what's on now.
            if (running && waiting.isNotEmpty()) askToReplace()
        }
    }

    /** Turns the picked backports on and the rest off, replacing the picked ones' plugins. */
    private fun answerBackports(answer: BackportsDialog.Answer, offered: List<Fix>) {
        saveTogether {
            settings.setBool(BACKPORTS_ASKED, true)
            for (fix in offered) settings.setBool(enabledKey(fix), fix in answer.chosen)
        }
        val plugins = LinkedHashSet<String>()
        for (fix in offered) {
            if (fix in answer.chosen) {
                plugins.addAll(enabledReplaced(fix))
            } else {
                waiting.remove(fix)
                if (fix.started) {
                    stopFix(fix, Utils.appContext)
                    runToggled(fix)
                }
            }
        }
        if (plugins.isNotEmpty()) {
            val list = plugins.toList()
            val done = if (answer.uninstall) uninstall(list) else disable(list)
            if (done.isNotEmpty()) {
                Utils.showToast((if (answer.uninstall) "Uninstalled " else "Disabled ") + done.joinToString(", "), true)
            }
        }
        var restart = false
        for (fix in offered) {
            if (fix !in answer.chosen || fix.started || !isFixActive(fix)) continue
            waiting.remove(fix)
            startFix(fix, Utils.appContext)
            if (fix.started) {
                runToggled(fix)
                if (fix.requiresRestart) restart = true
            }
        }
        if (restart) Utils.promptRestart()
    }

    private fun runToggled(fix: Fix) {
        try {
            fix.onToggled()
        } catch (error: Throwable) {
            logger.error("Could not apply ${fix.title}", error)
        }
    }

    /** The enabled plugins replaced by fixes that are on, which keep those fixes from running. */
    internal fun conflicts(): List<ReplacePluginsDialog.Choice> {
        val choices = ArrayList<ReplacePluginsDialog.Choice>()
        val seen = HashSet<String>()
        for (fix in fixes) {
            if (!isFixEnabled(fix)) continue
            for (name in enabledReplaced(fix)) {
                if (seen.add(name)) choices.add(ReplacePluginsDialog.Choice(name, fix.title))
            }
        }
        return choices
    }

    /**
     * The other way round from [conflicts]: enabled plugins that Fixes replaces while the fix replacing them is off,
     * each with that fix. Nothing takes over from such a plugin, and one merged into Fixes no longer gets updates, so
     * the settings suggest turning the fix on. A disabled plugin isn't suggested: whoever turned it off doesn't want
     * what it did. Plugins dismissed with "Don't ask again" are left out, so one a later update replaces is still
     * suggested.
     */
    internal fun offReplacements(): List<Pair<String, Fix>> {
        val candidates = fixes.filter { it.disabledReason == null && !isFixEnabled(it) }
        if (candidates.isEmpty()) return emptyList()
        val enabled = LegacyPlugins.enabled(candidates.flatMap { it.replacedPlugins }.distinct())
            .map { it.lowercase(Locale.ROOT) }.toSet()
        if (enabled.isEmpty()) return emptyList()
        val dismissed = dismissedSuggestions()
        val found = ArrayList<Pair<String, Fix>>()
        val seen = HashSet<String>()
        for (fix in candidates) {
            for (name in fix.replacedPlugins) {
                val key = name.lowercase(Locale.ROOT)
                if (key in enabled && key !in dismissed && seen.add(key)) found.add(name to fix)
            }
        }
        return found
    }

    /** "Don't ask again" on the suggestion: those plugins aren't suggested again. */
    internal fun dismissSuggestions(plugins: Collection<String>) {
        val all = dismissedSuggestions().toMutableSet()
        for (name in plugins) all.add(name.lowercase(Locale.ROOT))
        settings.setString(SUGGEST_DISMISSED, all.joinToString(","))
    }

    private fun dismissedSuggestions(): Set<String> =
        settings.getString(SUGGEST_DISMISSED, "").split(',').filter { it.isNotEmpty() }.toSet()

    /** Whether the user chose "Don't ask again", which hides the settings page's warning about [conflicts]. */
    internal val conflictWarningHidden: Boolean get() = settings.getBool(HIDE_CONFLICT_WARNING, false)

    /** Whether any question was answered with "Don't ask again", or with keeping a plugin, for [askAgain]. */
    internal val hasSilencedQuestions: Boolean
        get() = settings.getBool(BACKPORTS_NEVER_ASK, false) || conflictWarningHidden ||
            dismissedSuggestions().isNotEmpty() || keptPlugins().isNotEmpty() || settings.getBool(StartupCrashTip.DISMISSED, false)

    /**
     * Forgets every "Don't ask again": the settings' cards are back right away, the questions at the next start. The
     * plugins kept in the replacement dialog are forgotten too, since "Don't ask again" there keeps them all.
     */
    internal fun askAgain() {
        for (key in listOf(BACKPORTS_NEVER_ASK, HIDE_CONFLICT_WARNING, SUGGEST_DISMISSED, KEPT_PLUGINS, StartupCrashTip.DISMISSED)) {
            settings.remove(key)
        }
    }

    /** Applies the replacement dialog's [answer] about [choices]. */
    internal fun answerReplace(answer: ReplacePluginsDialog.Answer, choices: List<ReplacePluginsDialog.Choice>) {
        when (answer.action) {
            ReplacePluginsDialog.Action.LATER -> return
            ReplacePluginsDialog.Action.NEVER -> {
                keep(choices.map { it.plugin })
                settings.setBool(HIDE_CONFLICT_WARNING, true)
                return
            }
            ReplacePluginsDialog.Action.REPLACE -> keep(choices.map { it.plugin }.filter { it !in answer.chosen })
        }
        if (!running || answer.chosen.isEmpty()) return
        val plugins = answer.chosen.toList()
        val done = if (answer.uninstall) uninstall(plugins) else disable(plugins)
        if (done.isNotEmpty()) {
            Utils.showToast((if (answer.uninstall) "Uninstalled " else "Disabled ") + done.joinToString(", "), true)
        }
        startUnblocked()
    }

    /** Starts the fixes that were on but waiting for a plugin they replace, now that it's out of the way. */
    private fun startUnblocked() {
        if (!running) return
        val started = ArrayList<Fix>()
        for (fix in fixes) {
            if (fix.started || !isFixActive(fix)) continue
            waiting.remove(fix)
            startFix(fix, Utils.appContext)
            if (fix.started) started.add(fix)
        }
        if (started.any { it.requiresRestart }) Utils.promptRestart()
    }

    /** The settings' "Newest first": options are listed by the release they came in ([FixAges]) instead of by name. */
    internal var newestFirst: Boolean
        get() = settings.getBool("settingsNewestFirst", false)
        set(value) = settings.setBool("settingsNewestFirst", value)

    /** The settings' "Uninstall replaced plugins": options turned on uninstall the plugins they replace. */
    internal var uninstallReplaced: Boolean
        get() = settings.getBool(UNINSTALL_REPLACED, false)
        set(value) {
            settings.setBool(UNINSTALL_REPLACED, value)
            ReplacePluginsDialog.uninstallByDefault = value
        }

    /** Every installed plugin (enabled or not) that a Fixes option replaces, whether that option is on or not. */
    internal fun installedReplaced(): List<String> = LegacyPlugins.installed(fixes.flatMap { it.replaces }.distinct())

    /**
     * The options that are off while a plugin they replace is enabled: "Remove all replaced plugins" turns them on. The
     * option of a disabled plugin is left as it is, like in [offReplacements].
     */
    internal fun optionsTakingOver(): List<Fix> = fixes.filter {
        it.disabledReason == null && !isFixEnabled(it) && LegacyPlugins.enabled(it.replaces).isNotEmpty()
    }

    /** What "Remove all replaced plugins" did: the plugins uninstalled, and the options turned on in their place. */
    internal class Removal(val uninstalled: List<String>, val turnedOn: List<Fix>)

    /**
     * Uninstalls every plugin Fixes replaces ([installedReplaced]) and turns on the options that take the place of
     * the enabled ones ([optionsTakingOver]), so nothing a plugin did is lost (people expected that, and were left with
     * neither).
     */
    internal fun removeReplacedPlugins(): Removal {
        val takingOver = optionsTakingOver()
        val done = uninstall(installedReplaced())
        val gone = done.map { it.lowercase(Locale.ROOT) }.toSet()
        val turnedOn = ArrayList<Fix>()
        for (fix in takingOver) {
            if (fix.replaces.none { it.lowercase(Locale.ROOT) in gone }) continue
            settings.setBool(enabledKey(fix), true)
            waiting.remove(fix)
            turnedOn.add(fix)
        }
        if (running) {
            startUnblocked()
            for (fix in turnedOn) {
                try {
                    fix.onToggled()
                } catch (error: Throwable) {
                    logger.error("Could not apply ${fix.title}", error)
                }
            }
        }
        return Removal(done, turnedOn)
    }

    private fun keep(plugins: List<String>) {
        if (plugins.isNotEmpty()) settings.setString(KEPT_PLUGINS, (keptPlugins() + plugins).joinToString(","))
    }

    /** The plugins the user chose to keep when asked (case as in the plugin list). */
    private fun keptPlugins(): Set<String> =
        settings.getString(KEPT_PLUGINS, "").split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    private fun disable(plugins: List<String>): List<String> =
        if (plugins.isEmpty()) emptyList() else LegacyPlugins.disable(plugins, logger)

    /** Uninstalls [plugins], and remembers which, so the settings can offer to download them again. */
    private fun uninstall(plugins: List<String>): List<String> {
        if (plugins.isEmpty()) return emptyList()
        val done = LegacyPlugins.uninstall(plugins, logger)
        if (done.isNotEmpty()) {
            settings.setString(UNINSTALLED, (uninstalledNames() + done.map { it.lowercase(Locale.ROOT) }).joinToString(","))
        }
        return done
    }

    /** The plugins Fixes uninstalled (since 1.2.49, which was the first to remember them), lowercase. */
    internal fun uninstalledNames(): Set<String> =
        settings.getString(UNINSTALLED, "").split(',').filter { it.isNotEmpty() }.toSet()

    /** [plugins] are installed again. */
    internal fun forgetUninstalled(plugins: List<String>) {
        val names = uninstalledNames()
        val left = names - plugins.map { it.lowercase(Locale.ROOT) }.toSet()
        if (left.size != names.size) settings.setString(UNINSTALLED, left.joinToString(","))
    }

    /** Turns off those of [chosen] that are on, saved at once and with one question to restart. Returns them. */
    internal fun turnOffTogether(chosen: List<Fix>): List<Fix> {
        val on = chosen.filter { isFixEnabled(it) }
        if (on.isEmpty()) return on
        saveTogether { for (fix in on) settings.setBool(enabledKey(fix), false) }
        for (fix in on) {
            waiting.remove(fix)
            if (running) {
                stopFix(fix, Utils.appContext)
                runToggled(fix)
            }
            fix.refreshSwitches()
        }
        refreshOptionRows()
        if (on.any { it.requiresRestart }) Utils.promptRestart()
        return on
    }

    /** Starts or stops the fix [id], whose [Fix.enabledByDefault] depends on another fix that was just turned on or off. */
    internal fun followDefault(id: String) {
        val fix = fixes.first { it.id == id }
        if (isFixActive(fix)) startFix(fix, Utils.appContext) else stopFix(fix, Utils.appContext)
        fix.refreshSwitches()
    }

    private fun startFix(fix: Fix, context: Context) {
        if (fix.started) return
        try {
            fix.start(context)
            fix.started = true
        } catch (error: Throwable) {
            logger.error("Could not start ${fix.title}", error)
            try {
                fix.stop(context)
            } catch (_: Throwable) {
            }
            fix.patcher.unpatchAll()
        }
    }

    private fun stopFix(fix: Fix, context: Context) {
        if (!fix.started) return
        fix.started = false
        try {
            fix.stop(context)
        } catch (error: Throwable) {
            logger.error("Could not stop ${fix.title}", error)
        } finally {
            fix.patcher.unpatchAll()
        }
    }

    /** Carries over the appearance options of the standalone MarkdownFix plugin once. */
    private fun migrateMarkdownSettings() {
        if (settings.getBool(MARKDOWN_MIGRATED, false)) return
        try {
            val old = SettingsAPI("MarkdownFix")
            val keys = MarkdownLook.sizes.map { it.key } + MarkdownLook.bullets.hexKey
            for (key in keys) {
                if (old.exists(key) && !settings.exists(key)) settings.setString(key, old.getString(key, ""))
            }
            val custom = MarkdownLook.bullets.switchKey
            if (old.exists(custom) && !settings.exists(custom)) settings.setBool(custom, old.getBool(custom, false))
        } catch (error: Throwable) {
            logger.error("Could not import MarkdownFix settings", error)
        }
        settings.setBool(MARKDOWN_MIGRATED, true)
    }

    /** Carries over each replaced plugin's own settings once (its settings file outlives the plugin). */
    private fun importLegacySettings() {
        for (fix in fixes) {
            val key = "legacySettingsImported_${fix.id}"
            if (settings.getBool(key, false)) continue
            try {
                fix.importLegacySettings(SettingsAPI(fix.id))
            } catch (error: Throwable) {
                logger.error("Could not import the ${fix.id} settings", error)
            }
            settings.setBool(key, true)
        }
    }

    /**
     * Turns the fix [id] off once (saved under [doneKey]), also for those who turned it on themselves. For a fix that
     * had to be pulled; turning it back on afterwards sticks.
     */
    private fun turnOffOnce(id: String, doneKey: String) {
        if (settings.getBool(doneKey, false)) return
        settings.setBool("enabled_$id", false)
        settings.setBool(doneKey, true)
    }

    /**
     * Media groups was turned off for everyone while images could disappear with it ([MEDIA_GROUPS_TURNED_OFF]). That's
     * fixed and it's a backport again, on by default: whoever it was turned off for gets it back on, once.
     */
    private fun mediaGroupsBackOn() {
        if (settings.getBool(MEDIA_GROUPS_BACK_ON, false)) return
        if (settings.getBool(MEDIA_GROUPS_TURNED_OFF, false)) settings.setBool("enabled_MediaGroups", true)
        settings.setBool(MEDIA_GROUPS_BACK_ON, true)
    }

    /**
     * Copy media (`ImageToClipboard`, its own button) became part of Copy link in the media viewer (`MediaCopyLink`,
     * where holding Copy copies the file). Whoever had Copy media on keeps being able to copy files: the merged fix is
     * turned on for them, once.
     */
    private fun copyMediaMerged() {
        if (!settings.exists("enabled_ImageToClipboard")) return
        if (settings.getBool("enabled_ImageToClipboard", false)) settings.setBool("enabled_MediaCopyLink", true)
        settings.remove("enabled_ImageToClipboard")
    }

    /**
     * The "Old audio player layout" fix (`AudioPlayerOldLayout`) became the Audio player's "Old layout" option again,
     * saved under the option's old key. Whoever had the fix on keeps the old layout, once.
     */
    private fun oldAudioLayoutMerged() {
        if (!settings.exists("enabled_AudioPlayerOldLayout")) return
        if (settings.getBool("enabled_AudioPlayerOldLayout", false)) settings.setBool("audioPlayerOldLayout", true)
        settings.remove("enabled_AudioPlayerOldLayout")
    }

    /** Modern typing line was a part of Modern chat box before: whoever had that on when updating keeps it, once. */
    private fun typingLineSplitOff() {
        if (settings.getBool(TYPING_LINE_SPLIT, false)) return
        if (fixes.any { it is ModernChatBoxFix && isFixEnabled(it) }) settings.setBool("enabled_${TypingLineFix.ID}", true)
        settings.setBool(TYPING_LINE_SPLIT, true)
    }

    /**
     * "No threads icon on channels" was an option of Newer icons in 1.2.51: whoever turned it off there keeps it off,
     * once. It's on with Newer icons anyway ([ChannelThreadIconsFix.enabledByDefault]).
     */
    private fun threadIconsSplitOff() {
        if (!settings.exists(OLD_THREAD_ICONS_OPTION)) return
        val key = "enabled_${ChannelThreadIconsFix.ID}"
        if (!settings.getBool(OLD_THREAD_ICONS_OPTION, true) && !settings.exists(key)) settings.setBool(key, false)
        settings.remove(OLD_THREAD_ICONS_OPTION)
    }

    private fun enabledKey(fix: Fix) = "enabled_${fix.id}"

    private companion object {
        const val MARKDOWN_MIGRATED = "markdownSettingsMigrated"

        /** Set once the backports question was answered with Save. */
        const val BACKPORTS_ASKED = "backportsAsked"

        /** Set once the first start of this version kept an updating user's backports on (they were on by default). */
        const val BACKPORTS_KEPT = "backportsKept"

        /** Set by "Don't ask again" in the backports dialog: it isn't shown again, not even for new backports. */
        const val BACKPORTS_NEVER_ASK = "backportsNeverAsk"

        /** Set once Media groups was turned off for everyone (images could disappear with it). */
        const val MEDIA_GROUPS_TURNED_OFF = "mediaGroupsTurnedOff"

        /** Set once Media groups was turned back on for those it was turned off for. */
        const val MEDIA_GROUPS_BACK_ON = "mediaGroupsBackOn"

        /** Set once the GIF and sticker cache was turned off for everyone (it became optional). */
        const val GIF_CACHE_TURNED_OFF = "gifCacheTurnedOff"

        /** Set once Modern typing line was turned on for those who had it as a part of Modern chat box. */
        const val TYPING_LINE_SPLIT = "modernTypingLineSplit"

        /** Newer icons' option for "No threads icon on channels" in 1.2.51, on by default. */
        const val OLD_THREAD_ICONS_OPTION = "newIconsNoThreads"

        /** Plugins the user chose not to disable when asked at startup (comma-separated). */
        const val KEPT_PLUGINS = "replaceKeptPlugins"

        /**
         * Set by "Don't ask again" in the replacement dialog: the dialog isn't shown at startup again, and the settings
         * show no warning about replaced plugins.
         */
        const val HIDE_CONFLICT_WARNING = "hideReplaceWarning"

        /** Plugins (lowercase, comma separated) whose "turn the fix on" suggestion was dismissed. */
        const val SUGGEST_DISMISSED = "replaceSuggestDismissed"
        const val UNINSTALL_REPLACED = "uninstallReplacedPlugins"

        /** The plugins Fixes uninstalled (lowercase, comma separated), to offer them again. */
        const val UNINSTALLED = "uninstalledReplacedPlugins"
    }
}
