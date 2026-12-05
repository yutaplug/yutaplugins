# Fixes plugin: to-do

The user's list of planned work for the Fixes plugin. Finished items are under "Done" at the bottom.

Each item says which settings tab (`Category`) it belongs to, what it replaces, and the existing code it touches.

- **Tabs:** Essential = bug fixes (on by default), Backports = newer Discord features (off by default, picked once in `BackportsDialog`), Other = optional (off by default), Layout = how the app looks (off by default).
- **Replacing a plugin:** a fix that replaces a standalone plugin is written from scratch (see CLAUDE.md). Put the plugin's name in the fix's `id` or `alsoReplaces`. Never look at that plugin's code or use it as a reference.
- **Status:** `[ ]` = todo, `[~]` = in progress, `[x]` = done. Move finished items to "Done" at the bottom.

## 1. Priority

(Nothing right now.)

## 2. Bugs to investigate

(Nothing right now.)

## 3. Backports (Backports tab)

Each one replaces the standalone plugin of the same name in this repo.

- [ ] **Playing embeds** (in-app video/media embed players): replaces `PlayEmbeds`.
- [ ] **New themes** (newer Discord color themes): replaces `NewThemes`.
- [ ] **Custom typing indicators**: replaces `CustomTypingIndicator`.
- [ ] **Profile visibility**: newer Discord's profile privacy/visibility settings. Check docs.discord.food for the fields and the settings proto.

## 4. Optional features (Other tab)

Each is its own fix, off by default.

(Nothing right now.)

## 5. Settings and infrastructure

(Nothing right now.)

## Done

- [x] **1.2.8**: the updater's "Pause updates on mobile data" (`updater_pauseOnCellular`, off): the startup check waits on mobile data and runs when a default-network callback sees Wi-Fi or Ethernet (Android 7+); Message apps' search box is lifted above the keyboard by a translation of the box alone, measured from where it actually is (padding on the whole column moved the sheet and was applied twice on some phones, leaving a gap).

