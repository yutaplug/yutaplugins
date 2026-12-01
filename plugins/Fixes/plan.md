# Fixes plugin: to-do

The user's list of planned work for the Fixes plugin. Nothing here is done yet.

Each item says which settings tab (`Category`) it belongs to, what it replaces, and the existing code it touches.

- **Tabs:** Essential = bug fixes (on by default), Backports = newer Discord features (on by default), Other = optional (off by default).
- **Replacing a plugin:** a fix that replaces a standalone plugin is written from scratch (see CLAUDE.md). Put the plugin's name in the fix's `id` or `alsoReplaces`. Never look at that plugin's code or use it as a reference.
- **Status:** `[ ]` = todo, `[~]` = in progress, `[x]` = done. Move finished items to "Done" at the bottom.

## 1. Priority

- [~] **Media disappearing** (blank image until a restart, reported with Media groups on)
  - Likely cause found: Fresco downloads on 3 threads with no read timeout, so stalled downloads blocked every new image. Fixed by the "Images stuck loading" fix (`stuckimages/`). Media groups makes more downloads at once (grid tiles plus the hidden preview), so it hit this sooner.
  - Media groups stays off (Layout tab, testing only) until users confirm. The `Fixes/ImageLoad` log lines show any image that still fails or stalls.
  - Also fixed: Media groups told files apart by size instead of URL.

## 2. Bugs to investigate

- [ ] **Can't create threads**
  - Unknown cause. Find out whether it's a 126.21 API change or something a fix breaks. Then it becomes an Essential fix.

## 3. Backports (Backports tab)

Each one replaces the standalone plugin of the same name in this repo.

- [ ] **Server discovery**: replaces `ServerDiscovery`.
- [ ] **Profile effects**: replaces `ProfileEffects`.
- [ ] **Playing embeds** (in-app video/media embed players): replaces `PlayEmbeds`.
- [ ] **Recent profile pictures** (recent avatars when changing your avatar): replaces `RecentProfilePictures`.
- [ ] **New themes** (newer Discord color themes): replaces `NewThemes`.
- [ ] **Custom typing indicators**: replaces `CustomTypingIndicator`.
- [ ] **Profile visibility**: newer Discord's profile privacy/visibility settings. Check docs.discord.food for the fields and the settings proto.
- [ ] **Screen share quality selector**: resolution/frame-rate picker when starting a screen share. Touches `voice/` (`VoiceFix`).

## 4. Optional features (Other tab)

Each is its own fix, off by default.

- [ ] **Silent typing**: don't send the typing indicator. Replaces `BetterSilentTyping` and `BestSilentTyping` (one as the fix's `id`, the other in `alsoReplaces`).
- [ ] **No delete confirmation**: delete messages without the confirm dialog. Replaces `1ClickDelete`.
- [ ] **Tap tap**: double-tap a message to reply/edit. Replaces the standalone `TapTap`.
- [ ] **Swipe to reply and edit**: replaces `SwipeToReplyAndEdit` (in this repo).
- [ ] **Hide blocked messages**: remove "blocked message" rows entirely. Replaces the standalone `HideBlockedMessages`.
- [ ] **No number highlighting**: stop numbers in messages being blue/linkified. Replaces `NoLinkify`.
- [ ] **No embed copying**: disable embed copying. Replaces `NoCopyEmbeds`.
- [ ] **Paste GIFs**: paste GIFs from the keyboard/clipboard into the chat box. Related: `pasteimages/` (Backport) and `stickerpaste/` (Other). Decide whether it extends one of them or is a new fix.
- [ ] **Bigger media picker**: make the chat box's media/attachment picker taller or larger. Related: `chatpicker/`.

## 5. Settings and infrastructure

- [ ] **Account switcher export/import**: export and import the saved accounts (`accounts/`, `AccountSwitcherFix`). It holds tokens, so warn before exporting and decide the file format and where it's saved.

## Done

- [x] **Pinned vs favorite channels** like desktop: pins are the `FAVORITED` override flag (top of the server), favorites the settings protobuf's `favorites` section (Favorites server, `channellist/FavoriteList`), "Favorites are also pinned" option; the DM pin icon sits at the row's right end.
- [x] **Leaderboard display names**: users who aren't loaded show "Unknown User" and the row redraws once they arrive (it used to stay blank).
- [x] **Audio player** play/pause overlapping while loading; **Components V2** single wide images shown zoomed in.
- [x] **Layout tab** (fourth category, off by default): Media groups moved there, Hide gift button, Hide invite button, Hide Find your friends (each also replaces `LayoutController`), and Old audio player layout (was the Audio player's "Old layout" option; its saved value carries over).
- [x] **Search in Fixes' settings** (Discord's search box above the tabs; matches from every tab, under each tab's name).
- [x] **Better debug logs** (`logs/`): read the app log or Discord's debug log in the app (search, level filter, tap to expand, a copy button on each entry), share/save/copy with private data hidden, and the Debug log fix (id `Logcat`) in place of Discord's Debug page. The Logcat plugin was deleted from the repo.
