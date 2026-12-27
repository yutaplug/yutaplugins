# Plan

Planned work for the Fixes plugin. Only open items are here: once something is finished and released, remove it. What was done is in the changelog (`plugins/Fixes/build.gradle.kts`) and the commits.

The old, long list of finished items up to 1.2.35, with technical details and causes, is in git. Search it with `git show 7e6122a:plugins/Fixes/plan.md`.

- **Tabs:** Essential = bug fixes (on by default). Backports = newer Discord features, Other = optional, Layout = how the app looks (all off by default).
- **Replacing a plugin:** write the fix from scratch, without looking at that plugin's code (see "Rewriting code, and replacing standalone plugins" in `CLAUDE.md`).

## Bugs to investigate

Don't change code until the cause is known.

- [ ] **Gift button missing with Modern chat box** (`modernlayout/ChatBoxCard`): it was gone once, and back after turning the fix off and on with a restart each time. Hidden while there's text is on purpose. The visibility code and Android's layout animation were read without finding the cause: needs Fixes' log from while it's missing ("Couldn't restyle the chat box").
- [ ] **Reply preview gets cut off** (suggestion 157, arb, on the beta). The third mention runs off the right edge instead of wrapping. They use the ModernMentions plugin (not ours), whose avatars get cut off by themselves. It looks like lines broken for a narrower indent than the one drawn, but nothing in our code was found that does it; `profilestyles/ReplyIndent` (new in 1.2.34) only runs for names with a display name font. Waiting for: whether it happens with ModernMentions off, with Profile effects off, and in 1.2.33.
- [ ] **Stutter and distorted colors in private calls** (my_ai). No cause found; their logs show no packet loss. The zoomed-in and sideways camera from the same report is fixed in 1.2.34 (`voice/WholeCamera`, `voice/Relay`, `voice/PinchZoom`). Only look again if they report it again, and ask for a screenshot of the colors.
- [ ] **Crash when switching accounts or restarting** (ijika): cause unknown, needs their crash log. Losing Fixes' settings from it is fixed in 1.2.45 (`SafeSettings`).
- [ ] **Share icon stays white with a theme's tint** (POT OF FLOOF): Themes 1.0.14 fixes themes with only drawable tints, but their other icons were tinted already. If it's still white there, it needs their theme file and whether they use Themes or Themer.

## Waiting for a test or an answer

Already built and released.

