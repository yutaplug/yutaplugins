# Fixes plugin: to-do

The user's list of planned work for the Fixes plugin. Finished items are under "Done" at the bottom.

Each item says which settings tab (`Category`) it belongs to, what it replaces, and the existing code it touches.

- **Tabs:** Essential = bug fixes (on by default), Backports = newer Discord features (on by default), Other = optional (off by default), Layout = how the app looks (off by default).
- **Replacing a plugin:** a fix that replaces a standalone plugin is written from scratch (see CLAUDE.md). Put the plugin's name in the fix's `id` or `alsoReplaces`. Never look at that plugin's code or use it as a reference.
- **Status:** `[ ]` = todo, `[~]` = in progress, `[x]` = done. Move finished items to "Done" at the bottom.

## 1. Priority

(Nothing right now.)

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

- [ ] **Tap tap**: double-tap a message to reply/edit. Replaces the standalone `TapTap`.
- [ ] **Swipe to reply and edit**: replaces `SwipeToReplyAndEdit` (in this repo).
- [ ] **Bigger media picker**: make the chat box's media/attachment picker taller or larger. Related: `chatpicker/`.

## 5. Settings and infrastructure

- [ ] **Account switcher export/import**: export and import the saved accounts (`accounts/`, `AccountSwitcherFix`). It holds tokens, so warn before exporting and decide the file format and where it's saved.

## Done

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
- [x] **No number highlighting** (Other, `nolinkify/`, id `NoLinkify`): phone numbers aren't linkified; links and emails still are.
- [x] **No embed copying** (Other, `nocopyembeds/`, id `NoCopyEmbeds`): holding an embed's text doesn't copy it.
- [x] **Layout toggles**: Hide DM search bar, Hide call buttons (DM top bar, DM member list, profiles, friends list; also replaces `HideCallButtons`), Skip Hold Up for links (also replaces `AlwaysTrust`), each also replacing `LayoutController`, and Fixes in settings (on by default), a Fixes row under Plugins in User Settings.
- [x] **"Replaces X" in bold** under the description of every option that replaces a plugin (`Fix.replacedPlugins`, `Fix.PLUGIN_IDS`), and plugin lists separated by commas.
