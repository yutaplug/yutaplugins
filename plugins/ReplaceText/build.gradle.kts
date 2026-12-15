version = "1.0.1"
description = "Replace text in messages you send, messages in chat, and embeds, with plain text or regex rules."

aliucord {
    changelog.set("""
        # 1.0.1
        * Fixed replacements in sent messages and embeds randomly not showing.
        * Fixed unsent message replacements being applied twice when images are compressed.

        # 1.0.0
        * Initial release.
    """.trimIndent())
}
