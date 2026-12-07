@echo off
chcp 65001 >nul
echo [1/3] Build Angular Frontend...
cd /d "D:\tiktok-downloader\frontend"
call npx ng build --configuration production
if errorlevel 1 exit /b 1

echo [2/3] Copy Frontend vao Spring Boot static...
if exist "D:\tiktok-downloader\backend\src\main\resources\static" rmdir /s /q "D:\tiktok-downloader\backend\src\main\resources\static"
mkdir "D:\tiktok-downloader\backend\src\main\resources\static"
xcopy /e /i /y "D:\tiktok-downloader\frontend\dist\frontend\browser\*" "D:\tiktok-downloader\backend\src\main\resources\static\" >nul

echo [3/3] Build Spring Boot JAR...
cd /d "D:\tiktok-downloader\backend"
call D:\apache-maven-3.9.8\bin\mvn.cmd clean package -DskipTests
if errorlevel 1 exit /b 1

copy /y "D:\tiktok-downloader\backend\target\tiktok-downloader.jar" "D:\tiktok-downloader\app\tiktok-downloader.jar" >nul
echo.
echo === BUILD THANH CONG: D:\tiktok-downloader\app\tiktok-downloader.jar ===
pause
