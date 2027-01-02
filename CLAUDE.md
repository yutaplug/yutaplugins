# CLAUDE.md

Instructions for any AI agent working in this repo (there's no `AGENTS.md` anymore). What's only needed for some tasks is in `notes/`, see "Which notes to read". When you learn something that belongs in these rules, add it to the section it fits, or to the right file in `notes/` when it's only about one feature or kind of task, and don't repeat what's already somewhere. Some tools cut off long files (Antigravity at 24,000 bytes): if the end is missing (the last section is "Build architecture"), read the rest from disk before starting. Keep Rules and Commands at the top for the same reason.

## What this is

A monorepo of [Aliucord](https://github.com/Aliucord) plugins (Kotlin), mods for the legacy Discord Android app (build `126021`, i.e. 126.21). Most plugins backport newer Discord features to it. Each directory under `plugins/` is one plugin and produces one `.zip`. Most work goes into `plugins/Fixes`.

## Which notes to read

Always read these before the task they're for:

| Before | Read |
|---|---|
| Working on a Fixes feature | Its section in `notes/fixes.md`, and those of the features it touches. Search the `###` headings and the fix's package name or id, and read only those sections, not the whole file |
| Adding a fix, or changing Fixes' settings page, plugin replacing, shared helpers or libraries | "How Fixes is built" and "Bundled libraries" in `notes/fixes.md` |
| Showing Discord's popup at the top of the screen (`NoticePopup`), in any plugin | "Discord's in-app popup" in `notes/fixes.md` |
| Working on another plugin | Its section in `notes/other-plugins.md`, if it has one |
| Backporting a feature of newer Discord | `notes/research.md` |
| Writing a changelog entry, a bump, commit, release or beta, or replying to a website suggestion | `notes/releases.md` |
| Looking into Aliucord crashing at startup, in WSA, or in native code (`Fatal signal`) | `notes/crashes.md` |

## Rules

### Where you may work

- Only edit files inside this repo. Every other folder (the Android SDK, `discord-jadx`, etc.) is read-only: if something there needs changing, tell the user what to run. The one exception is the user's website, its own repo in the `Aliucord` folder next to this one (clone `https://github.com/yutaplug/Aliucord.git` there if it's missing). It has the plugin docs, Aliucord's changelog and users' suggestions for Fixes. Read its own `CLAUDE.md` before doing anything with it. The setup app's repo (see "New machine") may be changed too, when the user asks for it.
- Never test on or touch the user's phone: no installs, taps, input, app starts or stops, screenshots or UI dumps. The user tests and reports back. The only exception is WSA (Windows Subsystem for Android, `127.0.0.1:58526`), where you may install built plugins and read logcat, nothing else.
- Never open, close or restart Aliucord.
- Read WSA's logcat only when the user explicitly asks. Dump it with `-d`, never clear it or leave it running, base the diagnosis on what it shows, and say so if it shows nothing relevant.

### How to work

- Never guess. When it isn't clear what the user means, ask a short question that names the options before changing anything. When a bug's cause isn't known, find it first (the code, Discord's source, the API's real answers) and never ship a change built on a guess, even as a "try this". Say what is known and what isn't.
- Always weigh performance and memory: Fixes runs dozens of fixes at once in an old app on often old phones, so small costs add up (users have reported lag and memory leaks). Hook the narrowest, least frequent method that works and never hot, general-purpose code; do nothing costly per row or per layout; never let anything long-lived hold a view, fragment or activity; bound every cache. The details in "Writing plugin code" are binding.
- Plugins are always written in Kotlin, never Java.
- Reuse Discord 126.21's own layouts, styles, rows, fonts and icons, not Android's, which don't match and make text unreadable: search `discord-jadx`'s `res/layout` before writing UI.
- For API details use docs.discord.food, never guesses. Never ask the user for values (DevTools, computed styles, file URLs): find them yourself. Read the logic in the current Discord APK only with the user's permission, and don't drive the user's browser for research unless they ask.
- When the user says to wait for another session, look up which sessions are working in this folder, ask to be told when that one finishes (in Claude: `SendMessage` with `notify_when_idle`), and set one timer as a backup. Until then only read: don't edit, build or end daemons, since sessions share the files and the build. When it stops, check that it's really done and not only asking the user something, look at `git status` and `git diff` again, then do the task without being told again. Only do this when the user says so.
- "Rewrite" about code means writing it again from scratch, in new files with new names, copying nothing. A Fixes feature that replaces a standalone plugin is also written from scratch, without ever looking at that plugin's code. See "Rewriting code, and replacing standalone plugins".
- Never use Python: it isn't installed. Use your file editing tools, PowerShell or Bash.
- Write new files and long scripts with your file editing tool, one call per file, never as heredocs in a shell command: Windows limits a command's length.
- Always change existing files with your file editing tool too, never with `sed`, Perl, Node (it isn't installed) or a script of your own, also when there are many edits or the same change is needed in many places. Keep each file's line endings: many files here have Windows ones (CRLF), and Git Bash's `grep` and `cat -A` don't show them. Look at `git diff` afterwards.
- Never write repo files from PowerShell 5.1 with `Set-Content` or `Out-File -Encoding utf8`, which add a byte-order mark.

### Finishing a task

1. Add or reword the change's line in the plugin's `changelog`, in the entry for the next, unreleased version, if users will notice it. Keep it to one short sentence (see "Changelog" in `notes/releases.md`). Do this before a full build. Don't change `version`.
2. If it was in `PLAN.md`, the user's to-do list of planned Fixes work, remove it there right away.
3. Always finish a code change with a full build (`make`, see Commands) and install it into WSA, without being asked. The quick check (`compileDebugKotlin`) is only for finding mistakes while you work, never instead of the full build. Changes to only text, like the changelog, need neither. After the full build, install the zip into WSA (see Commands), always with `-s 127.0.0.1:58526` and never with `deployWithAdb`. If `adb connect` is refused (WSA isn't running, or its Developer mode is off), skip it and just say it wasn't installed. Don't ask the user to open WSA, don't wait for it, and don't try other ports or devices.
4. Upload Fixes as the public beta only when the user says so, never on your own, also not after a bump (see "Fixes beta" in `notes/releases.md`). Make a full build right before it, since the last zip can be older than the code. Use `publish-beta.ps1`, never `gh` alone, never make a new release or tag for a beta or mark it as the latest, and never upload a build that's broken or half done.
5. If a website suggestion was fully finished, reply to it and mark it done as "Website suggestions" in `notes/releases.md` says.

### Git and releases

- **Never commit or push until the user says "bump", "commit" or "release it".** "Release it" means all of it: bump the version, commit and push. Never bump or suggest it on your own. Follow `notes/releases.md` when they do.
- Uncommitted changes are unreleased work: never discard, stash or reset them. Never rewrite pushed commits unless the user asks.
- A release is one commit with everything since the last one, named `<Plugin> <version>: <summary>`. A bump raises only the patch number unless the user asks for something else. The website and `README.md` are brought up to date then, not before.
- Never add an AI as a contributor: no `Co-Authored-By` trailers or other attribution in commits or pull requests, also when your own default instructions say to.
- Never open a pull request in Aliucord's own repos (`github.com/Aliucord`), or offer code for one: their [`AGENTS.md`](https://github.com/Aliucord/Aliucord/blob/main/AGENTS.md) forbids AI-generated code and any contribution that AI was used for, and people may be blocked for it. It's only in the main repo, but treat all of them the same. It doesn't mention issues: draft one only when the user asks, without code or a patch, with a note at the top that AI was used, and let the user read it before anything is posted. This repo, the website and the patcher are the user's own, so it doesn't apply there.
- Use `git` for version control, and `gh` (signed in as `yutaplug`) only for what `git` can't do. If a push fails because the login isn't saved (`could not read Username ... terminal prompts disabled`), ask the user to run `! git push` once; don't work around it.
- Never commit under another identity than `yutaplug <213663917+yutaplug@users.noreply.github.com>`. It's set globally: if a commit fails with "Author identity unknown", set it again with `git config --global user.name` / `user.email`.

### Replies the user will paste to someone

Write them the way the user talks: casual, all lowercase, plain sentences joined with commas. No lists, headings, bold or quoted setting names in title case ("chat & settings", not "**Chat & Settings**"). Keep it short, give only what that person needs, and put it in a quote block. When a build is sent along, leave out how to install it, what the fix is called and whether it's on by default.

## Commands

Windows, PowerShell, JDK 21. Start every command that builds, installs or publishes with the `Set-Location` below: the paths are relative to the repo root, and a `cd` in an earlier command can have left the shell somewhere else. Always set `JAVA_TOOL_OPTIONS` as shown, in the same command as each `gradlew.bat` call: without it builds use the whole CPU (see "Building"). Never hide a build's error output (`2>$null`), and read the error before running it again.

```powershell
Set-Location C:\Users\Administrator\Documents\yutaplugins
$env:JAVA_TOOL_OPTIONS = "-XX:ActiveProcessorCount=4"
# While working: the quick check, which only compiles the code and makes no zip
.\gradlew.bat :plugins:<Name>:compileDebugKotlin
# When a code change is done, always (see "Finishing a task"): the full build
.\gradlew.bat :plugins:<Name>:make

# Install the zip into WSA, then check that it's listed with the new timestamp
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
& $adb connect 127.0.0.1:58526
& $adb -s 127.0.0.1:58526 push "plugins\<Name>\build\outputs\<Name>.zip" /storage/emulated/0/Aliucord/plugins/
& $adb -s 127.0.0.1:58526 shell ls -l /storage/emulated/0/Aliucord/plugins/

# Only when the user says so, never on your own (a bump is no exception): update the public beta, after a full build
powershell -ExecutionPolicy Bypass -File .\plugins\Fixes\scripts\publish-beta.ps1

# Only when the user asks for logcat: dump WSA's recent log (read-only), then search that file
# for the plugin's name, "Aliucord", "Exception", "AndroidRuntime", "F/art"
& $adb -s 127.0.0.1:58526 logcat -d -v time -t 5000 > "$env:TEMP\wsa-logcat.txt"

# Rarely needed
.\gradlew.bat make                                 # every plugin
.\gradlew.bat ktlintCheck                          # lint (never fails the build); ktlintFormat fixes it
.\gradlew.bat :plugins:Fixes:testDebugUnitTest     # the only unit tests (JUnit 4); one of them: --tests "*AccountAlertsTest*"
```

## References

- Decompiled Discord 126.21 source (Java + resources): `C:\Users\Administrator\Documents\discord-jadx\app\src\main\` (`com/discord/...` classes, `res/layout`, `res/values`, etc.). Use it to find classes/methods to patch and resource names for `Utils.getResId`.
- Current Discord Android app (assets only, see `notes/research.md`): an APK straight in `C:\Users\Administrator\Documents\`, usually APKMirror's `.apkm`. The user replaces it with newer versions, so never rely on its version or full name: take the newest `*discord*.apkm` or `*discord*.apk` there. Read-only, like `discord-jadx`.
- Discord API/protocol docs: https://docs.discord.food/llms.txt
- Aliucord source: https://github.com/aliucord/aliucord
- Microcord: https://github.com/microcord/microcord (Discord's old Android app rebuilt in Kotlin, with newer Discord's features added). The user likes its look for backports. Use it to see how a newer feature can look and behave in this app, and which requests it sends, but check API details against docs.discord.food. Never copy its code: it's AGPL-3.0, and features here are written from scratch.
- Aliucord plugin-dev docs: https://github.com/Aliucord/documentation/tree/main/plugin-dev

## Writing plugin code

### Performance and memory

- Hook the narrowest, least frequent method that works. Before hooking, check how often it runs: count the calls per user action (opening a channel, scrolling a list), not just which screen it's on. Every call to a hooked method goes through Aliucord's hook bridge (new argument arrays and hook objects, the original run by reflection), which is one or two orders of magnitude slower than the plain call, however early the hook returns. So never hook hot, general-purpose code: JSON readers (see Conventions), comparators and anything else a sort or loop calls (`compare`, `equals`, `hashCode`), Android framework helpers that every layout or view uses (`TypedValue.applyDimension`, `Resources` getters, `View`/`TextView` setters), or image loaders called for every image (`MGImages.setImage`). "Emojis with the same name" hooked `AutocompletableComparator.compare`, which sorts every usable emoji into the chat box's suggestions twice on every channel switch: over 100,000 hooked calls per switch, and switching channels and servers lagged until the option was turned off. Hook instead the method that builds or calls into the hot code once (here the two Rx functions that build the sorted sets, given a comparator of the fix's own), or replace the object it uses.
- When a hook on busy code is unavoidable, add it only while it has work to do (e.g. Font scaling hooks `applyDimension` only while a size is picked in Appearance, checked as each screen is made), return before touching the arguments otherwise, and never call `XposedBridge.invokeOriginalMethod` from it: use a before-hook that sets a result only when it has one.
- In per-row hooks (`onConfigure`, `onBindViewHolder`) or per-layout listeners (`OnGlobalLayoutListener`), return early when there's nothing to do. Don't allocate, parse, inflate or do I/O there. Cache what doesn't change, and move network and disk work off the main thread.
- Never let anything long-lived (an `object`, a fix's fields, a companion) hold a view, fragment or activity strongly. Every leaked view keeps its whole screen alive, and Discord rebuilds screens often (Screen refresh at startup, theme changes, rotation). In a `WeakHashMap`, the value must never reach its own key, also indirectly: a card holding its row, a watcher or listener capturing its view, a helper holding its list or screen, a pending `Runnable` holding its adapter, or an adapter whose click listeners hold the fragment (Keep channel list scroll's watch held its screen's adapter, and every rebuilt channel list stayed in memory). Then the entry is never freed. Hold such values in a `WeakReference` (the view tree, as listener or observer, usually keeps them alive anyway), or keep them in a view tag. Remove listeners and callbacks you add to long-lived objects when the fix stops.
- Copy a `WeakHashMap` (or a set made from one) with `ArrayList(map.keys)` / `ArrayList(map.entries)`, never Kotlin's `toList()`: for a one-entry collection `toList()` reads `size`, then calls `iterator().next()` without `hasNext()`, and when the garbage collector clears that key in between it throws `NoSuchElementException` (Profile effects' `SheetLooks.refresh` crashed this way when a profile closed while jumping to a search result). `ArrayList(...)` copies through `toArray()`, which stops at the last live entry.
- Build what outlives a screen (players, caches, views kept by a fix) from `context.applicationContext`, not from the screen's context, or it keeps the first screen alive (the audio player's ExoPlayer and its hidden `PlayerView` did).
- Bound every cache that grows with use (keyed by messages, users, links or typed queries) with an LRU or a size cap, and clear it in `stop`.

### Discord's and Aliucord's own code

- For dialogs in plugin settings UI, always use Aliucord's `com.aliucord.fragments.ConfirmDialog` (confirmations/errors), `SelectDialog` (single-choice lists/dropdowns), and `InputDialog` (text entry), never `AlertDialog` or custom dialogs. Show them with `.show(Utils.appActivity.supportFragmentManager, "Tag")` (or `parentFragmentManager` from inside a fragment/sheet). See `plugins/Fixes/.../FixOptionsPage.kt` for SelectDialog, `activities/ActivityLauncher.kt` for ConfirmDialog and `plugins/Fixes/.../imagedescriptions/AltText.kt` for InputDialog.
- Aliucord's manager also patches the base app's classes (`patches/src/` in the Aliucord repo), so the on-device classes differ from `discord-jadx`. For example, `com.discord.api.user.User` and `CoreUser`/`MeUser` gain `globalName`, `avatarDecorationData`, `collectibles`, `displayNameStyles` (`DisplayNameStyle`) and `primaryGuild`, which Gson then parses into real fields instead of skipping. Check there before assuming a newer API field is dropped.
- When investigating or patching Discord behavior, always also check the Aliucord source (https://github.com/aliucord/aliucord, especially `Aliucord/src/main/java/com/aliucord/coreplugins/`). Aliucord's core plugins already replace some of Discord's own code paths (e.g. `UploadSize` uploads attachments through Aliucord's `Http` to Google Cloud Storage instead of Discord's OkHttp), so the decompiled Discord source alone can be misleading.
- To find what calls a method, search `discord-jadx` for its name. Finding no callers never proves that a method is unused or rarely called: calls through Android's or Java's own code (Java's sorting calls `AutocompletableComparator.compare`) and through reflection don't show. For a Kotlin method with default arguments, also look up `<name>$default`, which most callers go through (`NoticePopup.enqueue$default` has `enqueue`'s real callers).
- `discord-jadx` can show a counter raised before it's used when the real code raises it after. In `ChatListEntry.createEmbedEntries` it shows attachments and embeds counted from 1, but they're counted from 0 (embeds go on after the attachments), so Show spoilers never revealed a message's first image. When an exact index, order or condition matters, check it with `javap -p -c` on `discord-126021.jar` in Gradle's cache.

### Conventions

- Source lives in `plugins/<Name>/src/main/kotlin/com/github/yutaplug/<lowercasename>/`. The entry class is annotated `@AliucordPlugin` and extends `com.aliucord.entities.Plugin`, implementing `start(context)` / `stop(context)`.
- Behavior is added by hooking Discord classes at runtime with `patcher.patch(Class, "methodName", arrayOf(paramTypes), Hook { ... })` (or `PreHook`/`InsteadHook`); `stop` should call `patcher.unpatchAll()` and undo any UI it injected.
- Discord's resources aren't available at compile time; look them up with `Utils.getResId("name", "id"|"layout"|"drawable"|"attr")`. Plugins usually reuse Discord's own layouts and theme attrs so they match native styling.
- Never call `isBlank()`, `isNotBlank()`, `ifBlank {}` or `isNullOrBlank()`, and avoid `trimIndent()` on runtime strings: they iterate an `IntRange`, and Discord's obfuscated stdlib makes that throw a `ClassCastException` (`... cannot be cast to kotlin.collections.IntIterator`) at runtime even though it compiles. Use `trim().isEmpty()` / `trim().isNotEmpty()` instead. `trimIndent()` on the `changelog` in `build.gradle.kts` is fine, since that runs at build time.
- `Unit` can't be used as an expression, since Discord's copy has no companion object ("Classifier 'class Unit : Any' does not have a companion object"): write `{}` for an empty `when` branch.
- Because Discord's jar supplies `kotlin.ranges`, `x in a..b`, `x in a until b` and `for (i in 0 until n)` / `for (i in list.indices)` compile to real `IntRange` iteration instead of plain comparisons: slow (a range check loops) and they break under the JVM unit tests (`NoSuchMethodError: IntRange.iterator()`). Use comparisons (`status / 100 == 2`, `x >= a && x <= b`), `Math.min`/`Math.max` instead of `coerceIn`, and `while` loops in hot or unit-tested code.
- Discord's jar keeps its own R8-stripped copies of a few stdlib classes under their real names (`kotlin.text.Regex`, `MatchResult`, `IntRange`, `IntProgression`, `LongRange`, `ArrayDeque`), and they win over kotlin-stdlib at compile time and runtime. `Regex` has no default arguments there (e.g. `find(input)` doesn't compile), so use `java.util.regex.Pattern` instead (see `embedplayer/EmbedLinks.kt`). Never use `buildList`/`buildMap`/`buildSet`: their builders need `ArrayDeque.Companion`, which Discord's copy lacks, so they throw `NoSuchFieldError` at runtime. Aliucord's own Badges core plugin does this, which is why Fixes' New badges builds the badge list itself when Aliucord's fails.
- To add a row to one of Discord's menus or sheets (message long-press, link long-press, etc.), copy one of that menu's own rows: inflate its Discord layout, take a row out of it, then change the row's id, text, icon and click listener. For example, `widget_chat_list_actions` → `dialog_chat_actions_reply` for the message menu and `widget_url_actions` → `dialog_url_actions_copy` for the link menu (see `makeRow` in `plugins/Fixes/.../imagesearch/ReverseImageSearchFix.kt`). Don't build a `TextView(ctx, null, 0, <style>)`: a style applied that way misses the row's padding, font and icon spacing, so it looks off next to the native rows.
- `MGImages.setRoundingParams(view, radius, true, null, ...)` doesn't make a picture round: its circle paints over the corners in the overlay color, so without one the picture stays square, also when its layout had made it round (`roundAsCircle` in Discord's `Avatar` styles). Leave such a view alone, or use Fixes' `RoundPicture.apply(view)`, which cuts the corners off (`RoundAnimated` for animated pictures).
- An added icon must always match the color of the icons around it, in the dark and light themes: check it against the native rows before calling it done. Watch the opacity: never tint a drawable that's already see-through (`..._a60_...`, or a `#99...` fill) with a see-through color, since the two multiply (Lock Thread's icon came out at 36% next to 60% ones). Either use the theme attribute's drawable untinted (`DrawableCompat.getThemedDrawableRes`, e.g. `ic_lock`; see `LockThreadFix`), or tint an opaque drawable.
- When giving a copied menu or sheet row its own icon, color the icon the way that menu's native icons are colored; don't leave the drawable's own color (Discord's drawables are often plain white, unless it's a per-theme one as described next) or rely on the copied row's `compoundDrawableTintList`, which is usually null. Many of 126.21's sheet icons aren't tinted at runtime but are per-theme drawables picked by a theme attribute (e.g. the channel sheet's Mute row uses `?attr/ic_channel_mute`: `ic_notifications_white_a60_24dp`, white at 60% alpha, in the dark themes, and `ic_notifications_grey_a60_24dp`, `#4f545c` at 60%, in the light one). Look the native row's drawable up in `res/values/styles.xml`/`res/drawable` and match it (see `ChannelListParts.label`). Destructive actions (close, leave, delete) are red: text and icon in `status_red` (`#ed4245`).
- To give a `CheckedSetting` row (`Utils.createCheckedSetting`) an icon on its left, don't use its own `setting_drawable_left` view: none of Discord's layouts use it, and an icon shown there sits at the very edge of the screen, without the row's 16dp margin (the Stream Settings sheet did this). Pad the row's `setting_container` and add an `ImageView` to the `CheckedSetting` itself, which is a `RelativeLayout`: 24dp, 16dp from the start, centered vertically (see `mode` in `voice/StreamSettingsSheet.kt`). In general, an added icon's left edge lines up with the titles and rows around it.
- `Utils.getResId(name, type)` caches by name only and ignores the type after the first lookup, across all plugins. When Discord has the same name under two types (check `res/values/public.xml`; e.g. `voice_controls_sheet_view` is an id and a layout, `ic_close_24dp` an attr and a drawable), whoever asks second gets the wrong resource. Use it for only one of the types and look the other up with `resources.getIdentifier(name, type, "com.discord")`. 1.2.32's CallSwipe asked for the id first, and the soundboard, Voice Changer and Activities vanished from the call controls.
- Never style a view by looking its style up by name (`TextView(ctx, null, 0, Utils.getResId("UiKit_...", "style"))`). Many of Discord's style names don't resolve that way, the lookup returns 0, and the view silently falls back to Android's default look: black text that doesn't match Discord's UI at all (the soundboard's section headers did this). Inflate a Discord layout that already has the view and take it out (e.g. `expression_picker_header_item` → `header_item_text` for section headers), or use the compile-time `com.lytefast.flexinput.R.i.<Style>` constant.
- Don't show dialogs/sheets on `Utils.appActivity.supportFragmentManager`. Aliucord only sets `appActivity` in `AppActivity.onCreate`, so after the user opens and closes another screen (settings, search, the image viewer, plugin pages) it points at a destroyed activity, and Discord's `AppDialog`/`AppBottomSheet.show()` swallow the resulting exception, so the dialog silently never appears. Use `parentFragmentManager`/`requireActivity()` inside a fragment, or unwrap the clicked view's context to its `FragmentActivity`, and keep `Utils.appActivity` only as a fallback. Fixes' "Plugin menus" fix (`appactivity/AppActivityFix.kt`) also repoints it on `onResume`.
- In a fix's `start`, never use `activity.window.decorView`: at app start it makes Android build the window before Discord has set it up, and the status bar stays hidden or blank. Use `window.peekDecorView()`, which is null until the window is there (Side panels on wide screens and Silent typing both did this).
- Discord's `AppBottomSheet.show(manager, tag)` silently does nothing while a fragment with that tag is still in the manager, and `dismiss()` only queues the removal. To replace a sheet with another of the same class (e.g. a profile with another profile), dismiss it, run `manager.executePendingTransactions()`, then show the new one (see `mainprofile/MainProfileFix.kt`).
- Never show an anonymous or local subclass of a fragment, dialog or sheet (`object : ConfirmDialog() { ... }`): Android refuses to add a fragment class that isn't public and static ("must be a public static class to be properly recreated from instance state"), and Discord's `show()` swallows the exception, so it silently never appears (the Activities sign-in question did this, and the activity waited forever). Use the class itself (`ConfirmDialog()` with its listeners, `isCancelable = false` when every way out has to be seen) or a named top-level class.
- In a settings page opened with `Utils.openPageWithProxy` (any `SettingsPage`), never check `isAdded`, `view` or `isResumed`, and don't use `parentFragmentManager`. Aliucord's `AppFragmentProxy` runs the page's lifecycle by hand without adding it, so `isAdded` is always false and `view` null: an async callback that checks them silently does nothing, which is how the Devices page stayed on "Loading…". Keep the page's own open/closed flag (set in `onDestroyView`), take the context from `linearLayout.context`, and show dialogs on the activity unwrapped from that context (see `DevicesPage`).
- When re-running a Discord view model's handler yourself (e.g. `EmojiPickerViewModel.handleStoreState` to redraw a list), call it on the thread Discord does. Most are subscribed with `ObservableExtensionsKt.ui(...)`, so that's the main thread. Running one from `Utils.threadPool` updates views off the main thread and broke the whole chat screen (Emoji skin tones did this).
- Don't hook small private Discord methods (e.g. `WidgetChatListAdapterItemMessage.configureReplyAuthor`): ART's ahead-of-time compiler can inline them into their caller, and then the hook only fires some of the time, depending on whether that code is running compiled or interpreted. It looks like a random bug. Hook the public method that calls them (here `onConfigure`) and redo the small part of their logic there.
- Never hook very hot, general-purpose methods that run constantly on every thread, like Gson's `ReflectiveTypeAdapterFactory.Adapter.read` (every JSON object the app parses), `JsonReader` methods, `TypeAdapter.read`, or OkHttp internals, and never call `XposedBridge.invokeOriginalMethod` from inside such a hook. On Android 7 (API 24/25) this corrupts ART's heap and the app dies at startup in the garbage collector (`F/art: mark_sweep.cc ... Tried to mark 0x... not contained by any spaces`, then `Runtime aborting`). The main thread's stack in that crash points at whatever was running at the time, not at the hook, so it looks unrelated (Profile connections did this). To read or write a JSON field 126.21 doesn't have, use Fixes' `GsonFields` (it adds or replaces a field in the adapter's field map once, from `ReflectiveTypeAdapterFactory.Adapter`'s constructor; see `componentsv2/LinkEmbeds.kt`, `imagedescriptions/AltText.kt`, `friend/FriendRequestsFix.kt`). For polymorphic types, change the label map passed to `RuntimeTypeAdapterFactory$1`'s constructor (`componentsv2/RawComponents.kt`). Discord's Gson is renamed: `JsonWriter.nullValue()` is `s()`, `value(boolean)` is `I`, `value(String)` is `H`, `Gson.fromJson` is `d`/`f`, `toJson(JsonElement, JsonWriter)` is `n`, and `JsonElement` has no `isJsonArray`/`asString` (go through `toString()`). Otherwise, hook the narrowest place: for API responses, Retrofit's Gson reader `i0.e0.a.c.convert` (once per response; check its `TypeAdapter` and skip everything else first; user profiles already go through Fixes' `ProfileResponses`, which hands each one to every fix that listens, since only one before-hook can take over that reader), and for gateway events, Aliucord's `GatewayAPI.onEvent`.
- Never open a second `GatewaySocket` (e.g. for another account): Aliucord's `GatewayAPI` and Fixes' Account switcher hook that class and take whatever arrives for the open account's, so the wrong login would be saved. BetterMessageLogger's Other accounts has a small connection of its own (`AccountConnection`), which identifies itself like Discord's. Discord sends a connection no messages of servers over `large_threshold` (250 at most) that it hasn't opened.
- When Aliucord (a core plugin) or another plugin already *replaces* a method (`instead`/`InsteadHook`, or a before-hook that sets `result`), hooks registered after it at the same priority are skipped entirely, after-hooks included. To still see or change the result, hook with `object : XC_MethodHook(PRIORITY_HIGHEST)` (see `ServerHoldFix`, `NewBadgesFix`).
- Hooks of the same priority run in a random order on each app start. A fix that adds rows to a list other plugins also change (the server list's `setItems`) does so at `PRIORITY_HIGHEST`, so it runs first: Ushie's HideServers remembers that list by position, and rows added after it shifted its icons. Such plugins may also hand the changed list back, so don't add the row twice.
- `PluginManager.isPluginEnabled(name)` is true for any plugin that was never turned off, also one that isn't installed. Check `PluginManager.plugins.containsKey(name)` too (Modern channel list's old boost badges never showed, and Rules channel icon always had the new book, because the missing NewIcons plugin counted as on).
- Don't cast a Discord object to a Kotlin function type (`as (Foo) -> Bar`): Kotlin checks that cast with its own `kotlin.jvm.internal` function classes, which Discord ships renamed, so it throws a `ClassCastException` (`... cannot be cast to kotlin.jvm.functions.Function1`) even when the class implements `Function1`. Call its `invoke` method by reflection instead.
- `discord-jadx` has some methods and classes renamed for readability, marked with a `renamed from: <name>` comment (e.g. a lambda's typed `invoke` shows as `invoke2`, and an inner class named `$1$1` shows as `$1$AnonymousClass1`). By reflection (`Class.forName`, `getDeclaredMethod`), or anywhere the real name matters, use the name in that comment: Emojis with the same name looked up `$1$AnonymousClass1`, threw `ClassNotFoundException` on start, and did nothing in 1.2.19. When unsure, check the class with `javap` on the Discord jar in Gradle's cache (`discord-126021.jar`).
- Never time anything that must last (auto-dismiss, delays) with a `ValueAnimator`/`ObjectAnimator`: with Android's animations off (Battery saver on many phones, "Remove animations", or animator duration scale 0), animators end immediately. Use a `Handler` timer.
- A view tag key (`view.setTag(key, value)`) must be a resource id: Android throws `IllegalArgumentException` for any other int, including one from `View.generateViewId()`. Reuse an id of Discord's that names a view on an unrelated screen (see `profilestyles/TagKeys.kt`, `ReportMenusBackport.tagKey`), or use a string tag.
- Never let an instance of a plugin class end up inside data Discord serializes into an `Intent`/`Bundle` (Discord passes some screens their arguments as `Serializable`, e.g. forms: `ModalComponent.Options` holds the whole `InteractionModalCreate`). Android reads it back with the app's class loader, which can't see plugin classes, so the screen crashes with `BadParcelableException`/`ClassNotFoundException`. Give such classes a `writeReplace()` that saves them as one of Discord's own classes, and turn them back where they're used (see `V2Component` in `plugins/Fixes/.../componentsv2/`).
- From Kotlin, `SomeDiscordClass.Companion` resolves to the nested class, not the Java static `Companion` field, so its instance methods can't be called that way; read the field by reflection. Likewise okio's `Buffer.clone()` resolves to `kotlin.Cloneable`'s protected one; call it via reflection.
- Plugins can't declare activities. When one needs its own screen, it has to borrow one from Discord's manifest: Fixes' Play embeds opens Play Billing's `ProxyBillingActivity` (the only one that handles rotation itself) with a marker extra and hooks its `onCreate` to show its fullscreen player instead (`embedplayer/FullscreenPlayer.kt`). Views shown in a borrowed screen, or made from the app's context, need the source screen's theme copied in with `ThemeUi.copyTheme`, or Discord's styled views fail to inflate. Never call `theme.setTo(...)` yourself: up to Android 9 it drops all of Discord's attributes between contexts whose resources were loaded apart, as Discord's screens' always are (up to 1.2.60 the audio player crashed there on every play).
- Never wait for a lock of Discord's (`synchronized(store)`, or a store's `synchronized` method) in code that runs while Discord makes a list or model, like a function given to `Observable.combineLatest`. Discord often holds its `ObservationDeck`'s lock then, and other threads take that one while they hold a store's (`StoreMessagesLoader.jumpToMessage` does, through `observeId`), so the two wait for each other and the app freezes for good. BetterMessageLogger 1.1.7 did this. Listen to the store's subject and keep its last value instead (`LoadedHistory`).
- Only `Fixes` ships Android resources (`src/main/res`); that needs an `android { namespace = ... }`. Fixes looks its drawables up by name in package `com.github.yutaplug.fixes` (e.g. the Profile connections fix's `connection_<type>[_light]` icons).

## The `Fixes` plugin

`Fixes` is where most of the repo's work goes: fixes for what's broken in Discord 126.21, and backports of newer Discord features. Many were separate plugins before; new backports are added here rather than as new plugins.

Each fix is a `Fix` subclass in its own subpackage of `plugins/Fixes/src/main/kotlin/com/github/yutaplug/fixes/`, listed in `Fixes.kt`. How that works, and a section per feature, is in `notes/fixes.md`. Two mistakes the build doesn't catch:

- Never change an existing fix's `id`: it's the key of its saved on/off setting.
- `logger`, `patcher`, `plugin`, `settings` and `resources` don't exist yet while a fix is being created, so a field made from one has to be `by lazy`. Otherwise all of Fixes doesn't load.

## Rewriting code, and replacing standalone plugins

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
- When a Fixes feature replaces a plugin from this repo (its `id` or `alsoReplaces`), always delete that plugin's folder under `plugins/` in the same release, without asking, and take it out of `README.md` and the website's plugin sections. Say so in the release's commit message ("remove IRC and QuickDownload"). Do it at the bump, not before, so the plugin stays available until its replacement is out. Before a bump, check every plugin the release replaces against the folders in `plugins/`.

## Building and tools

### Building

The quick check (`compileDebugKotlin`) finds what nearly always breaks a build: typos, wrong types, missing imports. For a small change to Fixes with Gradle already running it took 2 seconds, and the full build 35 to 39 (December 2026). It skips R8, `compileDex` and the packaging, which mostly fail after a library changed. Neither finds what only goes wrong in the app, like a wrong name in a hook or in reflection, so check those names yourself (see "Conventions").

JDK 21 is Temurin, found through the user's `JAVA_HOME`. The Android SDK location comes from the gitignored `local.properties` (`sdk.dir`).

Builds run at low priority (`org.gradle.priority=low` in `gradle.properties`), so the PC stays usable while one runs: the Gradle daemon and everything it starts (the Kotlin daemon, R8) get Windows' "BelowNormal" priority, and builds take about as long as before. Keep that line. Low priority doesn't stop a build from using the whole CPU, which made the fans loud and the PC lag, so the build command also has `-XX:ActiveProcessorCount=4` in `JAVA_TOOL_OPTIONS`: Gradle, the Kotlin daemon and R8 then each act as if the CPU had 4 threads (it has 16). A full Fixes build peaked at 50% CPU instead of 86%, and took no longer. If the user still notices it, lower the number. Never put the limit in `gradle.properties`, which GitHub's build machines use too. A daemon that's already running keeps the limit it started with.

If Gradle fails at once with "Unable to establish loopback connection", the build was started from the Claude desktop app, which has a bug with Java's local sockets ([claude-code#77508](https://github.com/anthropics/claude-code/issues/77508)). The user runs Claude Code in a terminal now (since January 2027), where it doesn't happen.

### New machine

On a new machine, the user runs `Setup.exe`, which sets up everything needed to build. It has a private repo of its own, `https://github.com/yutaplug/yutaplugins-setup`, in the `yutaplugins-setup` folder next to this one. When something about setting up a PC changes (another JDK or SDK version, a new step), the app needs the change too. Read that repo's own `CLAUDE.md` before doing anything with it.

### Looking at videos

Users often show a bug in a screen recording. ffmpeg isn't installed, and a hidden browser pane doesn't decode videos, but `scripts/video-frames.ps1` lays a video's frames out as one picture, each with its time, using Windows' own media tools. Save the picture in your temporary folder, never in the repo, then open it with your image reading tool:

```powershell
# The whole video first, to find the moment
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\video-frames.ps1 -Video "<video>" -Out "<temporary folder>\frames.png"
# Then that moment up close: more frames in less time, and bigger
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\video-frames.ps1 -Video "<video>" -Out "<temporary folder>\close.png" -From 1.5 -To 2.5 -Count 26 -Columns 2 -Width 720
```

`-Top` and `-Bottom` (0 to 1) cut each frame to the part that matters, like `-Top 0.85` for the chat box in a recording of the whole screen. For animations, compare where things are from frame to frame (about 0.04 s apart), and check that the distances fit the cause you suspect.

### Build architecture

- `settings.gradle.kts` auto-includes every `plugins/<Name>/` directory that contains a `build.gradle.kts` or a Groovy `build.gradle` (no plugin uses Groovy now). Adding a plugin means creating that directory; no registration needed.
- `plugins/build.gradle.kts` holds all shared config, applied via `subprojects {}`: Android library + Aliucord gradle plugin + Kotlin + ktlint, compileSdk 36 / minSdk 21, Java/JVM 21, author/GitHub metadata, and `compileOnly` deps on `discord`, `aliucord`, and `kotlin-stdlib` 1.5.21 (the stdlib bundled in the Discord app — don't use newer stdlib APIs at runtime). Versions are in `gradle/libs.versions.toml`.
- Aliucord's Gradle plugin writes `manifest.json` in the `package` task's `doFirst` without declaring the version, description or changelog as inputs, so a version-only bump used to leave an "up-to-date" zip with the old manifest. `plugins/build.gradle.kts` declares them as `package` inputs to fix this; keep that block.
- Per-plugin `build.gradle.kts` is small: `version`, `description`, an `aliucord { changelog.set(...) }` block, and optionally `android { namespace = ... }`.
- The root `build.gradle.kts` still declares the Shadow plugin (`apply false`), but no plugin currently uses it.
- Only `Fixes` bundles libraries, see "Bundled libraries" in `notes/fixes.md`. The CI workflows are in `notes/releases.md`.
