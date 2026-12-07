# Script tu dong tai bo cong cu loi (yt-dlp, ffmpeg, ffprobe, cloudflared) vao thu muc bin\
$ErrorActionPreference = 'Stop'
$bin = Join-Path $PSScriptRoot "bin"
New-Item -ItemType Directory -Force -Path $bin | Out-Null
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
$wc = New-Object System.Net.WebClient

if (-not (Test-Path "$bin\yt-dlp.exe")) {
    Write-Host "Downloading yt-dlp.exe..."
    $wc.DownloadFile("https://github.com/yt-dlp/yt-dlp/releases/latest/download/yt-dlp.exe", "$bin\yt-dlp.exe")
}
if (-not (Test-Path "$bin\cloudflared.exe")) {
    Write-Host "Downloading cloudflared.exe..."
    $wc.DownloadFile("https://github.com/cloudflare/cloudflared/releases/latest/download/cloudflared-windows-amd64.exe", "$bin\cloudflared.exe")
}
if (-not (Test-Path "$bin\ffmpeg.exe") -or -not (Test-Path "$bin\ffprobe.exe")) {
    Write-Host "Downloading ffmpeg & ffprobe..."
    $ffZip = "$bin\ffmpeg.zip"
    $wc.DownloadFile("https://github.com/BtbN/FFmpeg-Builds/releases/download/latest/ffmpeg-master-latest-win64-gpl.zip", $ffZip)
    $tmp = "$bin\_ff_tmp"
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    [System.IO.Compression.ZipFile]::ExtractToDirectory($ffZip, $tmp)
    Get-ChildItem -Path $tmp -Recurse -Include "ffmpeg.exe","ffprobe.exe" | ForEach-Object {
        Copy-Item $_.FullName -Destination $bin -Force
    }
    Remove-Item -Recurse -Force $tmp, $ffZip
}
Write-Host "Done! All binaries are ready in $bin"
