# Lays frames of a video out as one picture, each with its time, for AI agents that can't play videos.
# Uses Windows' own media tools, so nothing has to be installed. Needs Windows PowerShell 5.1 (powershell, not pwsh).
param(
    [Parameter(Mandatory)][string]$Video,
    [Parameter(Mandatory)][string]$Out,
    [double]$From = 0,
    # The end of the video when left out.
    [double]$To = -1,
    [int]$Count = 40,
    [int]$Columns = 4,
    # Of each frame, in pixels.
    [int]$Width = 380,
    # The part of each frame to show, from 0 (top) to 1 (bottom).
    [double]$Top = 0,
    [double]$Bottom = 1
)
$ErrorActionPreference = 'Stop'
$Video = (Resolve-Path -LiteralPath $Video).Path
$Out = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($Out)
Add-Type -AssemblyName System.Runtime.WindowsRuntime, System.Drawing
$null = [Windows.Storage.StorageFile, Windows.Storage, ContentType = WindowsRuntime]
$null = [Windows.Media.Editing.MediaClip, Windows.Media, ContentType = WindowsRuntime]
$null = [Windows.Media.Editing.MediaComposition, Windows.Media, ContentType = WindowsRuntime]
$null = [Windows.Graphics.Imaging.ImageStream, Windows.Graphics, ContentType = WindowsRuntime]

$asTask = [System.WindowsRuntimeSystemExtensions].GetMethods() | Where-Object {
    $_.Name -eq 'AsTask' -and $_.GetParameters().Count -eq 1 -and $_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation`1'
} | Select-Object -First 1
function Wait-Operation($Operation, $Type) {
    $task = $asTask.MakeGenericMethod($Type).Invoke($null, @($Operation))
    $task.Wait()
    $task.Result
}

$file = Wait-Operation ([Windows.Storage.StorageFile]::GetFileFromPathAsync($Video)) ([Windows.Storage.StorageFile])
$clip = Wait-Operation ([Windows.Media.Editing.MediaClip]::CreateFromFileAsync($file)) ([Windows.Media.Editing.MediaClip])
$info = $clip.GetVideoEncodingProperties()
$length = $clip.OriginalDuration.TotalSeconds
"$($info.Width)x$($info.Height), $([Math]::Round($length, 2)) s"
if ($To -lt 0 -or $To -gt $length) { $To = $length }
# The very end has no frame.
$To = [Math]::Max($From, [Math]::Min($To, $length - 0.05))

$composition = New-Object Windows.Media.Editing.MediaComposition
# PowerShell can't call Add on this list directly.
$null = [Collections.Generic.ICollection[Windows.Media.Editing.MediaClip]].GetMethod('Add').Invoke($composition.Clips, @($clip))
$font = New-Object Drawing.Font 'Arial', 10
$sheet = $null
for ($i = 0; $i -lt $Count; $i++) {
    $time = $From + ($To - $From) * $i / [Math]::Max(1, $Count - 1)
    try {
        $stream = Wait-Operation ($composition.GetThumbnailAsync([TimeSpan]::FromSeconds($time), [int]$info.Width, [int]$info.Height,
                [Windows.Media.Editing.VideoFramePrecision]::NearestFrame)) ([Windows.Graphics.Imaging.ImageStream])
    } catch {
        # Some recordings say they are longer than their picture is.
        if (!$sheet) { throw }
        "No frame at $([Math]::Round($time, 3)) s, so it ends before that"
        break
    }
    $frame = [Drawing.Image]::FromStream([System.IO.WindowsRuntimeStreamExtensions]::AsStreamForRead($stream))
    $part = $frame.Height * ($Bottom - $Top)
    $height = [int]($Width * $part / $frame.Width)
    if (!$sheet) {
        $sheet = New-Object Drawing.Bitmap ($Columns * ($Width + 4)), ([int][Math]::Ceiling($Count / $Columns) * ($height + 18))
        $canvas = [Drawing.Graphics]::FromImage($sheet)
        $canvas.Clear([Drawing.Color]::DarkSlateBlue)
        $canvas.InterpolationMode = 'HighQualityBicubic'
    }
    $x = ($i % $Columns) * ($Width + 4)
    $y = [int][Math]::Floor($i / $Columns) * ($height + 18)
    $canvas.DrawString($time.ToString('0.000'), $font, [Drawing.Brushes]::White, $x, $y)
    $place = New-Object Drawing.Rectangle $x, ($y + 16), $Width, $height
    $canvas.DrawImage($frame, $place, 0, [single]($frame.Height * $Top), [single]$frame.Width, [single]$part, [Drawing.GraphicsUnit]::Pixel)
    $frame.Dispose()
}
$sheet.Save($Out, [Drawing.Imaging.ImageFormat]::Png)
"Saved $Out"
