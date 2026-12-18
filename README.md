# yutaplugins

[Aliucord](https://github.com/Aliucord/Aliucord) plugins for the legacy Discord Android app (Discord 126.21). Most of them fix what's broken in that old version or bring back features from newer Discord.

Built plugins are published on the [`builds`](https://github.com/yutaplug/yutaplugins/tree/builds) branch, which Aliucord's updater reads. To install one, open its `.zip` link from that branch in Aliucord, or put the zip in `Aliucord/plugins/` on your device.

## Plugins

| Plugin | What it does |
| --- | --- |
| [**Fixes**](#fixes) | Fixes what's broken in Discord 126.21 and backports features from newer Discord, each toggleable on its own. See [below](#fixes). |
| BetterMessageLogger | Keeps deleted messages and edit history visible in chats. |
| CustomRPC | Set a custom Rich Presence from Aliucord settings. |
| CustomTypingIndicator | Backports custom typing indicators: see other people's emojis and phrases in the typing bar, and pick your own. *Moving into Fixes.* |
| DMActivities | Shows what your friends are playing and their custom statuses above your direct messages. |
| DMButtonIcon | Change the Direct Messages button's icon to any Discord icon. |
| FakeDecor | Set a custom avatar decoration. Shares its API with Vencord. |
| FallbackFont | Use custom fonts for text, emoji and characters your device's fonts can't display. |
| IRC | Recreates Discord desktop's IRC-style compact chat layout. |
| LargeUploads | Uploads files over your upload limit to a file host and sends them as links. |
| LocalBadges | Add badges to any user's profile, including your own, locally, from the profile's three-dots menu. Replaces CustomBadges. |
| LocalMute | Locally mute yourself in channels so you can't type there by accident. Reactions still work. |
| MessageLatency | Shows an indicator on messages that took a while to send. |
| PlayEmbeds | Plays direct video and audio link embeds in Discord's built-in media player. *Moving into Fixes.* |
| QuickDownload | Adds a download button to images, videos and GIFs in chat, so you don't have to open them first. |
| QuickReactions | Choose which emojis appear in the message menu's quick reaction row. |
| ReplaceText | Replace text in messages you send, messages in chat, and embeds, with plain text or regex rules. |
| Shop | Backports browsing the Discord Shop's collections and collectibles from User Settings. |
| Themes | Aliucord theme engine, compatible with Themer themes, that keeps working on modern Android. |
| TranslateMessages | Translate messages from the message menu, or automatically, into the language you choose. |
| TypingNotifications | Notifies you, in-app and with push notifications, whenever someone starts typing. |

## Fixes

Fixes is the main plugin of this repo. Every fix and feature in it can be turned on or off without restarting, from the plugin's settings, where they're sorted into tabs (with a search box above them to find any option):

- **Essential**: fixes for what's broken in Discord 126.21. On by default.
- **Backports**: features from newer Discord. Off until you pick them: Fixes asks which ones you want once, after installing or updating.
- **Other**: optional changes. Off until you turn them on.
- **Layout**: how the app looks, like hiding buttons you don't use. Off until you turn them on (a few, like Fixes in settings, are on).
- **Logs**: share the app's log or save it to Downloads, with private data hidden, to send when reporting a problem.

When a fix replaces a standalone plugin you have installed, Fixes offers to disable or uninstall that plugin. At the top of its settings, "Remove all replaced plugins" uninstalls all of them at once and turns on the options that replace them. A filter button at the top right shows all options, or only the enabled or only the disabled ones, can list the newest first, and has "Uninstall replaced plugins", which makes turning on an option uninstall the plugin it replaces instead of disabling it. The changelog button next to it shows what's new in each version.

### What's in it

**Essential:** GitHub updater, Voice and video calls (with end-to-end encryption), Font scaling, Friend requests, Settings, Message links, Archived threads, Mentioned users, Search history, Server sheet, Server nickname, Server settings, Delete server, Server long press, QR code login, Message width, GIF downloads, GIF sticker animation, Markdown while typing, GIF picker animation, Sticker picker animation, Media access, Attachment previews, Videos loading forever, Slow uploads and downloads, Screen refresh, Plugin menus, Keyboard in read-only channels, Edited messages, Copy text, Emojis with the same name, Full bios, Swiping out of forum posts, In-app notifications, Plugins page filter, Debug log, Tapping emojis and links, Role names in the member list, Copy message link, Plugin browser, Scroll position when loading older messages, Creating threads, Plugin install buttons, Screen sharing prompt, View raw messages, New badges, View main profile, Copy media, Theme settings shortcut, GIF loading spinner, Klipy search label, Links with parentheses, Spoiler images, Enable or disable all plugins, Server security alerts, Display names in calls, Open at the first unread message, Remember chat position, Custom emojis in your status, Joining servers with rules, Hide chat box in read-only channels, Emoji and sticker server icons, Reply previews, Policy updates screen, Copy token, Lock threads, Keep the screen on during videos, Reply to welcome messages, Names in system messages, Highlighting, Username changes, Turning on 2FA, Hold images for the message menu.

**Backports:** Markdown, Discord links, Slash commands, Bot message layouts, Forms, @game mentions, @time timestamps, Image descriptions, Forum tags, Notification settings, Report menus, Report Raid, Profile connections, 300-character bios, Leaderboard messages, Yourself in voice channels, Voice channel menu, Paste images, Fullscreen videos, Text file previews, Audio player, Newer emojis, Forward messages, Message bookmarks, Message reminders, Close DMs, Pinned DMs, Favorite channels, Friend nicknames, Account switcher, Display name and pronouns, Voice messages, Devices, Emoji skin tones, Media groups, Call time, Message apps, Server discovery, Super reactions, Apps and activities, Recent avatars, Delete app replies, Profile effects, Member since, Profile board and wishlist, Synced favorites and recents, Forum search and filters, Friends search and tabs, Collapsible emoji sections, Leave groups silently, All activities on profiles, Activity in status lines, Larger group DMs, Enhanced role colors, New themes, Muted and deafened in DM calls, DM header profile, New member badge, Unread pins, Onboarding and Browse Channels, Modern channel list, Discoverable label, Clone channel, Search filters, Message grouping, Search preview, Vibrate on taps, Go to the bottom when sending, Rules channel icon.

**Other:** Instant messages, Paste stickers, Message menu in search, Darker images in search, Keep channel list scroll, Open menus fully, Zoom into videos, GIF and sticker cache, Emoji cache, Paste GIFs into the chat box, Silent typing, No delete confirmation, Hide blocked messages, No number highlighting, No embed copying, Tap tap, Swipe to reply and edit, Skip Hold Up for links, Hide incoming calls, Copy user info, Reverse image search, Mark all as read, Install plugins from anywhere, Device status, View profile pictures, Hide server banners, Show spoilers, Easier to swipe menus away, Always animate, Open the keyboard when replying.

**Layout:** Hide elements (Hide gift button, Hide invite button, Hide invite in member list, Hide Create Group DM, Hide Find your friends, Hide DM search bar, Hide server banners in the channel list, Hide call buttons, Hide call logs, Hide moderation buttons, Hide notes, Hide owner crown, Hide wave button on join messages, Hide top bar items, Hide chat scrollbar), Bigger media picker, Fixes in settings, Reactions sheet, Channel list spacing, Fully collapse categories, Square server icons, Spaced channel names, No gap above attachments, Blurred spoilers, Collapsible settings, Full timestamps, Newer forwarded messages, Newer icons, Line beside the open server's folder.

### The plan

The goal is for Fixes to hold every essential fix and every backported feature, so one plugin brings Discord 126.21 up to date instead of many separate ones. New backports are added to Fixes rather than released as new plugins. Existing standalone plugins are rebuilt inside Fixes, which then replaces them.