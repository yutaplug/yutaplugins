# Plan

Planned work for the Fixes plugin. Only open items are here: once something is finished and released, remove it. What was done is in the changelog (`plugins/Fixes/build.gradle.kts`) and the commits.

The old, long list of finished items up to 1.2.35, with technical details and causes, is in git. Search it with `git show 7e6122a:plugins/Fixes/plan.md`.

- **Tabs:** Essential = bug fixes (on by default). Backports = newer Discord features, Other = optional, Layout = how the app looks (all off by default).
- **Replacing a plugin:** write the fix from scratch, without looking at that plugin's code (see "Rewriting code, and replacing standalone plugins" in `AGENTS.md`).

## Bugs to investigate

Don't change code until the cause is known.

- [ ] **Gift button missing with Modern chat box** (`modernlayout/ChatBoxCard`): it was gone once, and back after turning the fix off and on with a restart each time. Hidden while there's text is on purpose. The visibility code and Android's layout animation were read without finding the cause: needs Fixes' log from while it's missing ("Couldn't restyle the chat box").
- [ ] **Reply preview gets cut off** (suggestion 157, arb, on the beta). The third mention runs off the right edge instead of wrapping. They use the ModernMentions plugin (not ours), whose avatars get cut off by themselves. It looks like lines broken for a narrower indent than the one drawn, but nothing in our code was found that does it; `profilestyles/ReplyIndent` (new in 1.2.34) only runs for names with a display name font. Waiting for: whether it happens with ModernMentions off, with Profile effects off, and in 1.2.33.
- [ ] **Stutter and distorted colors in private calls** (my_ai). No cause found; their logs show no packet loss. The zoomed-in and sideways camera from the same report is fixed in 1.2.34 (`voice/WholeCamera`, `voice/Relay`, `voice/PinchZoom`). Only look again if they report it again, and ask for a screenshot of the colors.

## Waiting for a test or an answer

Already built and released.

- [ ] **Stream Settings sheet** (suggestion 86, answered; `voice/StreamSettingsSheet`): a test of the sheet, and of Share App Audio with someone watching.
- [ ] **Floating camera window** (my_ai; `voice/FloatingCamera`, `voice/FloatingVideo`): a test in a real call, both over other apps and only inside Discord.
- [ ] **Voice changer sheet** (`voice/VoiceChangerSheet`): a look at it.
- [ ] **Custom emojis in your status** (`customstatus/StatusEmojiFix`): toxy to confirm it works.
- [ ] **Compact messages** (`compactmessages/`, replaces `IRC`): a look at it, with forwards, replies, long names, emojis and system messages, and with profile pictures on and off.
- [ ] **Modern layout** (`modernlayout/`, `channelmenu/`): a look at Modern channel menu on channels, categories and DMs, sorting it and the message menu with the modern look on and off, and Unfollow Channel Category in a server with onboarding.
- [ ] **Fake Nitro** (`fakenitro/`): how fake emojis (several, animated, invisible link text) and stickers (animated and GIF) look to someone on normal Discord, also on a phone, and signing in to Decor and picking a decoration.
- [ ] **Emoji menu** (`emojimenu/EmojiMenuFix`): whether tapping an emoji opens its menu right away now.
- [ ] **Navigation bar color** (`navigationbar/NavigationBarFix`): Xyness to confirm the bar is black with an AMOLED theme and the buttons are easy to see.
- [ ] **Reaction width** (`reactionwidth/ReactionWidthFix`, suggestion 216, Eragon): whether reactions with small numbers are narrow everywhere now, and still slide when the number changes.
- [ ] **Settings search** (`settingssearch/`, asked by Xyness): a look at the box in both themes, and that results open the right page, also for plugins' rows and with Collapsible settings.
- [ ] **Side panels on wide screens** (`widepanels/`, kanta_127, Z Fold 6): whether the chat stays bright, the tab bar swipes in with the channel list, and both survive folding. Also whether the status bar stays after a restart (HattyChocolate).
- [ ] **Emoji button in the chat box** (`voicemessages/`, HattyChocolate): whether it no longer snaps back.

## To build

Backports:

- [ ] **Playing embeds**: in-app video and media embed players. Replaces `PlayEmbeds`. Include a favorite star in the player (asked by Sei): it's only in Discord's `WidgetMedia` now, so fixvx and facebed videos that play in PlayEmbeds' player don't have one.
- [ ] **Custom typing indicators**: replaces `CustomTypingIndicator`.
- [ ] **Profile visibility**: newer Discord's profile privacy settings. Check docs.discord.food for the fields and the settings proto.
- [ ] **Audio player media controls** (Audio player fix): play, pause and seek from a notification, the part of suggestion 43 not done in 1.2.16.
