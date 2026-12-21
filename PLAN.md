# Plan

Planned work for the Fixes plugin. Only open items are here: once something is finished and released, remove it. What was done is in the changelog (`plugins/Fixes/build.gradle.kts`) and the commits.

The old, long list of finished items up to 1.2.35, with technical details and causes, is in git. Search it with `git show 7e6122a:plugins/Fixes/plan.md`.

- **Tabs:** Essential = bug fixes (on by default). Backports = newer Discord features, Other = optional, Layout = how the app looks (all off by default).
- **Replacing a plugin:** write the fix from scratch, without looking at that plugin's code (see `docs/agents/rewriting.md`).

## Bugs to investigate

Don't change code until the cause is known.

- [ ] **Account switcher: blank screen after switching** (suggestion 99, Pvzt). Doesn't happen with only Fixes on, so another plugin causes it, alone or together with Fixes. Their log had no switch in it, but AlwaysAnimate (not ours) failed on every avatar, up to 288 times a second. They also had the NewThemes plugin, which recreates screens. Waiting for: a log right after it gets stuck, with AlwaysAnimate off.
- [ ] **Reply preview gets cut off** (suggestion 157, arb, on the beta). The third mention runs off the right edge instead of wrapping. They use the ModernMentions plugin (not ours), whose avatars get cut off by themselves. It looks like lines broken for a narrower indent than the one drawn, but nothing in our code was found that does it; `profilestyles/ReplyIndent` (new in 1.2.34) only runs for names with a display name font. Waiting for: whether it happens with ModernMentions off, with Profile effects off, and in 1.2.33.
- [ ] **Stutter and distorted colors in private calls** (my_ai). No cause found; their logs show no packet loss. The zoomed-in and sideways camera from the same report is fixed in 1.2.34 (`voice/WholeCamera`, `voice/Relay`, `voice/PinchZoom`). Only look again if they report it again, and ask for a screenshot of the colors.

## Waiting for a test or an answer

Already built and released.

- [ ] **Stream Settings sheet** (suggestion 86, answered; `voice/StreamSettingsSheet`): a test of the sheet, and of Share App Audio with someone watching.
- [ ] **Floating camera window** (my_ai; `voice/FloatingCamera`, `voice/FloatingVideo`): a test in a real call, both over other apps and only inside Discord.
- [ ] **Voice changer sheet** (`voice/VoiceChangerSheet`): a look at it.
- [ ] **Custom emojis in your status** (`customstatus/StatusEmojiFix`): toxy to confirm it works.
- [ ] **Modern channel list, Community icon** (suggestion 141): what they mean by detecting the new icons.
- [ ] **Collapsible settings** (suggestion 155): the sender to confirm it's fixed.
- [ ] **DM header profile** (suggestion 160): what they mean by the icons.

## To build

Backports:

- [ ] **Playing embeds**: in-app video and media embed players. Replaces `PlayEmbeds`. Include a favorite star in the player (asked by Sei): it's only in Discord's `WidgetMedia` now, so fixvx and facebed videos that play in PlayEmbeds' player don't have one.
- [ ] **Custom typing indicators**: replaces `CustomTypingIndicator`.
- [ ] **Profile visibility**: newer Discord's profile privacy settings. Check docs.discord.food for the fields and the settings proto.
- [ ] **Audio player media controls** (Audio player fix): play, pause and seek from a notification, the part of suggestion 43 not done in 1.2.16.
