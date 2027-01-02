# Researching newer Discord for a backport

Read this before backporting a feature of newer Discord. Draw it with 126.21's own layouts (see `CLAUDE.md`).

## Where to look, in this order

1. **The API** (endpoints, request and response fields, enums and IDs, gateway opcodes and events): docs.discord.food (https://docs.discord.food/llms.txt), never guesses. For what it doesn't cover, fetch only the single file that answers it:
   - the docs' own source page (raw from the `discord-userdoccers/discord-userdoccers` GitHub repo, `pages/`; asset and CDN paths are in its reference page),
   - `discord-userdoccers/discord-protos` (settings protobuf field numbers),
   - Discord's official API docs (`discord/discord-api-docs`, for the public bot API).
2. **Looks** (colors, sizes, spacing, icons): 126.21's own resources, not the web client's CSS.
3. **What 126.21 has no equivalent of** (a new icon, font, animation or image): the current Discord Android APK instead of the web client. It's a phone client like 126.21, so its assets fit better.
4. **What none of these has**: Discord's live web app. Grep its bundles for the few terms that answer the question, never read them whole.

Never ask the user for values (DevTools, computed styles, file URLs to copy): they won't provide them. Ask for a screenshot only for layout or behavior. Don't drive the user's browser (for example Claude in Chrome) for this unless they ask.

## The current Android APK

It's in the Documents folder (see "References" in `CLAUDE.md`), and is only unpacked when it's needed, into the scratchpad. Ask the user for a newer one only if it's missing or too old for what's needed.

An `.apkm` is a zip of APKs: `base.apk` has the resources, fonts (`assets/fonts`) and animations, and `split_config.<density>.apk` the images, in `res/drawable-<density>-v4`. Search by name, e.g. `appsicon`; newer icons are `design_components_icon_native_redesign_generated_images_<name>icon.png`, and most ship only at xhdpi and xxhdpi. Which densities it has depends on the download.

Its code is compiled Hermes JavaScript (`index.android.bundle`), so use the APK for assets only, and read its logic (search the bundle's strings) only when the user gives permission for it.

```powershell
# Windows' own tar reads zips (Git Bash's doesn't, and there's no unzip)
$tar = "$env:WINDIR\System32\tar.exe"
$work = "<scratchpad>\discord-apk"
$apk = Get-ChildItem C:\Users\Administrator\Documents\* -Include *discord*.apkm, *discord*.apk | Sort-Object LastWriteTime | Select-Object -Last 1
New-Item -ItemType Directory -Force $work | Out-Null
& $tar -xf $apk.FullName -C $work base.apk 'split_config.*dpi.apk'
# Then find a file in one of those and take out only that
& $tar -tf "$work\split_config.xxhdpi.apk" | Select-String appsicon
& $tar -xf "$work\split_config.xxhdpi.apk" -C $work 'res/drawable-xxhdpi-v4/*appsicon*'
```

## The web app

Download the bundles into the scratchpad, then grep.

- `https://discord.com/app` names the first CSS and JS files (`/assets/...`).
- The big `web.<hash>.js` holds the maps of the lazily loaded rest: CSS as `({<id>:"<hash>",...})[e]+".css"` (files `<id>.<hash>.css`) and JS as `({<id>:"<hash>",...})[e]+".js"` (files `<hash>.js`, no id), each with special cases besides (`if(<id>===e)return""+e+".<hash>.js"`, files `<id>.<hash>.js`, and the same for `.css`).
- A module can be in any of them, so fetch them all (a few hundred MB; `xargs -P 32` with curl).
- Strings are keyed by hash in the locale chunks (`"ToyvLk":["Forwarded"]`): find the key, then where it's used (`.ToyvLk`). That shows the text variant (`variant:"body-sm/semibold"`; sizes and weights are in the `{name:"body-sm/semibold",...,size:14,...}` table in `web.<hash>.js`) and the class module (`n(352106)`, defined as `352106(n){n.exports={TK:"headerText_4dy_KE",...}}`), whose rules are in the CSS (`.headerText_4dy_KE{font-style:italic}`).
