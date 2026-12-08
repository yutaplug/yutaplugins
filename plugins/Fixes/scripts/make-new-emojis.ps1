# Builds Fixes' new_emojis.json (Discord 126.21's emojis.json format) from Unicode's emoji-test.txt:
# every fully-qualified emoji from Emoji 13.1 to 17.0 that 126.21 doesn't have, with single-tone skin variants as
# diversity children.
# Each one is placed next to its relatives: after the emoji before it in Unicode's order that Discord's list
# ($DiscordFile, 126.21's assets/data/emojis.json) or an earlier new one has, in that emoji's category, so hearts land
# with Discord's hearts in symbols and instruments with its instruments in activity. $PlacesFile maps each new emoji
# to the emoji it goes after.
# Tones added later to emojis 126.21 already has go to $TonesFile: one entry per such emoji (its surrogates and
# its new children), which Fixes attaches to Discord's own entry.
param([string]$TestFile, [string]$DiscordFile, [string]$OutFile, [string]$PlacesFile, [string]$TonesFile)

$categories = @{
    'Smileys & Emotion' = 'people'; 'People & Body' = 'people'; 'Animals & Nature' = 'nature'
    'Food & Drink' = 'food'; 'Travel & Places' = 'travel'; 'Activities' = 'activity'
    'Objects' = 'objects'; 'Symbols' = 'symbols'; 'Flags' = 'flags'
}
$toneNames = @('light_skin_tone', 'medium_light_skin_tone', 'medium_skin_tone', 'medium_dark_skin_tone', 'dark_skin_tone')
$order = @('people', 'nature', 'food', 'activity', 'travel', 'objects', 'symbols', 'flags')

# Where Unicode's neighbor would put an emoji somewhere odd for Discord's categories: key -> the key it goes after.
$placeAfter = @{
    '1fab7' = '1f338'           # lotus: with the flowers (🌸), not with 💮 in symbols
    '1fad9' = '1f9c2'           # jar: in food (after 🧂), not with 🔪 in objects
    '1f9d1_200d_1fa70' = '1f57a' # ballet dancer: with the dancers (🕺), not inside the running people
}

# An emoji's code points from a string, and its key: hex code points joined with _, without FE0F.
function Get-CodePoints([string]$text) {
    $cps = New-Object System.Collections.ArrayList
    for ($i = 0; $i -lt $text.Length; $i++) {
        [void]$cps.Add([char]::ConvertToUtf32($text, $i))
        if ([char]::IsHighSurrogate($text[$i])) { $i++ }
    }
    return , @($cps)
}

function Get-Key([int[]]$cps) {
    return (($cps | Where-Object { $_ -ne 0xFE0F }) | ForEach-Object { '{0:x}' -f $_ }) -join '_'
}

function Get-Name([string]$cldr, [int[]]$cps) {
    $allFlags = $true
    foreach ($cp in $cps) { if ($cp -lt 0x1F1E6 -or $cp -gt 0x1F1FF) { $allFlags = $false } }
    if ($allFlags -and $cps.Count -eq 2) {
        return 'flag_' + ([string][char](0x61 + $cps[0] - 0x1F1E6)) + ([string][char](0x61 + $cps[1] - 0x1F1E6))
    }
    $n = $cldr.ToLowerInvariant() -replace '&', 'and' -replace '[^a-z0-9]+', '_'
    return $n.Trim('_')
}

function ConvertTo-JsonText([int[]]$cps) {
    $sb = New-Object System.Text.StringBuilder
    foreach ($cp in $cps) {
        foreach ($ch in [char[]][char]::ConvertFromUtf32($cp)) { [void]$sb.AppendFormat('\u{0:x4}', [int]$ch) }
    }
    return $sb.ToString()
}

$group = $null
$bases = [ordered]@{}      # key -> new base entry
$oldBases = @{}            # key -> base entry 126.21 already has
$oldToned = @{}            # keys of old bases that already had tones in 126.21
$children = @{}            # key -> list of (tone, entry), new ones only
$sequence = New-Object System.Collections.ArrayList # every toneless key, in Unicode's order
$position = @{}            # key -> its index in $sequence
foreach ($line in [IO.File]::ReadAllLines($TestFile)) {
    if ($line -match '^# group: (.+)$') { $group = $Matches[1]; continue }
    if ($line -notmatch '^([0-9A-F ]+?)\s*;\s*fully-qualified\s*#\s*\S+\s+E(\d+\.\d+)\s+(.+)$') { continue }
    $version = [double]$Matches[2]
    if ($version -gt 17.0) { continue }
    $category = $categories[$group]
    if (-not $category) { continue }
    $cps = @($Matches[1].Trim() -split ' ' | ForEach-Object { [Convert]::ToInt32($_, 16) })
    $tones = @($cps | Where-Object { $_ -ge 0x1F3FB -and $_ -le 0x1F3FF } | Select-Object -Unique)
    $key = (($cps | Where-Object { ($_ -lt 0x1F3FB -or $_ -gt 0x1F3FF) -and $_ -ne 0xFE0F }) | ForEach-Object { '{0:x}' -f $_ }) -join '_'
    $entry = @{ cps = $cps; version = $version; cldr = $Matches[3]; category = $category }
    if ($tones.Count -eq 0 -and -not $position.ContainsKey($key)) { $position[$key] = $sequence.Add($key) }
    if ($version -le 13.0) {
        if ($tones.Count -eq 0) { if (-not $oldBases.ContainsKey($key)) { $oldBases[$key] = $entry } }
        else { $oldToned[$key] = $true }
        continue
    }
    if ($tones.Count -eq 0) {
        if (-not $bases.Contains($key)) { $bases[$key] = $entry }
    } elseif ($tones.Count -eq 1) {
        if (-not $children.ContainsKey($key)) { $children[$key] = New-Object System.Collections.ArrayList }
        [void]$children[$key].Add(@{ tone = $tones[0] - 0x1F3FB; entry = $entry })
    }
}

