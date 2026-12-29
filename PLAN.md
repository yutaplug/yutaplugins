# Plan

Always remove a plan from here as soon as it's done, without waiting for the bump. When only a part is done, remove that part.

## To build

Backports:

- [ ] **Custom typing indicators**: replaces `CustomTypingIndicator`.
- [ ] **Newer server settings** (suggestions 274, 103 and 101), a big one. Looked up on December 29, 2026 in docs.discord.food (`guild`, `auto-moderation`, `guild-template`, `sticker`, `discovery` and `guild-analytics` pages) and, where marked, the web client's own code. Routes start with `/guilds/{id}`. The new pages need Manage Server unless noted.
  - The pages' places in the grouped list (`newserversettings/GroupedList`), as in the user's screenshots of the Android app: Server Tag and Server Template after Integrations, Stickers after Emoji, and Server Insights after Community Settings.
  - **Server Tag**: `PATCH /profile` with `tag` (2 to 4 characters), `badge`, `badge_color_primary` and `badge_color_secondary`, only with the `GUILD_TAGS` feature. Four more badge packs have features of their own (`GUILD_TAGS_BADGE_PACK_...`). Profile decorations and server tag already draws tags.
  - **Server Template**: `/templates` (GET, POST with `name` and `description`), and with the template's code PUT to sync it, PATCH and DELETE. `is_dirty` says the server changed since the last sync.
  - **Stickers**: `/stickers` (GET, POST as a form with the file, at most 500 KB), PATCH (`name`, `description`, `tags`) and DELETE. Needs Create Expressions, or Manage Expressions for other people's. 5 slots, then 15, 30 and 60 by boost level.
  - **Server Insights**: `/analytics/...` with `start`, `end` and `interval` (0 hourly to 3 monthly): joins and where they came from, leavers, retention, messages by text and voice channel, audience. Needs View Server Insights. The web client only has the routes for the overviews and retention, and links to the Developer Portal for the rest. Which servers have insights wasn't checked.
  - **Roles**: 126.21's role page only shows an icon the role already has, and only a picture, not an emoji. Setting one is `icon` or `unicode_emoji` in `PATCH /roles/{role}`, with the `ROLE_ICONS` feature. Member counts are `GET /roles/member-counts`. Members are `GET /roles/{role}/member-ids` (100 at most, never for @everyone), and adding several is `PATCH /roles/{role}/members` with `member_ids` (30 at a time). 126.21 has a role members page of its own that nothing opens (`WidgetServerSettingsRoleMembers`): see if it still works. Roles also have a `description` now (90 characters), and the role page lacks the newer permissions.
  - **Existing pages**, options 126.21 lacks: Overview has no description, boost progress bar or member list activity; Community has no safety alerts channel; Security has only the 2FA requirement, so no raid alerts, no pausing of invites and DMs (`/incident-actions`, in Server security alerts already) and no invites turned off (`INVITES_DISABLED`). Bans can be searched with `/bans/search` (web client).
  - **Not in the screenshots**, but the web client has pages for them: Soundboard (`/soundboard-sounds`), Onboarding, Discovery, Server Profile, Server Theme, Boost Perks, Webhooks and the member rules. Ask the user which are wanted.
  - **At the end**, merge the Essential fix "Server settings" (`ServerSettingsFix`: integrations, command permissions, bans, audit log, invites) into it. That one is on by default, so nobody may lose its fixes in the merge.
- [ ] **Playing .wma files** (Audio player fix, suggestion 275): neither Discord's player nor Android normally supports WMA, and no ready-made decoder for Android was found, so it needs one of its own, with a reader for its ASF container. For normal WMA (versions 1 and 2) only, not Pro, Lossless or copy-protected files. Needs a few real .wma files to test with.
