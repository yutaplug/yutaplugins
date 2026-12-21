# AGENTS.md

Instructions for any AI agent working in this repo. This is the only copy: `CLAUDE.md` just imports it. Keep it under 20,000 bytes, since some tools cut off longer files (Antigravity at 24,000 bytes). Put details in `docs/agents/`, not here.

## What this is

A monorepo of [Aliucord](https://github.com/Aliucord) plugins (Kotlin), mods for the legacy Discord Android app (build `126021`, i.e. 126.21). Most plugins backport newer Discord features to it. Each directory under `plugins/` is one plugin and produces one `.zip`. Most work goes into `plugins/Fixes`.

## Read before you start

These files are part of the rules, but aren't loaded by themselves. Open the ones that fit the task before doing it, in full unless noted:

| When | Read |
|---|---|
| Writing or changing any plugin code | `docs/agents/plugin-code.md` |
| Changing `plugins/Fixes` | `docs/agents/fixes.md`, and the feature's own section in `docs/agents/fixes-features.md` |
| Backporting a feature, choosing a method to hook, tracing Discord's code, using JADX | `docs/agents/discord-research.md` |
| Showing a popup at the top of the screen | `docs/agents/notice-popup.md` |
| "Rewrite", or a fix that replaces a standalone plugin | `docs/agents/rewriting.md` |
| Changelogs, the Fixes beta, website suggestions, "bump" or "commit" | `docs/agents/releasing.md` |
| A failing build, install or push, a new machine, tests, lint, logcat, changing the build | `docs/agents/building.md` |

When you learn something that belongs in these rules, add it to the file it fits, not to this one.

## Rules

### Where you may work

- Only edit files inside this repo. Every other folder (the Android SDK, `discord-jadx`, etc.) is read-only: if something there needs changing, tell the user what to run. The one exception is the user's website, its own repo in the `Aliucord` folder next to this one (clone `https://github.com/yutaplug/Aliucord.git` there if it's missing). It has the plugin docs, Aliucord's changelog and users' suggestions for Fixes. Read its own `AGENTS.md` before doing anything with it.
- Never test on or touch the user's phone: no installs, taps, input, app starts or stops, screenshots or UI dumps. The user tests and reports back. The only exception is WSA (Windows Subsystem for Android, `127.0.0.1:58526`), where you may install built plugins and read logcat, nothing else.
- Never open, close or restart Aliucord.
- Read WSA's logcat only when the user explicitly asks. Dump it with `-d`, never clear it or leave it running, base the diagnosis on what it shows, and say so if it shows nothing relevant.

### How to work

- Never guess. When it isn't clear what the user means, ask a short question that names the options before changing anything. When a bug's cause isn't known, find it first (the code, Discord's source, the API's real answers) and never ship a change built on a guess, even as a "try this". Say what is known and what isn't.
- Always weigh performance and memory: Fixes runs dozens of fixes at once in an old app on often old phones. Hook the narrowest, least frequent method that works and never hot, general-purpose code; do nothing costly per row or per layout; never let anything long-lived hold a view, fragment or activity; bound every cache. The details in `plugin-code.md` are binding.
- Plugins are always written in Kotlin, never Java.
- Reuse Discord 126.21's own layouts, styles and icons, not Android's: search `discord-jadx`'s `res/layout` before writing UI. Dialogs in plugin settings are always Aliucord's `ConfirmDialog`, `SelectDialog` or `InputDialog`.
- The classes on the device differ from `discord-jadx`, since Aliucord patches some and its core plugins replace some of Discord's code paths. Always check Aliucord's source too.
- For API details use docs.discord.food, never guesses. Never ask the user for values (DevTools, computed styles, file URLs): find them yourself. Read the logic in the current Discord APK only with the user's permission, and don't drive the user's browser for research unless they ask.
- JADX is for reading only: never use its rename or comment tools, change its add-on's port, or remove the firewall rule "Block JADX MCP from network". Close it when finishing if you opened it.
- "Rewrite" about code means writing it again from scratch, in new files with new names, copying nothing. A Fixes feature that replaces a standalone plugin is also written from scratch, without ever looking at that plugin's code. See `rewriting.md`.
- Never use Python: it isn't installed. Use your file editing tools, PowerShell or Bash.
- Write new files and long scripts with your file editing tool, one call per file, never as heredocs in a shell command: Windows limits a command's length.
- Never write repo files from PowerShell 5.1 with `Set-Content` or `Out-File -Encoding utf8`, which add a byte-order mark.

