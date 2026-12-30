version = "1.0.2"
description = "Replace text in messages you send, messages in chat, and embeds, with plain text or regex rules."

aliucord {
    changelog.set("""
        # 1.0.2
        * Turning the plugin on or off, or changing a replacement, now always updates the messages already on screen.
        * This does **not** fix replacements that stop working after a while. The cause of that isn't known yet.

        # 1.0.1
        * Fixed replacements in sent messages and embeds randomly not showing.
        * Fixed unsent message replacements being applied twice when images are compressed.

        # 1.0.0
        * Initial release.
    """.trimIndent())
}
