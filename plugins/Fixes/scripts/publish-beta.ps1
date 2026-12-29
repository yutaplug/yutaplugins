# Replaces the public Fixes beta (the fixes-beta pre-release the website links to) with the last built zip, and
# writes the changes that aren't released yet in its notes. The website shows those notes as the beta's changelog
# (assets/js/fixes-beta.js in the Aliucord repo reads the "## <version>" line and the "* " lines under it).
# Once a version is bumped there are none, and the website hides the beta until a build has unreleased changes again.
# The changes come from the zip's own manifest.json, so they always match the build. -DryRun only prints the notes.
param([switch]$DryRun)
$ErrorActionPreference = 'Stop'

$repo = 'yutaplug/yutaplugins'
$zipPath = Join-Path $PSScriptRoot '..\build\outputs\Fixes.zip'
$zipPath = (Resolve-Path $zipPath).Path

Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [IO.Compression.ZipFile]::OpenRead($zipPath)
try {
    $reader = New-Object IO.StreamReader($zip.GetEntry('manifest.json').Open(), [Text.Encoding]::UTF8)
    $manifest = $reader.ReadToEnd() | ConvertFrom-Json
} finally { $zip.Dispose() }

# The changelog entries above the manifest's version (the released one until a bump).
$changes = New-Object System.Collections.ArrayList
foreach ($line in ($manifest.changelog -split "\r?\n")) {
    $line = $line.Trim()
    if ($line -match '^#\s*v?(\d+(\.\d+)+)') {
        if ([version]$Matches[1] -le [version]$manifest.version) { break }
        [void]$changes.Add("## $($Matches[1])")
    } elseif ($line) {
        # The website shows changes as plain text, so theirs lose the bold marks. It skips the headings ("**Backports:**").
        if ($line.StartsWith('* ')) { $line = $line.Replace('**', '') }
        # An invisible character after @, so GitHub doesn't notify whoever has that name. The website removes it.
        [void]$changes.Add($line.Replace('@', '@' + [char]0x2060))
    }
}

$notes = "The newest build of Fixes, with changes that aren't released yet. The zip is replaced with every new build. " +
    "Changes are tested when possible, but you can still run into bugs, like ones that only happen on some devices. " +
    "How to install it and go back: https://yutaplug.github.io/Aliucord/#suggestions"
if ($changes.Count) { $notes += "`n`n" + ($changes -join "`n") }
else { $notes = "There are no unreleased changes right now: this is the same as Fixes $($manifest.version)." }
if ($DryRun) { $notes; return }

$notesFile = [IO.Path]::GetTempFileName()
try {
    [IO.File]::WriteAllText($notesFile, $notes, (New-Object Text.UTF8Encoding $false))
    gh release upload fixes-beta $zipPath --clobber --repo $repo
    if ($LASTEXITCODE) { throw "Couldn't upload the beta zip" }
    gh release edit fixes-beta --notes-file $notesFile --repo $repo
    if ($LASTEXITCODE) { throw "The zip was uploaded, but its notes couldn't be updated" }
} finally { Remove-Item $notesFile }
