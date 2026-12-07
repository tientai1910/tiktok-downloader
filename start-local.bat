@echo off
chcp 65001 >nul
title TikTok Downloader - Local Server (Port 8088)
cd /d "D:\tiktok-downloader"

echo ========================================================
echo   TIKTOK BULK ^& CHANNEL DOWNLOADER (LOCAL)
echo   Giao dien: http://localhost:8088
echo   Thu muc luu video: D:\tiktok-downloader\downloads
echo ========================================================
echo.

start "" "http://localhost:8088"
java -Djava.net.preferIPv4Stack=true -jar "D:\tiktok-downloader\app\tiktok-downloader.jar" --app.base-dir="D:/tiktok-downloader"
pause
