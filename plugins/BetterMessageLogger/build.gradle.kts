version = "1.1.8"
description = "Keeps deleted messages and edit history visible in Discord chats."

aliucord {
    changelog.set(
        """
        # 1.1.8
        * Fixed the app sometimes freezing for good when you open a channel or jump to a message
        # 1.1.7
        * Fixed deleted messages disappearing when they were the only or the first message in the channel
        # 1.1.6
        * Fixed deleted bot messages not being marked as deleted, or making all logged messages disappear from the chat
        # 1.1.5
        * Other accounts, in the settings: choose which of your other accounts to log too, without switching to them. Covers DMs, group chats and servers with up to 250 members, while Discord is open. Needs the accounts to be saved in Account switcher of Fixes, and is off by default
        # 1.1.4
        * Fixed saved images and videos of deleted messages not downloading from the image viewer, or with the download button of Fixes
        # 1.1.3
        * Import database, at the bottom of the settings: adds the messages and edit history of another log to yours, like the BetterMessageLogger.db in the Aliucord folder of your old phone. Messages you already have aren't doubled, and places and people you ignore are left out
        * It also imports the log of the MessageLogger plugin, right from this phone or from its exported message_logger.db
        # 1.1.2
        * Ignore whole categories and single threads: long-press one and pick Message Logger. A category covers its channels, and a channel its threads
        * Edit history in the settings: show it in chat and in the message menu, only in the message menu, or only in chat
        * The dashboard shows messages with their Markdown, mentions and emojis, like chat. Tap a message to show its spoilers
        * Tag color and Text color use Discord's own color picker, with Reset, and show the color in the settings
        * Hide Message is now off by default. Turn it on in the settings
        * MessageLogger and SimpleMessageLogger are disabled automatically, since this plugin replaces them and they would log the same messages again. They stay in your plugin list
        * Fixed messages from blocked servers and channels being logged while Discord was still loading
        * Fixed all settings, like blocked channels, being lost when the app closed while saving them
        # 1.1.1
        * Hide Message can be turned off in the settings
        * Choose whether hidden messages stay hidden until Discord restarts or across restarts
        # 1.1.0
        * Rewritten from scratch, with a faster database that also works when logs aren't saved across restarts
        * New dashboard (top of the settings): browse by server, channel, DM or person, filter deleted or edited, search, and jump to a message
        * Hide any message until you restart Discord from its long-press menu
        * Edit history is always logged and shown in chat (the option is gone), and edits that remove an attachment keep that attachment
        * Choose which media is saved: uploaded files or link embeds, and images, videos, audio or other files, with a size limit
        * Pre-download media everywhere or only in selected servers, channels, DMs and people, with exclusions and an option for your own messages
        * Saved audio and files open from storage, and their download button saves a copy to Downloads
        * Deletions and edits of messages logged in an earlier session are now recorded even if you haven't opened that chat
        * Simpler settings: each option shows its current choice and opens a pop-up, and filter lists have their own pages
        * Deleted tag and text colors: choose one of Discord's colors, or pick any color with a picker or hex code
        * Deleted media is kept across restarts whenever logs are
        * Message Logger options for servers, channels and DMs, and edit history, now open as full pages
        * Block or allow a person, or see what they had logged, from the three dots on their profile
        * HideMessagesLocally is uninstalled automatically, since Hide Message replaces it and it made the logger record hidden messages as deleted
        # 1.0.29
        * The clear logs dialog no longer stops opening after you open and close another screen, like settings or an image
        # 1.0.28
        * Timestamps follow the CustomTimestamps plugin's format when it is enabled
        # 1.0.27
        * Show when a message was deleted in the deleted tag and edit history
        # 1.0.26
        * Use Aliucord's themed confirmation dialog when clearing saved logs
        * Use Discord's native settings rows, headers and dividers
        # 1.0.25
        * Make media options disabled by default
        * Add .nomedia to the media folder
        # 1.0.24
        * Small redesign and add toggle to keep media after restart
        # 1.0.23
        * Pop-up redesign
        # 1.0.22
        * Logged images and videos are saved and stay visible after restarting the app.
        * Media is pre-downloaded as messages arrive, so deleted attachments show even if you weren't in the channel (can be turned off).
        * Deleted media also shows for the current session when the database is off.
        * Added a Message Logger entry to server, channel and DM long-press menus to block or allow them quickly.
        * Compact settings, filter lists with names, and a cleaner edit history popup.
        # 1.0.21
        * Redesign
        # 1.0.20
        * Database migration
        # 1.0.19
        * Modernize pop-ups in settings
        # 1.0.18
        * Rewrite the plugin entirely in Kotlin.
        * Modernize settings and the edit-history popup with selectable versions and individual copy actions.
        * Improve database reliability and edit-history storage, with bounded caches and loading limited to the current message range.
        * Store logs in Aliucord/BetterMessageLogger.db without WAL, SHM, or disk journal files.
        # 1.0.17
        * Fix NitroSpoof
        # 1.0.16
        * Remove inline edit history immediately when deleting a logged message.
        # 1.0.15
        * Add visual color picker
        # 1.0.14
        * Add option to show edit logs in chat history (like other loggers)
        * Add option to change text color (eleted tag doesnt need to be hidden now)
        # 1.0.13
        * Fix HideMessages
        # 1.0.12
        * Add option to disable deleted tag
        * Add option to disable edit logs
        # 1.0.11
        * Fix PluginDownloader in link context menu
        # 1.0.10
        * Added a customizable color for the deleted-message tag and fixed crashes caused by excessive message-cache memory usage.
        # 1.0.9
        * Fixed context menus failing after deleting messages with images.
        # 1.0.8
        * Fixed deleted bot messages not being logged or restored.
        # 1.0.7
        * Fixed deleted messages being repositioned as older or newer live batches load.
        # 1.0.6
        * Fixed logged messages interfering with older/newer loading, channel jumps, and re-entry.
        # 1.0.5
        * Fixed database messages interfering with loading older live messages.
        # 1.0.4
        * Fixed channel and server whitelist/blacklist filtering for your own messages.
        # 1.0.3
        * Fixed link long-press context menus so PluginDownloader actions remain available.
        # 1.0.2
        * Modernized the settings screen with grouped sections, switches, action buttons, and improved spacing.
        # 1.0.1
        * Fixed message emojis not loading when deleted-message labels are applied.
        * Fixed the deleted marker not appearing on restored messages.
        * Moved BetterMessageLogger actions below the reaction picker.
        # 1.0.0
        * Initial plugin release!
        """.trimIndent(),
    )
}