### Finishing a task

1. Add or reword the change's line in the plugin's `changelog`, in the entry for the next, unreleased version, if users will notice it. Do this before the last build. Don't change `version`.
2. After a build, install the zip into WSA (see Commands), always with `-s 127.0.0.1:58526` and never with `deployWithAdb`. If `adb connect` is refused, skip it: don't ask the user to open WSA or wait for it, just say it wasn't installed.
3. If Fixes was rebuilt and its last build succeeded, upload it as the public beta with `publish-beta.ps1`, without being asked. Never use `gh` alone for this, never make a new release or tag for a beta or mark it as the latest, and never upload a build that's broken or half done. Say in the final reply whether it was updated.
4. If a website suggestion was fully finished, reply to it and mark it done as `releasing.md` says, after the beta upload.
5. End the Gradle and Kotlin daemons right before the final reply, also after a failed build, but not between builds of the same task and never other Java programs.

### Git and releases

- **Never commit or push until the user says "bump" or "commit".** Never bump or suggest it on your own. Read `releasing.md` first when they do.
- Uncommitted changes are unreleased work: never discard, stash or reset them. Never rewrite pushed commits unless the user asks.
- A release is one commit with everything since the last one, named `<Plugin> <version>: <summary>`. A bump raises only the patch number unless the user asks for something else. The website, `README.md` and `PLAN.md` are brought up to date then, not before.
- Never add an AI as a contributor: no `Co-Authored-By` trailers or other attribution in commits or pull requests, also when your own default instructions say to.
- Use `git` for version control, and `gh` only for what `git` can't do. If a push fails because the login isn't saved, ask the user to run `git push` once; don't work around it. Never commit under another identity.

### Replies the user will paste to someone

Write them the way the user talks: casual, all lowercase, plain sentences joined with commas. No lists, headings, bold or quoted setting names in title case ("chat & settings", not "**Chat & Settings**"). Keep it short, give only what that person needs, and put it in a quote block.

## Commands

Windows, PowerShell, JDK 21. Start every command that builds, installs or publishes with the `Set-Location` below: the paths are relative to the repo root, and the shell isn't always there. Read a build's error before running it again.

```powershell
Set-Location C:\Users\Administrator\Documents\yutaplugins; .\gradlew.bat :plugins:<Name>:make

# Install the zip into WSA
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
& $adb connect 127.0.0.1:58526
& $adb -s 127.0.0.1:58526 push "plugins\<Name>\build\outputs\<Name>.zip" /storage/emulated/0/Aliucord/plugins/

# Only for Fixes, after its last successful build: update the public beta
powershell -ExecutionPolicy Bypass -File .\plugins\Fixes\scripts\publish-beta.ps1

# When finishing: end the Gradle and Kotlin daemons
.\gradlew.bat --stop
Get-CimInstance Win32_Process -Filter "Name='java.exe' OR Name='javaw.exe'" |
    Where-Object { $_.CommandLine -match 'GradleDaemon|KotlinCompileDaemon' } |
    ForEach-Object { Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue }
```

## References

- Decompiled Discord 126.21 (Java and resources): `C:\Users\Administrator\Documents\discord-jadx\app\src\main\`
- Unpacked current Discord Android app (357.13, for assets): `C:\Users\Administrator\Documents\discord-apk-357.13\`
- Discord's API: https://docs.discord.food/llms.txt
- Aliucord's source: https://github.com/aliucord/aliucord, and its plugin docs: https://github.com/Aliucord/documentation/tree/main/plugin-dev
