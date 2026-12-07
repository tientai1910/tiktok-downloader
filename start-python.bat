@echo off
chcp 65001 >nul
title TikTok Downloader - Python FastAPI Server (Port 8088)
cd /d "D:\tiktok-downloader\backend-python"

where python >nul 2>&1
if errorlevel 1 (
    echo [LOI] May chua cai Python 3.10+!
    echo Hay cai nhanh bang lenh PowerShell:  winget install Python.Python.3.12
    echo Sau do dong cua so va bam lai file nay.
    pause
    exit /b 1
)

if not exist ".venv\Scripts\python.exe" (
    echo [1/2] Dang tao moi truong ao Python (.venv) lan dau...
    python -m venv .venv
    echo [2/2] Dang cai dat thu vien (FastAPI, yt-dlp, httpx, curl-cffi)...
    ".venv\Scripts\pip.exe" install -r requirements.txt
)

echo.
echo ========================================================
echo   TIKTOK DOWNLOADER (PYTHON FASTAPI + ANGULAR)
echo   Giao dien: http://localhost:8088
echo   Thu muc luu video: D:\tiktok-downloader\downloads
echo ========================================================
echo.

start "" "http://localhost:8088"
".venv\Scripts\python.exe" app.py
pause