# Discord's own list: each key's category, each category's keys in order, and each key's surrogates as JSON text.
$discord = [IO.File]::ReadAllText($DiscordFile, [Text.Encoding]::UTF8) | ConvertFrom-Json
$discordCategory = @{}
$discordKeys = @{}
$jsonText = @{}
foreach ($c in $order) {
    $keys = New-Object System.Collections.ArrayList
    foreach ($e in $discord.$c) {
        $cps = Get-CodePoints $e.surrogates
        $k = Get-Key $cps
        $discordCategory[$k] = $c
        $jsonText[$k] = ConvertTo-JsonText $cps
        [void]$keys.Add($k)
    }
    $discordKeys[$c] = $keys
}

$byCategory = @{}
foreach ($c in $order) { $byCategory[$c] = New-Object System.Collections.ArrayList }
$placedCategory = @{}
$places = New-Object System.Collections.ArrayList
$count = 0
foreach ($key in $bases.Keys) {
    if ($discordCategory.ContainsKey($key)) { continue } # 126.21 already has it (some of Emoji 13.1)
    $b = $bases[$key]

    $anchor = $placeAfter[$key]
    if (-not $anchor) {
        for ($i = $position[$key] - 1; $i -ge 0; $i--) {
            $k = $sequence[$i]
            if ($discordCategory.ContainsKey($k) -or $placedCategory.ContainsKey($k)) { $anchor = $k; break }
        }
        # A variant of an emoji (🚶‍➡️ of 🚶) goes after all of Discord's variants of it, which it orders differently.
        $first = ($key -split '_')[0]
        if ($discordCategory.ContainsKey($anchor) -and ($anchor -split '_')[0] -eq $first) {
            $list = $discordKeys[$discordCategory[$anchor]]
            $j = $list.IndexOf($anchor)
            while ($j + 1 -lt $list.Count -and ($list[$j + 1] -split '_')[0] -eq $first) { $j++ }
            $anchor = $list[$j]
        }
    }
    $category = if ($discordCategory.ContainsKey($anchor)) { $discordCategory[$anchor] } else { $placedCategory[$anchor] }
    if (-not $category) { throw "No place for $key" }
    $placedCategory[$key] = $category
    $jsonText[$key] = ConvertTo-JsonText $b.cps
    [void]$places.Add('"' + $jsonText[$key] + '":"' + $jsonText[$anchor] + '"')

    $name = Get-Name $b.cldr $b.cps
    $json = '{"names":["' + $name + '"],"surrogates":"' + (ConvertTo-JsonText $b.cps) + '","unicodeVersion":' + $b.version
    $kids = $children[$key]
    if ($kids) {
        $parts = foreach ($k in ($kids | Sort-Object { $_.tone })) {
            $t = $k.tone
            '{"names":["' + $name + '_tone' + ($t + 1) + '","' + $name + '_' + $toneNames[$t] + '"],"surrogates":"' +
                (ConvertTo-JsonText $k.entry.cps) + '","unicodeVersion":' + $k.entry.version + ',"hasDiversityParent":true}'
        }
        $json += ',"hasDiversity":true,"diversityChildren":[' + ($parts -join ',') + ']'
        $count += $kids.Count
    }
    $json += '}'
    [void]$byCategory[$category].Add($json)
    $count++
}

$out = '{' + (($order | Where-Object { $byCategory[$_].Count -gt 0 } | ForEach-Object { '"' + $_ + '":[' + ($byCategory[$_] -join ',') + ']' }) -join ',') + '}'
[IO.File]::WriteAllText($OutFile, $out, (New-Object System.Text.UTF8Encoding $false))
"Wrote $count emojis ($($places.Count) bases) to $OutFile"
foreach ($c in $order) { "  ${c}: $($byCategory[$c].Count)" }
[IO.File]::WriteAllText($PlacesFile, '{' + ($places -join ',') + '}', (New-Object System.Text.UTF8Encoding $false))
"Wrote $($places.Count) places to $PlacesFile"

# New tones of old emojis that had none: entries keyed by the old emoji's surrogates; names come from Discord's entry.
$toned = New-Object System.Collections.ArrayList
foreach ($key in $children.Keys) {
    if ($bases.Contains($key) -or -not $oldBases.ContainsKey($key) -or $oldToned.ContainsKey($key)) { continue }
    $b = $oldBases[$key]
    $parts = foreach ($k in ($children[$key] | Sort-Object { $_.tone })) {
        '{"names":["tone' + ($k.tone + 1) + '"],"surrogates":"' + (ConvertTo-JsonText $k.entry.cps) + '","unicodeVersion":' +
            $k.entry.version + ',"hasDiversityParent":true}'
    }
    [void]$toned.Add('{"names":["' + (Get-Name $b.cldr $b.cps) + '"],"surrogates":"' + (ConvertTo-JsonText $b.cps) +
        '","hasDiversity":true,"diversityChildren":[' + ($parts -join ',') + ']}')
}
[IO.File]::WriteAllText($TonesFile, '{"people":[' + ($toned -join ',') + ']}', (New-Object System.Text.UTF8Encoding $false))
"Wrote new tones for $($toned.Count) existing emojis to $TonesFile"
