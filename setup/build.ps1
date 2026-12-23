# Makes Setup.exe in the repo root, with the C# compiler that comes with Windows (it only knows C# 5).
# Run with: powershell -ExecutionPolicy Bypass -File .\setup\build.ps1

$csc = "$env:WINDIR\Microsoft.NET\Framework64\v4.0.30319\csc.exe"
$out = Join-Path (Split-Path $PSScriptRoot) "Setup.exe"
& $csc /nologo /target:winexe /optimize+ /warn:4 "/out:$out" "/win32manifest:$PSScriptRoot\app.manifest" `
    /r:System.dll /r:System.Core.dll /r:System.Xml.dll /r:System.Drawing.dll /r:System.Windows.Forms.dll `
    /r:System.IO.Compression.dll /r:System.IO.Compression.FileSystem.dll `
    "$PSScriptRoot\Steps.cs" "$PSScriptRoot\References.cs" "$PSScriptRoot\SetupWindow.cs"
if ($LASTEXITCODE -ne 0) { exit 1 }
Write-Host "Made $out ($([math]::Round((Get-Item $out).Length / 1KB)) KB)"
