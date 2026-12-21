# Rewriting code, and replacing standalone plugins

Read this when the user says "rewrite", or when a `Fixes` feature replaces a standalone plugin.

- When the user says "rewrite" about code (a plugin, a fix, or a feature or file inside one), it means writing it again from scratch:
  - Read the old code only to learn what it does (its features, settings, hooks and edge cases). Then close it and write new code: never copy it, paste it and edit it, or keep "the parts that were fine". Not even small helpers, constants, or class and function names.
  - Write it in new files with new class names, and delete the old files; never edit the old file into the new one. Renaming variables, reordering lines or rewording comments in the old code is not a rewrite, and neither is moving code from a standalone plugin into another one (like into Fixes).
  - Rethink how it's built, not just how it's written: new structure, new helper and variable names, its own checks and comments. Repeating the old code's logic line by line with other names still counts as copying.
  - What can stay the same is only what can't be written another way: Discord's and Android's classes, methods and resource names, API endpoints and field names, enum values, and the saved settings keys and formats. Facts like colors or a link pattern may keep their values, but are written out anew.
  - Keep what it does for the user: the same features, and the same plugin name and saved settings keys, so existing users' settings keep working. Everything else (structure, hooks, classes, UI code) is free to change and should follow this file's rules and conventions.
  - Fix every bug and make improvements wherever they're needed or found along the way, and mention them when done.
  - When the code was made by another person, remove every indicator that it was theirs (`author`, "ported from" comments, credits in changelogs or descriptions).
  - "Rewrite" about text (a description, changelog entry, website section, commit message) only means rewording it.
- When adding a feature to the `Fixes` plugin that already exists as a standalone plugin (in this repo or elsewhere), write it completely from scratch. Don't keep its features or settings, forget the existing plugin, and never look at its code or use it as a reference at all. Design and write the feature fully from scratch, from Discord's docs and 126.21's own code. The only tie to it is the replacement: name the plugin in the fix's `id` or `alsoReplaces`, so users who have it are offered to disable it. Don't import its settings (`importLegacySettings`).