- [x] **1.2.7**: Synced favorites and recents (Backports, `frecents/`, id `Frecents`): the frecency settings proto (`/users/@me/settings-proto/2`, `FrecencyStore`) feeds the emoji picker's favorites and recents (`StoreEmoji.getEmojiSet` combined with the store's changes), recent stickers (`observeFrequentlyUsedStickerIds`), a Favorites GIF category built before Trending (`GifPickerViewModel.handleStoreState`, its GIFs from `observeGifsForSearchQuery`) and a star in the media viewer's top bar; uses and favorites are saved in batches, 126.21's own emoji favorites mirror the account's. Copy link in the media viewer (Essential, `mediacopylink/`, also replaces `CopyInsteadOfShareImages`). Member since's "Number of days" option, its card matched to About Me's color (Profile effects could paint before the section existed) and Discord's current logo. Fixes settings: a filter button (All, Enabled, Disabled), and "Remove all replaced plugins" turns on the options replacing what it uninstalled.
- [x] **1.2.6**: Member since tap to switch dates and "x ago" (`memberSinceRelative`); Full names in chat decides from the header's layout listener, not the name's (the time was laid out after the name, so Pronouns in chat's and Timezones' longer times were measured stale); Silent typing's button no longer reads the decor view at start (`getDecorView` before Discord set up the window blanked the status bar), and screen searches use `peekDecorView`.
- [x] **1.2.5**: Silent typing's "Keyboard button in the chat box" (a copy of the emoji button, made visible since the layout's starts hidden; the saved `silentTypingOn` decides whether `setUserTyping` is skipped, always on without the button); collapsed categories per account (`accounts/CollapsedPerAccount`: 126.21 keeps one `STORE_COLLAPSED_CATEGORIES_V2` list and drops servers the connected account isn't in, so a switch saves the leaving account's list in Fixes' settings and commits the incoming one's before the restart).
- [x] **1.2.4**: profiles reach Profile effects, Profile board and Profile connections when another plugin loads them its own way (`ProfileResponses` also reads Aliucord's `Http.Response.text()` at profile URLs, at the highest priority); "Full names in chat" (Profile effects, `profilestyles/NameFit`: a name that doesn't fit gets the whole line and what followed it in the header's chain, Aliucord's server tag included, moves under it; applied after the layout pass); New badges also replaces `NewDiscordBadges` and `ModernNitroIcons`, Hide server banners in the channel list replaces `HideServerBanner`; Forward to threads and forum posts, and "Go to the channel after forwarding" (also a switch in the sheet); Markdown while typing draws code and spoiler boxes as line backgrounds, so the cursor and selection show over them; Fixes' settings reuse each fix's rows and search after a pause; Tap tap's double tap speed and "Hide the buttons in the message menu".
- [x] **Display name styles as spans** (1.2.3): `NamePainter` draws a look as spans on the name's text instead of changing the view's typeface and colors, so styles can't stay on reused rows, DMs or the channel title. Gummy colors each letter in turn.
- [x] **Hide server banners in the channel list** (Layout, `layout/HideChannelBannerFix`, id `HideChannelBanner`, 1.2.3): `WidgetChannelsList.configureUI` gets the model with a bannerless copy of the server.
- [x] **View main profile** (Essential, `mainprofile/`, id `MainProfile`, 1.2.2): View Main Profile in the ⋮ menu of a server profile reopens the profile sheet without a server or channel.
- [x] **Hide server banners** (Other, `serverbanners/`, id `HideServerBanners`, 1.2.2): the profile header gets a copy of the member without its banner, so it shows the main banner (not in your own profile editor).
- [x] **Display name colors on reused rows** (1.2.2): `NamePainter` told its own color from Discord's by value, and dark theme's default name color is the same white it draws gradients in, so the next person in a reused row got the previous person's role color. What it sets is now recognized by identity.
- [x] **Profile effects** (Backports, `profilestyles/`, id `ProfileEffects`, 1.2.0): display name styles and role gradients on names in chat, the member list, DMs and profiles, and profile colors, frames and animated effects on the profile sheet. The ProfileEffects plugin was deleted from the repo.
- [x] **Profile board** (Backports, `profileboard/`, id `ProfileBoard`, 1.2.0): Profile and Board tabs on profile sheets (in the profile's colors); the board's game widgets with box art and tag chips, and app widgets drawn from each app's widget layout (`/applications/{id}/widget-configs`) and the person's data (`/users/{id}/application-identities`). The ProfileBoard plugin was deleted from the repo.
- [x] **Member since** (Backports, `membersince/`, id `UserDetails`, also replaces `BetterUserDetails`, 1.2.0): account creation and server join dates after the bio, with a "Last message" option (message search).
- [x] **View profile pictures** (Other, `profileimages/`, id `ViewProfileImages`, 1.2.0): tap a profile's avatar or banner to open it full screen.
- [x] **Device status** (Other, `devicestatus/`, id `BetterStatusIndicators`, 1.2.0): status dots show the device someone is on.
- [x] **New badges** made safe and moved to Essential (1.2.0): only swaps badge icons, no request changes.
- [x] **New badges builds the badge list** (1.2.1): Aliucord's Badges core plugin throws on current Aliucord (`buildList` needs `ArrayDeque.Companion`, which Discord's copy lacks), leaving only Discord's old badges; the fix then builds the list itself, with Aliucord's own badges read from the core plugin.
- [x] **Profile board box art** (1.2.1): covers from the game catalog's `media.cover` (like the web client), uncropped icons, a three-column grid for game lists, quoted comments.
- [x] **Plugin install buttons** (Essential, `plugininstall/PluginInstallFix`, 1.1.25): an Install button under plugin zip attachments (`AttachmentCardSlots`) and a card made from Discord's gift embed under messages linking a plugin zip on GitHub, both installing through `RepoInstaller.installZip`. Only where Aliucord's own menu offers plugins (`InstallSources`).
- [x] **Install plugins from anywhere** (Other, `plugininstall/InstallAnywhereFix`, id `PluginDownloaderEverywhere`, 1.1.25): install buttons everywhere (with a confirmation for plugins from outside Aliucord's plugin channels), and Aliucord's own menus too (its `PluginDownloader.shouldScanForPlugins`). The PluginDownloaderEverywhere plugin was deleted from the repo.
- [x] **Square server icons** (Layout, `layout/ServerIconShapeFix`, id `SquareServers`, 1.1.25): server icons, folders and the Direct Messages button as rounded squares, 14dp corners by default (closest to newer Discord's squircle mask), with other corner choices and an unread DMs option. The SquareServers plugin was deleted from the repo.
- [x] **Screen sharing prompt** (Essential, `screenshare/`, 1.1.25): on Android 14+, a screen share's size change resizes WebRTC's virtual display instead of making a new one, which made Android ask for screen capture permission again.
- [x] **Server long press dragging** (1.1.25): `ServerHoldFix` keeps a held server's touch, keeps the sliding panels from taking it, and starts the drag itself on the first real movement, instead of relying on Aliucord's CoreFixes hook.
- [x] **Fully collapse categories: only muted categories** (1.1.25): busy voice channels are only hidden in muted collapsed categories by default (option "Only muted categories").
- [x] **Voice message replies in servers** (1.1.22): `VoiceSender` read 126.21's `MessageReference` getters swapped (`a()` is the channel, `b()` the server), so replies in servers failed with "Cannot reply to a message in a different channel".
- [x] **Scroll position when loading older messages** (Essential, `olderscroll/`, id `olderMessagesScroll`): a channel keeps at most 200 messages, so loading older ones drops the newest; with over 225 changed rows `DiffCreator` skipped the diff and `notifyDataSetChanged` moved the chat to another message. The chat list's diff (`MGRecyclerAdapterSimple$setData$1.call`) is now always computed when old and new rows overlap.
- [x] **Favorite channels**: favorites (the settings protobuf's `favorites` section, `channellist/FavoriteList`) go in a Favorites category at the top of their server and in the Favorites server. The "Pinned channels" option (off) adds pins (the `FAVORITED` override flag) in a Pinned category under it. The old "Favorites are also pinned" option was removed. The DM pin icon sits at the row's right end.
- [x] **Leaderboard display names**: users who aren't loaded show "Unknown User" and the row redraws once they arrive (it used to stay blank).
- [x] **Audio player** play/pause overlapping while loading; **Components V2** single wide images shown zoomed in.
- [x] **Layout tab** (fourth category, off by default): Media groups moved there, Hide gift button, Hide invite button, Hide Find your friends (each also replaces `LayoutController`), and Old audio player layout (was the Audio player's "Old layout" option; its saved value carries over).
- [x] **Search in Fixes' settings** (Discord's search box above the tabs; matches from every tab, under each tab's name).
- [x] **Better debug logs** (`logs/`): read the app log or Discord's debug log in the app (search, level filter, tap to expand, a copy button on each entry), share/save/copy with private data hidden, and the Debug log fix (id `Logcat`) in place of Discord's Debug page. The Logcat plugin was deleted from the repo.
- [x] **Media disappearing**: Media groups' grid shared Discord's image view's ConstraintLayout widget (`LayoutParams` copy), so single images in reused rows got no size. Fixed; Media groups is a Backport again, on by default (turned back on once for those it was turned off for). The "Images stuck loading" fix was removed: it wasn't the cause.
- [x] **Paste GIFs** (Other, `pastegifs/`): picking a GIF puts its link in the chat box instead of sending it, and the picker stays open.
- [x] **Silent typing** (Other, `silenttyping/`, id `BetterSilentTyping`, also replaces `BestSilentTyping`).
- [x] **No delete confirmation** (Other, `nodeleteconfirm/`, id `1ClickDelete`).
- [x] **Hide blocked messages** (Other, `hideblocked/`, id `HideBlockedMessages`).
- [x] **No number highlighting** (Other, `nolinkify/`, id `NoLinkify`): phone numbers aren't linkified (messages, channel topics: `TextView.setAutoLinkMask` and `LinkifiedTextView.setText`); links and emails still are.
- [x] **No embed copying** (Other, `nocopyembeds/`, id `NoCopyEmbeds`): holding an embed's text doesn't copy it.
- [x] **Layout toggles**: Hide DM search bar, Hide call buttons (DM top bar, DM member list, profiles, friends list; also replaces `HideCallButtons`), Skip Hold Up for links (also replaces `AlwaysTrust`), each also replacing `LayoutController`, and Fixes in settings (on by default), a Fixes row under Plugins in User Settings.
- [x] **"Replaces X" in bold** under the description of every option that replaces a plugin (`Fix.replacedPlugins`, `Fix.PLUGIN_IDS`), and plugin lists separated by commas.
- [x] **Tap tap** (Other, `messagegestures/TapTapFix`, id `TapTap`): double-tap a message (two `onMessageClicked` on it) to reply, or edit your own ("Edit your own messages", on); "Open the keyboard" (off); "Delete messages" (off) asks to delete a message you can delete (Discord's `ManageMessageContext.from` and `MessageActionDialogs.showDeleteMessageConfirmation`). Shares `QuickActions` with the swipe.
- [x] **Swipe to reply and edit** (Other, `messagegestures/SwipeToReplyFix` + `MessageSwipe`, id `SwipeToReplyAndEdit`): swipe a message right to left to reply; swipe your own further to edit it ("Edit own messages right away", off, edits with a short swipe). The standalone plugin was deleted from the repo.
- [x] **Account switcher export/import** (`accounts/AccountsTransfer`): the fix's options page exports the saved accounts (with a warning about the tokens) to `discord-accounts-*.json` in Downloads, and imports such a file, checking each token with `/users/@me`.
- [x] **Skip Hold Up for links** moved from Layout to Other.
- [x] **Hide incoming calls** (Other, `blockcalls/`, id `BlockCalls`): calls ringing you aren't added to `StoreCallsIncoming` (no ringing screen or sound), and `CALL_RING` pushes aren't shown. The BlockCalls plugin was deleted from the repo.
- [x] **Copy user info** (Other, `copyuserinfo/`, id `CopyUserInfo`): Copy User Info in the profile ⋮ menu loads `/users/{id}/profile` (with `guild_id`) and opens a sheet built from the ⋮ menu's own layout: username, display name, bio, profile picture and banner (copy links, download), plus server nickname, bio, profile picture and banner when set. The CopyUserInfo plugin was deleted from the repo.
- [x] **Hide moderation buttons** (Layout, `modactions/`, id `HideModActions`): hides Manage User, Timeout, Kick, Ban and (group DMs) Remove From Group, each its own option, after `UserProfileAdminView.updateView`; an emptied card and server section are hidden too. The HideModActions plugin was deleted from the repo.
- [x] **Replaced plugins settings** (top of the settings page): "Uninstall replaced plugins" (`uninstallReplacedPlugins`, off) uninstalls instead of disabling when an option is turned on, and ticks the replace dialog's uninstall box by default; "Remove all replaced plugins" (red, with a warning) uninstalls every installed plugin Fixes replaces (`Fixes.removeReplacedPlugins`).
- [x] **Call time** (Backports, `calltime/`, id `TotalCallTime`): how long a server voice channel's call has run, under its name in the channel list. Start times come from opcode 43 (asked with `status` too, so the voice fix's statuses aren't wiped) and VOICE_CHANNEL_START_TIME_UPDATE. DM calls aren't covered (the API gives no start time for them).
- [x] **Bigger media picker** (Layout, `layout/BiggerMediaPickerFix`): the + picker's pages (`content_pager`, 280dp) take half, two thirds (default) or almost all of the screen.
- [x] **Server discovery** (Backports, `discovery/`, id `ServerDiscovery`): a Discover button under Add a Server opens `DiscoveryPage` (featured servers, categories, search, preview, join). Previewing no longer opens an empty welcome sheet. The ServerDiscovery plugin was deleted from the repo.
- [x] **Message apps** (Backports, `messageapps/`, id `MessageApps`): Apps in the message menu and the profile ⋮ menu open `AppsSheet`, with apps' actions grouped (option, on) and a search footer. The MessageApps plugin was deleted from the repo.
- [x] **Super reactions** (Backports, `superreactions/`, id `SuperReactions`): super chips in their colors (counts saved across restarts), tap to add or remove, and the picker's Super Reaction button (Nitro). The SuperReactions plugin was deleted from the repo.
- [x] **Reactions sheet** (Layout, on, `reactionsheet/`, also replaces `OpenProfileInReactions`): who reacted in a bottom sheet, with super reaction tabs and tappable profiles.
- [x] **Hide invite in member list** (Layout, `layout/HideMemberListInviteFix`).
- [x] **Voice message quality** (Voice messages' Quality option: 32, 64 or 96 kbps; 64 by default).
- [x] **Friend requests**: accepting fixed; **Fixes in settings** row sometimes missing (hook order); **Media groups** grids left in chat after turning it off.
- [x] **Forum posts with tags** failing with "network error" (Forum tags set the tags argument to null, which 126.21's request rejects before sending); Discord's own reason is now shown and logged when it refuses a post.
- [x] **Activities** (Backports, `activities/`, id `Activities`, also replaces `ActivitiesV2`): start or join activities from the chat box (button and + menu tab), a row in the call controls' list (after Invite) or a voice channel's sheet; they run in a web view that can be minimized to a corner window.
- [x] **Role names in the member list** (Essential, `memberlistroles/`): a renamed role's header is remade with its new name.
- [x] **Copy message link** (Essential, `messagelinkcopy/`, id `CopyUrlInsteadOfShare`): the message menu's Share row copies the message's link instead.
- [x] **Plugin browser** (Essential, `pluginbrowser/`, also replaces `PluginRepo` and `PluginWeb`): Browse Plugins in the Aliucord settings section lists Aliucord's plugin repository with search, status, developer and sort filters, and installs, updates or uninstalls in place.
- [x] **Reactions sheet**: tapping the open tab's emoji (or holding any) opens Discord's emoji sheet. **Swipe to reply and edit**: "Only my own messages" option. **Forward**: recently opened channels first. **Media groups** viewer: the thumbnail strip hides with the top bar.
- [x] **Creating threads** (1.1.23, Essential, `threadperms/`, id `threadPermissions`): 126.21 gated threads behind retired rollout experiments and server features (`2021-08_threads_permissions`, `NEW_THREAD_PERMISSIONS`, `THREADS_ENABLED`, ...) and fell back to the old rule that creating a thread needs Send Messages in the channel, so read-only channels had no Create button. The flags are answered "on".
- [x] **Recent avatars** (1.1.23, Backports, `recentavatars/`, id `RecentProfilePictures`): the avatar sheet in User Profile shows the six recent avatars from `/users/@me/avatars`; picking one saves with `avatar_id`, holding one deletes it. The RecentProfilePictures plugin was deleted from the repo.
- [x] **1.1.23 others**: Reverse image search (Other, TinEye, replaces `ReverseImageSearch`), Mark all as read (Other, replaces `ReadAll` and `ReadAllButton`; ReadAll deleted from the repo), Delete app replies (Backports), Channel list spacing and Fully collapse categories (Layout), soundboard settings moved to Voice settings and per-person in profiles, players' avatars in the activity window, video zoom gestures fixed with zoom buttons, sticky search and tabs in Fixes' settings, custom status in Copy user info, faster commands in DMs, Apps sheet search above the keyboard. The ProfileIdentity plugin (replaced by Display name and pronouns) was deleted from the repo.
- [x] **Mark all as read with forum posts** (1.1.24): Discord's deprecated `/guilds/{id}/ack` leaves threads and forum posts unread; marking servers now first sends their unread channels (threads included) through `POST /read-states/ack-bulk`, up to `StoreMessagesMostRecent`'s newest ids.
- [x] **1.1.26**: optional backports (off by default; `BackportsDialog` asks once which to turn on, with Select all, and keeps an updating user's), memory leaks (weak-map values that held their own keys in Plugin install buttons, Emoji skin tones, Activities, Typing Markdown, the chat pickers, Swipe to reply and Fully collapse categories), Notification settings no longer hooks `Model.JsonReader` (badges load from the API), plugin cards placed under the message text (params copied from the text view).
- [x] **1.1.27**: View raw messages (Essential, `viewraw/`, replaces `ViewRaw`), screen share quality picker inside Voice and video calls (`voice/ScreenShareQuality`: encoder, capture size and the stream's opcode 12 details), Media groups also replaces `MosaicFork` and `SwipeMediaViewer`, server reorder crash (`GuildListDrag` maps adapter positions to the view model's list by item id), Aliucord crash reports in the shared log, optional form selects (`min_values` 0), Apps sheet keyboard gap (lift by the keyboard's overlap with the sheet).
- [x] **1.1.28**: the backports popup starts a backport off when its plugin is still enabled (the user kept it), so Save keeps that plugin; before, Later was the only way to keep it and asked at every start.
