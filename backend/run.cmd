@echo off
setlocal EnableDelayedExpansion
cd /d "%~dp0"

rem Refresh PATH from the user environment (picks up WinGet FFmpeg)
for /f "usebackq delims=" %%P in (`powershell -NoProfile -Command "[Environment]::GetEnvironmentVariable('Path','User')"`) do set "USER_PATH=%%P"
if defined USER_PATH set "PATH=%PATH%;%USER_PATH%"

where ffmpeg >nul 2>&1
if errorlevel 1 (
  echo FFmpeg not found on PATH.
  echo Install: winget install --id Gyan.FFmpeg -e
  echo Then close CMD, open a new one, and run this script again.
  exit /b 1
)

echo Using:
where ffmpeg
where ffprobe
mvnw.cmd spring-boot:run
