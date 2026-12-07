@echo off
chcp 65001 >nul
title TikTok Downloader + Public Link (Cloudflare Tunnel)
cd /d "D:\tiktok-downloader"

echo ========================================================
echo   TIKTOK BULK ^& CHANNEL DOWNLOADER (PUBLIC LINK)
echo ========================================================
echo.
echo [1/2] Dang khoi dong server Java + Angular tai http://localhost:8088 ...
start "TikTok-Downloader-Server" cmd /k "cd /d D:\tiktok-downloader && java -Djava.net.preferIPv4Stack=true -jar D:\tiktok-downloader\app\tiktok-downloader.jar --app.base-dir=D:/tiktok-downloader"

echo Dang cho server khoi dong (5 giay)...
timeout /t 5 /nobreak >nul

echo.
echo [2/2] Dang tao link cong khai (HTTPS) de gui cho ban be test...
echo       Hay copy link co dang: https://xxxx.trycloudflare.com
echo       (Giu ca 2 cua so mo trong luc ban be su dung!)
echo ========================================================
echo.
"D:\tiktok-downloader\bin\cloudflared.exe" tunnel --url http://localhost:8088
pause
