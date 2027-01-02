# Notes on other plugins

Everything but Fixes, which has `fixes.md`. Read a plugin's section before working on it, and add what you learn to it.

## ReplaceText stops working after a while

An open bug, reported by Samara Cynders on Discord (December 2026), also after 1.0.1. The cause isn't known, and 1.0.2 doesn't fix it, so don't ship a fix or call it fixed before it is.

- **Report**: replacements stop working at random. After 1.0.1, X/Twitter links were replaced, but Bluesky ones and others weren't. Nothing in the code treats them differently.
- **Fixed in 1.0.2**: the open chat wasn't always drawn again after turning the plugin on or off or changing a replacement, so messages already on screen kept their old text. That explains at most the part Samara called a "loading problem", when switching between ReplaceText and TextReplace.
- **Checked**: its hooks are on methods too big for ART to inline since 1.0.1. The TextReplace and CustomNameFormat plugins hook tiny ones, which very likely explains why those stop working. Fixes' Markdown hooks `DiscordParser.parseChannelMessage` too, but doesn't get in the way. In WSA the plugin started without errors, before the chat was drawn, and the bug was never seen there.
- **Not ruled out**: on Android 11 and 12, ART sets a static method's code again once its class is initialized, which could drop the hook on `parseChannelMessage` (static) if LSPlant doesn't put it back.
- **Can look like it**: a replacement whose result contains its own search text (`bsky.app` to `fxbsky.app`) is applied again with both "Unsent messages" and "Sent messages" on (`fxfxbsky.app`), and again when a sent message is edited.
- **To ask Samara**: screenshots of the replacements that fail, with their switches, whether it's messages they send, see, or embeds, their Android version, and whether switching channels or restarting brings it back.
