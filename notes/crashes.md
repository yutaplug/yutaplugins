# Crashes that aren't the plugins' fault

Read this when Aliucord crashes at startup, or in WSA. The rules for all work are in `CLAUDE.md`: read WSA's logcat only when the user asks.

## Every WebView crashes in WSA

WSA's WebView can get into a state where every `WebView` crashes Aliucord: a native SIGSEGV in ART's `Class::SetStatus` while `WebViewFactory.getProviderClass` loads the provider, before any plugin code runs (seen December 2026, `com.google.android.webview` 159; Discord's captcha screen and Fixes' Activities both crashed). Restarting WSA fixed it. When logcat shows that crash, ask the user to restart WSA instead of looking for a cause in the code.

## Aliucord crashes every time it opens in WSA (signal 5)

After some starts of WSA, Aliucord crashes every time it opens, also without any plugins, until WSA is closed completely and opened again (seen December 30, 2026): `Fatal signal 5 (SIGTRAP)` on the main thread, with one frame in `libart.so`, right after "Finished starting Aliucord". So ask the user to restart WSA first.

- **Cause**: not WSA's bug but one in Dobby, which Aliuhook 1.1.4 hooks native functions with (`io.github.vvb2060.ndk:dobby:1.2`, LSPosed/Dobby at `edb2af1`). On x86_64, `search_near_blank_page` puts a page 2 GB below the hooked function (here `Class::SetStatus`) with `MAP_FIXED`, without checking that the place is free, and here it replaced a page of Discord's code. What's there depends on the memory layout, which only changes when Android starts again. LSPosed's newer Dobby looks for a free place first.
- **How it shows**: the crash reports in WSA's `LocalState\diagnostics\tombstones_staging` have a single `rw-` page without a name in the middle of `base.apk`.
- **Also later, while it's used**: when that page was part of something that's removed again, like a finished thread's stack, it's signal 11 in `Class::SetStatus` or `ProfileSaver::ProcessProfilingInfo`, at the page's address (13 reports in WSA on December 29, 2026).
- **Fix**: the user's patcher has a fixed `libaliuhook.so` for x86_64 in its "Startup crash fix" since December 30, 2026 (`startup-fix/README.txt` in the website repo). The old and new code were compared on the crash reports' memory maps, and the user saw no crash over 2 restarts afterwards (December 30, 2026, no new crash report either). That's a good sign, not proof, since most starts of WSA were fine before too. If it comes back, look in the newest crash report for that page and for which `libaliuhook.so` was loaded (the fixed one's build ID starts with `565e3794`). An Aliucord made with the Manager still has the bug.
- ARM phones don't have it: Dobby only does this there with an option that Aliuhook never turns on.
- It was first reported to WSA-Next ([wesmar/wsa-next#327](https://github.com/wesmar/wsa-next/issues/327), closed, with the explanation), then to Aliucord ([Aliucord/hook#22](https://github.com/Aliucord/hook/issues/22), December 30, 2026). Never offer code or a pull request there (see "Git and releases" in `CLAUDE.md`).

It isn't the startup crash described next, which is signal 11 at `pc 0` on a background thread.

## Aliucord sometimes crashes while it opens (signal 11, `pc 0`)

Often several times in a row until it gets in ([Aliucord/Aliucord#807](https://github.com/Aliucord/Aliucord/issues/807), open since October 2026, without a log). The user has it too and says most users do. It leaves no crash file or stack trace, since Aliucord's crash handler only sees Java exceptions. The cause was found in one user's Fixes logs (Android 8.1, December 2026, 21 crashes, up to 6 in a row), and a second phone's log shows the same crash (Xiaomi, Android 15, December 2026, 22 in 6 days); no log of the issue's reporter has been seen yet.

- **To recognize it** in a log shared from Fixes, search for `Fatal signal`: signal 11, `fault addr 0x0`, `pc 0`, on a thread like `ScionFrontendApi`, `Measurement Worker`, `firebase-installations` or `ProcessStablePhenotypeFlag` (logcat cuts the names short). When a log shows it on another phone, add its Android version here.
- **Cause**: a race in LSPlant, the library under Aliucord's hooks (Aliuhook 1.1.4 ships 6.4-aliucord.4). At startup LSPlant puts its own functions in front of some of Android's runtime (`Class::SetStatus`, `ClassLinker::FixupStaticTrampolines`, `ShouldUseInterpreterEntrypoint`), and only then saves the pointers to the original ones. A thread that loads a class in between calls a null pointer. That's nearly always one of Google's background threads, which start at the same moment.
- **No plugin can fix it**, Fixes included: it happens before plugins load, and the library is in the APK. LSPlant fixed it on October 5, 2026 ([e63893a](https://github.com/LSPosed/LSPlant/commit/e63893a481da37a7a51ce0583f13b9d2bedd22df), "Wait for initialization before running internal hooks"). Aliucord's fork didn't have that yet on December 29, 2026, so an Aliucord made with the Manager still has the crash.
- **Send users with this crash to the user's [Aliucord patcher](https://yutaplug.github.io/Aliucord/patcher/)** (beta), which makes an APK with an experimental fix: its "Startup crash fix" option, on by default, puts in an LSPlant with that change and b5156e4 ported to it. Fixes' settings have a card that does (`StartupCrashTip`), shown until it's dismissed, also in an Aliucord that has the fix (the user wants that). The sources and build script are in the website repo's `patcher/startup-fix/`. It's made for Aliuhook 1.1.4 only: with any other version the patcher leaves it out by itself, until it's built again for that one or Aliucord has the fix.
- The first user who reported back on the patcher's fix had no more crashes over several restarts (December 30, 2026). When a log shows this crash on an Aliucord from the patcher with the option on, the fix doesn't work there: tell the user.
- Why people only noticed the crash from about autumn 2026 isn't known: the race is older. Aliucord's injector was rewritten in August 2026 (#700, injector 2.4.0), but the one before it already loaded LSPlant at the same point (`App.onCreate`), so at most it shifted the timing.