- [ ] **Stream Settings sheet** (suggestion 86, answered; `voice/StreamSettingsSheet`): a test of the sheet, and of Share App Audio with someone watching.
- [ ] **Floating camera window** (my_ai; `voice/FloatingCamera`, `voice/FloatingVideo`): a test in a real call, both over other apps and only inside Discord.
- [ ] **Voice changer sheet** (`voice/VoiceChangerSheet`): a look at it.
- [ ] **Custom emojis in your status** (`customstatus/StatusEmojiFix`): toxy to confirm it works.
- [ ] **Compact messages** (`compactmessages/`, replaces `IRC`): a look at it, with forwards, replies, long names, emojis and system messages, with profile pictures and role icons on and off, and with only the first message in a row showing the time.
- [ ] **Modern layout** (`modernlayout/`, `channelmenu/`): a look at Modern channel menu on channels, categories and DMs, sorting it and the message menu with the modern look on and off, and Unfollow Channel Category in a server with onboarding.
- [ ] **Fake Nitro** (`fakenitro/`): how fake emojis (several, animated, invisible link text, plain links) and stickers (animated and GIF) look to someone on normal Discord, also on a phone, and signing in to Decor and picking a decoration.
- [ ] **Emoji menu** (`emojimenu/EmojiMenuFix`): whether tapping an emoji opens its menu right away now.
- [ ] **Navigation bar color** (`navigationbar/NavigationBarFix`): Xyness to confirm the bar is black with an AMOLED theme and the buttons are easy to see.
- [ ] **Reaction width** (`reactionwidth/ReactionWidthFix`, suggestion 216, Eragon): whether reactions with small numbers are narrow everywhere now, and still slide when the number changes.
- [ ] **Settings search** (`settingssearch/`, asked by Xyness): a look at the box in both themes, and that results open the right page, also for plugins' rows and with Collapsible settings.
- [ ] **Side panels on wide screens** (`widepanels/`, kanta_127, Z Fold 6): whether the chat stays bright, the tab bar swipes in with the channel list, and both survive folding. Also whether the status bar stays after a restart (HattyChocolate).
- [ ] **Emoji button in the chat box** (`voicemessages/RightEdgeButtons`, HattyChocolate): whether it stays in place now when you start typing with the + and gift buttons showing, with and without Modern chat box.
- [ ] **DMs flash when opening a channel** (suggestion 210, Eragon, TBD): a log saved right after a flash, with 1.2.45 or later, and what was tapped. The logs so far show that Discord never selected the DMs by itself, so 1.2.45 also logs which rows and chat are really on screen (`logs/HomeScreenLog`, "list drew" and "chat drew"). Take that log out again once it's fixed.
- [ ] **Notifications without text** (suggestion 236, Eragon, TBD): whether polls and fmbot's messages still come in empty with 1.2.44 or later while Discord is running, and a log from right after one.
- [ ] **Message menu and Channel menu dividers** (suggestion 219; `messagemenu/`): dragging, adding and removing them, and the cards with "Show more".
- [ ] **Age-restricted warning flash** (suggestion 220; `nsfwflash/`): switching from an age-restricted channel to another server, and that the warning still shows where it wasn't agreed to.
- [ ] **Jump to bottom button** (suggestion 221; `jumpbutton/`): that it shows after about a screen, also with long messages and images.
- [ ] **Emoji picker's search bar** (suggestion 222; `pickertopbar/`): that it stays hidden until the top, also for GIFs and stickers.
- [ ] **Search preview in pinned messages** (suggestion 217; `searchpreview/`): Jump to Message, and that going back returns to the pins.
- [ ] **Notification light, vibration and sounds** (`quietnotifications/`): real notifications with each switch on, with Discord in the background, and vibration also with the phone on vibrate. The light needs a phone with a notification LED (HattyChocolate has an S4 with LineageOS).
- [ ] **New in 1.2.44**: a look at Reaction popups (`reactionpopups/`), Floating profile bar (`modernlayout/ProfileBar`), Thread menu (`channelmenu/ThreadMenuFix`), Command permissions (`serversettings/`), Discord's own stickers sent as GIFs (`fakenitro/StickerGifs`), Image order in the gallery (`galleryorder/`), Missing messages (`missingmessages/`) and Flickering mentions in embeds (`embedmentions/`).
- [ ] **New in 1.2.45**: a look at the Favorites server's order and categories (`channellist/FavoritesServer`, Rides), swiping the Floating profile bar and its new shapes, the backgrounds New themes missed in the light themes, Slash commands after opening a server from a notification (suggestion 244), forms with optional fields (suggestion 247), polls and stickers without a gap (suggestion 243), and that Fixes' settings are kept after updating and restarting (`SafeSettings`).
- [ ] **New in 1.2.46**: a look at Unread messages (`unreadchat/`, suggestions 240 and 246): each of its options, that whoever turned on one of the old four keeps their setup, that the bar shows up without flickering when the app is opened from a notification, and that its number stays right after tapping a reply to an old message. Also Post and thread options (`channelmenu/PostMenuFix`), Bluetooth call quality (`bluetoothcalls/`), Blurry server icons (`servericons/`), and threads and the order in Favorites (`channellist/`).
- [ ] **New in 1.2.47**: a look at Safe login (`signin/`): the warning before a token login, and "Log in with QR code" with the official app on another phone and on the same one. Typed text when editing (`editdraft/`, suggestion 242): sending and cancelling an edit, going from one edit to another, and changing channels during one. Modern chat box's line for slowmode and who's typing (suggestion 248). Favorites (`channellist/`): DMs, "Favorites at the top of their server" off, collapsed categories, the icons and who's in voice channels. "Microphone in calls" (`voice/Microphone`) with a wired headset and a USB one. Notifications for ended polls (`notificationtext/PollEnd`), Device status with a theme that changes the status colors, Nitro themes with a picture behind the chat (`newthemes/`), and the Floating profile bar's nameplate, decoration, tag, unread number, activity icon, see-through themes and sliding settings (`modernlayout/`).
- [ ] **Streams in H265** (`voice/H265`, `voice/H265Decoder`): never seen on a real stream yet, only H264 was. Needs someone streaming in it, and `/davevoice` from whoever watches.

## To build

Backports:

- [ ] **Playing embeds**: in-app video and media embed players. Replaces `PlayEmbeds`. Include a favorite star in the player (asked by Sei): it's only in Discord's `WidgetMedia` now, so fixvx and facebed videos that play in PlayEmbeds' player don't have one.
- [ ] **Custom typing indicators**: replaces `CustomTypingIndicator`.
- [ ] **Profile visibility**: newer Discord's profile privacy settings. Check docs.discord.food for the fields and the settings proto.
- [ ] **Audio player media controls** (Audio player fix): play, pause and seek from a notification, the part of suggestion 43 not done in 1.2.16.
