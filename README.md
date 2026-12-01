# yutaplugins

[Aliucord](https://github.com/Aliucord/Aliucord) plugins for the legacy Discord Android app (Discord 126.21). Most of them fix what's broken in that old version or bring back features from newer Discord.

Built plugins are published on the [`builds`](https://github.com/yutaplug/yutaplugins/tree/builds) branch, which Aliucord's updater reads. To install one, open its `.zip` link from that branch in Aliucord, or put the zip in `Aliucord/plugins/` on your device.

## Plugins

| Plugin | What it does |
| --- | --- |
| [**Fixes**](#fixes) | Fixes what's broken in Discord 126.21 and backports features from newer Discord, each toggleable on its own. See [below](#fixes). |
| BetterMessageLogger | Keeps deleted messages and edit history visible in chats. |
| BlockCalls | Silently ignores all incoming calls: no ringing screen, sound or notification. |
| CopyUserInfo | Adds buttons to a profile's three-dots menu to copy a user's username, display name, bio, avatar and banner, or download their avatar and banner. |
| CustomRPC | Set a custom Rich Presence from Aliucord settings. |
| CustomTypingIndicator | Backports custom typing indicators: see other people's emojis and phrases in the typing bar, and pick your own. *Moving into Fixes.* |
| DMActivities | Shows what your friends are playing and their custom statuses above your direct messages. |
| DMButtonIcon | Change the Direct Messages button's icon to any Discord icon. |
| FakeDecor | Set a custom avatar decoration. Shares its API with Vencord. |
| FallbackFont | Use custom fonts for text, emoji and characters your device's fonts can't display. |
| HideCallButtons | Hides the voice and video call buttons. |
| HideModActions | Shows only Manage User and group DM member removal in profile sheets. |
| IRC | Recreates Discord desktop's IRC-style compact chat layout. |
| LargeUploads | Uploads files over your upload limit to a file host and sends them as links. |
| LocalBadges | Add badges to any user's profile, including your own, locally, from the profile's three-dots menu. Replaces CustomBadges. |
| LocalMute | Locally mute yourself in channels so you can't type there by accident. Reactions still work. |
| MessageApps | Use apps' message and user commands from the message menu and the user profile's menu. |
| MessageLatency | Shows an indicator on messages that took a while to send. |
| NewThemes | Backports the Light, Ash, Dark and Onyx themes with account theme sync. *Moving into Fixes.* |
| Onboarding | Backports community onboarding and Channels & Roles. |
| PlayEmbeds | Plays direct video and audio link embeds in Discord's built-in media player. *Moving into Fixes.* |
| PluginDownloaderEverywhere | Shows Aliucord's plugin downloader everywhere: install plugins from `.zip` links and attachments, and browse a GitHub repo's plugins, from the message and link menus. |
| ProfileBoard | Backports the Profile Board and Wishlist sections on profiles. |
| ProfileEffects | Backports profile effects, profile frames, profile themes, role gradients, and display name fonts and colors. *Moving into Fixes.* |
| ProfileIdentity | Adds display name and pronouns fields to the User Profile settings. *Replaced by Fixes' "Display name and pronouns".* |
| QuickDownload | Adds a download button to images, videos and GIFs in chat, so you don't have to open them first. |
| QuickReactions | Choose which emojis appear in the message menu's quick reaction row. |
| ReadAll | Marks every unread channel as read, by holding the DM icon or with `/readall`. |
| RecentProfilePictures | Backports desktop's six most recent profile pictures. *Moving into Fixes.* |
| ReplaceText | Replace text in messages you send, messages in chat, and embeds, with plain text or regex rules. |
| ServerDiscovery | Adds a Server Discovery button to the server list. *Moving into Fixes.* |
| Shop | Backports browsing the Discord Shop's collections and collectibles from User Settings. |
| SquareServers | Makes server icons rounded squares, like the new Discord app. |
| SuperReactions | Backports super reactions. |
| SwipeToReplyAndEdit | Swipe a message from right to left to reply to it, or to edit your own. *Moving into Fixes.* |
| Themes | Aliucord theme engine, compatible with Themer themes, that keeps working on modern Android. |
| TranslateMessages | Translate messages from the message menu, or automatically, into the language you choose. |
| TypingNotifications | Notifies you, in-app and with push notifications, whenever someone starts typing. |

## Fixes

Fixes is the main plugin of this repo. Every fix and feature in it can be turned on or off without restarting, from the plugin's settings, where they're sorted into tabs (with a search box above them to find any option):

- **Essential**: fixes for what's broken in Discord 126.21. On by default.
- **Backports**: features from newer Discord. On by default.
- **Other**: optional changes. Off until you turn them on.
- **Layout**: how the app looks, like hiding buttons you don't use. Off until you turn them on.
- **Logs**: read the app's log or Discord's debug log in the app, and share, save or copy it with private data hidden.

When a fix replaces a standalone plugin you have installed, Fixes offers to disable or uninstall that plugin.

### What's in it

**Essential:** GitHub updater, Voice and video calls (with end-to-end encryption), Font scaling, Friend requests, Settings, Message links, Archived threads, Mentioned users, Search history, Server sheet, Server nickname, Server settings, Delete server, Server long press, QR code login, Message width, GIF downloads, GIF sticker animation, Markdown while typing, GIF picker animation, Sticker picker animation, Media access, Attachment previews, Videos loading forever, Slow uploads and downloads, Screen refresh, Plugin menus, Keyboard in read-only channels, Edited messages, Copy text, Emojis with the same name, Full bios, Swiping out of forum posts, In-app notifications, Plugins page filter, Debug log, Images stuck loading, Tapping emojis and links.

**Backports:** Markdown, Discord links, Slash commands, Bot message layouts, Forms, @game mentions, @time timestamps, Image descriptions, Forum tags, Notification settings, Report menus, Report Raid, Profile connections, 300-character bios, Leaderboard messages, Yourself in voice channels, Voice channel menu, Paste images, Fullscreen videos, Text file previews, Audio player, Newer emojis, Forward messages, Message bookmarks, Message reminders, Close DMs, Pinned DMs, Pinned and favorite channels, Friend nicknames, Account switcher, Display name and pronouns, Voice messages, Devices, Emoji skin tones.

**Other:** Instant messages, Paste stickers, Message menu in search, Darker images in search, Keep channel list scroll, New badges, Open menus fully, Zoom into videos, GIF and sticker cache.

**Layout:** Media groups (off for now while a bug where media disappears is looked into), Hide gift button, Hide invite button, Hide Find your friends, Old audio player layout.

### The plan

The goal is for Fixes to hold every essential fix and every backported feature, so one plugin brings Discord 126.21 up to date instead of many separate ones. New backports are added to Fixes rather than released as new plugins. Existing standalone plugins are rebuilt inside Fixes, which then replaces them.

Coming next:

- **Fixes:** media groups breaking media display, not being able to create threads, and display names missing from leaderboards.
- **Backports:** server discovery, profile effects, playing embeds, recent profile pictures, new themes, custom typing indicators, profile visibility, and a screen share quality selector.
- **Optional (Other):** silent typing, no delete confirmation, tap tap and swipe to reply/edit, hide blocked messages, no number highlighting, no embed copying, paste GIFs, and a bigger media picker. These replace BetterSilentTyping, BestSilentTyping, 1ClickDelete, SwipeToReplyAndEdit, NoLinkify, NoCopyEmbeds and similar plugins.
- **Settings:** export/import for the account switcher.
