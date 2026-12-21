# Building, installing and troubleshooting

The everyday commands are in `AGENTS.md`. Read this when a build, install or push fails, on a new machine, or when changing the build itself.

## Building

Always start a PowerShell command that builds, installs or publishes with `Set-Location C:\Users\Administrator\Documents\yutaplugins;`. The commands below use paths relative to the repo root (`.\gradlew.bat`, `plugins\<Name>\build\outputs\...`, `.\plugins\Fixes\scripts\...`), and the shell isn't always there: a `cd` into a subfolder in an earlier Bash command carries over to later commands. Once, the build failed with "`.\gradlew.bat` is not recognized" and adb with "cannot stat", because the shell was still in `plugins\Fixes`. When a build reports an error, read it before running the build again.

Build with JDK 21 (Temurin, found through the user's `JAVA_HOME`). The Android SDK location comes from the gitignored `local.properties` (`sdk.dir`). This is a Windows/PowerShell environment.

Builds run at low priority (`org.gradle.priority=low` in `gradle.properties`), so the PC stays usable while one runs: the Gradle daemon and everything it starts (the Kotlin daemon, R8) get Windows' "BelowNormal" priority, and builds take about as long as before. Keep that line. If the user still notices lag, also limit the cores with `--max-workers=<n>` on the command line, not with `org.gradle.workers.max` in `gradle.properties`, which GitHub's smaller build machines use too.

If Gradle fails at once with `java.io.IOException: Unable to establish loopback connection` (caused by `SocketException: Invalid argument: connect` in `UnixDomainSockets`), Java can't use its local sockets in the temp folder (seen December 2026, in builds run by an AI agent in the Claude desktop app). It has nothing to do with the code. Point Java at a folder in the repo's gitignored `build` directory, in the same PowerShell command as the build, and for `.\gradlew.bat --stop` too. Set it only for that command, not as a permanent environment variable:

```powershell
New-Item -ItemType Directory -Force build\sock | Out-Null
$env:JAVA_TOOL_OPTIONS = "-Djdk.net.unixdomain.tmpdir=$PWD\build\sock"
```

## New machine

On a new machine, `setup.ps1` (repo root, gitignored so it only exists locally; run with `powershell -ExecutionPolicy Bypass -File .\setup.ps1`) downloads the Android command-line tools, installs the SDK packages and adb, sets `ANDROID_HOME`, writes `local.properties`, adds the Gradle init script that works around `maven.aliucord.com` answering missing files with 502 (which otherwise fails every build), and connects adb to WSA. It only needs Temurin JDK 21 installed first.

## The rest

Don't write repo files from PowerShell 5.1 with `Set-Content`/`Out-File -Encoding utf8`: it adds a UTF-8 byte-order mark at the start of the file. Use the Edit/Write tools, or bash.

WSA's WebView can get into a state where every `WebView` crashes Aliucord: a native SIGSEGV in ART's `Class::SetStatus` while `WebViewFactory.getProviderClass` loads the provider, before any plugin code runs (seen December 2026, `com.google.android.webview` 159; Discord's captcha screen and Fixes' Activities both crashed). Restarting WSA fixed it. When logcat shows that crash, ask the user to restart WSA instead of looking for a cause in the code.

adb comes from the SDK's `platform-tools`. If `adb connect` fails, WSA isn't running or its Developer mode is off: skip the install (see Rules in `AGENTS.md`), and don't try other ports or devices. To check the install, `& $adb -s 127.0.0.1:58526 shell ls -l /storage/emulated/0/Aliucord/plugins/` should list the zip with the new timestamp.

Use `git` (`C:\Program Files\Git\cmd\git.exe`, on `PATH`) for commits and pushes, and the GitHub CLI (`C:\Program Files\GitHub CLI\gh.exe`, on `PATH`, signed in as `yutaplug`) for what `git` can't do on GitHub. `origin` is `https://github.com/yutaplug/yutaplugins.git`, and pushes authenticate through Git Credential Manager (`credential.helper=manager`). If a push fails with `could not read Username ... terminal prompts disabled`, the login isn't saved yet: ask the user to run `! git push` once to sign in, don't work around it. The commit author is set globally (`C:\Users\Administrator\.gitconfig`) to `yutaplug <213663917+yutaplug@users.noreply.github.com>`; if a commit fails with "Author identity unknown", set it again with `git config --global user.name` / `user.email`, don't commit under another identity:

```powershell
git add <files>
git commit -m "<Plugin> <version>: <summary>"
git push origin main
```

Other tasks (shown as `./gradlew`; use `.\gradlew.bat` on Windows):

```sh
./gradlew make                          # build every plugin -> plugins/<Name>/build/outputs/<Name>.zip
./gradlew :plugins:<Name>:make          # build a single plugin
./gradlew ktlintCheck                   # lint (configured with ignoreFailures=true, so it never fails the build)
./gradlew ktlintFormat                  # auto-fix lint
./gradlew :plugins:Fixes:testDebugUnitTest                                 # only plugin with unit tests (JUnit 4)
./gradlew :plugins:Fixes:testDebugUnitTest --tests "*AccountAlertsTest*"
```

Logcat, only when the user asks for it (`$adb` as in `AGENTS.md`):

```powershell
# Only when the user asks for logcat: dump WSA's recent log (read-only) and search it
& $adb -s 127.0.0.1:58526 logcat -d -v time -t 5000 > "$env:TEMP\wsa-logcat.txt"
# then Grep that file for the plugin's name, "Aliucord", "Exception", "AndroidRuntime", "F/art"
```

## Build architecture

- `settings.gradle.kts` auto-includes every `plugins/<Name>/` directory that contains a `build.gradle.kts` or a Groovy `build.gradle` (no plugin uses Groovy now). Adding a plugin means creating that directory; no registration needed.
- `plugins/build.gradle.kts` holds all shared config, applied via `subprojects {}`: Android library + Aliucord gradle plugin + Kotlin + ktlint, compileSdk 36 / minSdk 21, Java/JVM 21, author/GitHub metadata, and `compileOnly` deps on `discord`, `aliucord`, and `kotlin-stdlib` 1.5.21 (the stdlib bundled in the Discord app — don't use newer stdlib APIs at runtime). Versions are in `gradle/libs.versions.toml`.
- Aliucord's Gradle plugin writes `manifest.json` in the `package` task's `doFirst` without declaring the version, description or changelog as inputs, so a version-only bump used to leave an "up-to-date" zip with the old manifest. `plugins/build.gradle.kts` declares them as `package` inputs to fix this; keep that block. After a bump, the zip's `manifest.json` should show the new version.
- Per-plugin `build.gradle.kts` is small: `version`, `description`, an `aliucord { changelog.set(...) }` block, and optionally `android { namespace = ... }`. Changelog entries go at the top; the entry for the next version is kept up to date as changes are made, before the version is bumped (see Rules).
- The root `build.gradle.kts` still declares the Shadow plugin (`apply false`), but no plugin currently uses it.
- `Fixes` is the only plugin that bundles libraries: Google's small Brotli decoder (`org.brotli:dec`, for `profilestyles/Woff2.kt`) and BouncyCastle `bcmls` (MLS, for the voice fix's DAVE encryption; the fix replaced the standalone `DaveVoice` plugin). Its `build.gradle.kts` shrinks the plugin classes plus BouncyCastle with R8 (`bundle-rules.pro`, shrink only, every plugin class kept) and points `compileDex` at the result. R8 only gets the Kotlin stdlib as library jar (Discord's and Aliucord's jars overlap, which R8 refuses), so its "Missing class" and "error occurred when parsing kotlin metadata" warnings are expected and harmless. bcmls' `LifeTime` uses `java.time` (Android 8+), so BouncyCastle's copy is excluded and Fixes ships a Kotlin replacement under `src/main/kotlin/org/bouncycastle/mls/TreeKEM/`. bcmls hands out one shared `MlsCipherSuite` per suite whose KDF (one SHA-256/HMAC) and AEAD keep state, so it is not thread safe: every use (frame key derivation on the media threads, MLS messages on each voice connection's gateway thread) must go through `KeyRatchet.withSuite`, or they corrupt each other (wrong keys, or `ArrayIndexOutOfBoundsException: length=16; index=16` from SHA-256).
