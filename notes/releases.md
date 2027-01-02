# Changelogs, betas, bumps and releases

Read this before writing a changelog entry, and when the user says "bump", "commit" or "release it", or asks for a beta. When each of these may be done is in `CLAUDE.md` ("Finishing a task", "Git and releases"); this is how.

## Changelog

- The entry is for the next, unreleased version (the one after the plugin's current `version`). Create it at the top of `changelog` if it isn't there yet, and keep it up to date after each change that users will notice.
- It describes what changed since the last released version, as users of that version see it. Something added in this version is described once, as it now works: fixes and changes made to it before release are not separate lines, since users never had the earlier state (1.1.14 listed "Hide gift button keeps the attach button…" as a change, though Hide gift button was new in 1.1.14). Check the earlier entries to see whether a feature was already released.
- Keep lines short: one plain sentence per change, about 150 characters at most, saying what's different for the user. Leave out why it was broken, how it works, how it was before when that's clear anyway, and small details nobody would look for. Add a second short sentence only for something users have to know or do (an option that moved, a new requirement, how to get the old behavior back). Put small changes to the same fix in one line, and the same change to several fixes too.
- For example, not "tapping a spoiler in search, in a channel's pins or in your mentions reveals it, like in chat, instead of jumping to the message. Works for images, videos, files, embeds and text", but "tapping a spoiler in search, pins or your mentions reveals it instead of jumping to the message".
- From 1.2.56 on, Fixes' entries are grouped by the settings' tabs (asked for in the website's suggestion #273). Under the version, each group has a bold heading on a line of its own and then its changes, without blank lines between them: `**Essential:**`, `**Backports:**`, `**Other:**`, `**Layout:**`, `**Logs:**`, and last `**Fixes:**` for changes to the plugin itself (its settings, updater, changelogs). Leave out groups without changes. A change goes under its fix's tab.
- A new fix's line starts with `New, <title>:` (`New in Modern layout, <title>:` in a group of fixes), and when it replaces plugins the line ends with `**(replaces X)**`.
- Write headings exactly like that: the updater's preview (`Changelogs.preview`) and `publish-beta.ps1` tell them from changes by their form.
- Leave older entries as they are, and don't copy the style of those before 1.2.51, which are longer.

## Bump, commit and release

- "Release it" means the whole release: the bump, then the commit and the push. It doesn't include uploading the beta.
- "Bump" means setting `version` to the one the unreleased changelog entry is for (or adding the entry then, if there isn't one) and checking that the entry covers every change since the last release. Only the patch number goes up (`1.0.0` → `1.0.1`), even for new features, unless the user asks for a different version.
- "Bump" and "commit" also always mean bringing the docs up to date first, without being asked. Until then the README and the website's plugin docs stay as they are; `PLAN.md` is changed right away.
  - The website, following its own `CLAUDE.md`.
  - `README.md`: keep it short. It only has a few examples per Fixes tab and links to the website, which has the full list, so don't list every fix or upcoming work there. Change it only when a plugin is added, removed or does something else now, or when an example no longer fits.
  - `PLAN.md`: check that no finished items are left. It only has a "To build" section, so don't list bugs to investigate or things waiting for a test or an answer there.
- Before a bump, check every plugin the release replaces against the folders in `plugins/` (see "Rewriting code, and replacing standalone plugins" in `CLAUDE.md`).
- A release is exactly one commit: everything since the last release (code, version, changelog, README, `PLAN.md`, `CLAUDE.md` and `notes/` changes, deleted plugin folders) goes in the same commit as the bump, with the message `<Plugin> <version>: <summary>`. Don't commit finished changes separately.
- After a bump, the zip's `manifest.json` should show the new version.

```powershell
git add <files>
git commit -m "<Plugin> <version>: <summary>"
git push origin main
```

## Fixes beta

- Only when the user says so, after a full build, with the changelog in `build.gradle.kts` up to date before that build. It can have changes that aren't committed or pushed yet.
- Always upload with `publish-beta.ps1`, never with `gh` alone: it also copies the unreleased changelog entries from the zip into the release's notes, which is where the website's Suggestions section gets them and the upload date from. So the website needs no change.
- It's one fixed pre-release, `fixes-beta`, whose zip is replaced: never make a new release or tag per beta, never mark it as the latest release, and keep the file name `Fixes.zip`. Don't upload a build that failed or that's known to be broken or half done.
- Don't raise `version` for a beta: it keeps the released number, so Fixes' updater offers the next release to people on the beta.
- The website shows the beta while its notes list unreleased changes. So after a bump, a beta with changes that are now released stays on the website until the next upload: if there is one, say so in the final reply, and leave the upload to the user.
- After an upload, say in the final reply that the beta was updated, or that it failed.

## Website suggestions

When a suggestion from the website that the user picked is finished (the full build worked, with nothing it asks for left out; the website's `CLAUDE.md` says "built and installed", but when WSA can't be reached, the build is enough):

- Reply to it without being asked, following the website's `CLAUDE.md`, mark it as done right away, and tell the user what was posted.
- Don't ask the sender to try it or say if it works, and don't wait for an answer: not everyone checks the page often, and the TBD ones pile up.
- Mention the version of the unreleased changelog entry ("it'll be in 1.2.36 when it's out"), and the beta only if the one that's up already has the change ("it's in the beta now and in 1.2.36 when it's out"). After the bump, it's just the version. Don't upload a beta just to reply, and don't add where the download is.

## CI

- `.github/workflows/build.yml`: runs `./gradlew make` on PRs and non-`main` pushes, uploads zips as artifacts.
- `.github/workflows/deploy.yml`: on push to `main`, runs `./gradlew make :generateUpdaterJson` and commits all plugin zips plus `updater.json` to the `builds` branch, which is what Aliucord's updater reads (through jsDelivr; the workflow purges the jsDelivr cache for changed files). Merging to `main` publishes. Fixes' GitHub updater (which replaces Aliucord's) reads the same `updater.json` straight from GitHub at the branch's latest commit instead, and shows each update's release date from the last commit that changed its zip on `builds` (zips only change when the plugin does).
- Both updaters only compare version numbers, so a change reaches users only with a version bump; a rebuilt zip with the same version is never offered (and a zip installed by hand is never replaced by an older or equal version from GitHub).
- Both workflows ignore `CLAUDE.md`, `PLAN.md` and `notes/` (`paths-ignore`): a push that only changes those runs neither, while a push that changes them with other files still builds and deploys.
