# Plan

## To build

Backports:

- [ ] **Playing embeds**: in-app video and media embed players. Replaces `PlayEmbeds`. Include a favorite star in the player (asked by Sei): it's only in Discord's `WidgetMedia` now, so fixvx and facebed videos that play in PlayEmbeds' player don't have one.
- [ ] **Custom typing indicators**: replaces `CustomTypingIndicator`.
- [ ] **Profile visibility**: newer Discord's profile privacy settings. Check docs.discord.food for the fields and the settings proto.
- [ ] **Audio player media controls** (Audio player fix): play, pause and seek from a notification, the part of suggestion 43 not done in 1.2.16.
