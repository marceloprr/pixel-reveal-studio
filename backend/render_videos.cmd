@echo off
setlocal EnableExtensions
cd /d "%~dp0"

REM Batch-render videos from a manifest. No UI, no server, no env vars required.
REM   render_videos.cmd -jsonfile elephant-english-levels_20261211.json

if "%~1"=="" (
  echo Usage: render_videos.cmd -jsonfile ^<manifest.json^>
  echo Example: render_videos.cmd -jsonfile elephant-english-levels_20261211.json
  exit /b 2
)

REM Pick up WinGet FFmpeg on PATH without the user setting variables.
for /f "usebackq delims=" %%P in (`powershell -NoProfile -Command "[Environment]::GetEnvironmentVariable('Path','User')"`) do set "USER_PATH=%%P"
if defined USER_PATH set "PATH=%PATH%;%USER_PATH%"

if not defined FFMPEG_PATH (
  where ffmpeg >nul 2>&1 && set "FFMPEG_PATH=ffmpeg"
)
if not defined FFMPEG_PATH (
  for /f "usebackq delims=" %%F in (`powershell -NoProfile -Command "$d=Join-Path $env:LOCALAPPDATA 'Microsoft\WinGet\Packages'; Get-ChildItem -Path $d -Filter ffmpeg.exe -Recurse -ErrorAction SilentlyContinue | Select-Object -First 1 -ExpandProperty FullName"`) do set "FFMPEG_PATH=%%F"
)
if not defined FFPROBE_PATH (
  where ffprobe >nul 2>&1 && set "FFPROBE_PATH=ffprobe"
)
if not defined FFPROBE_PATH if defined FFMPEG_PATH (
  for %%I in ("%FFMPEG_PATH%") do set "FFPROBE_PATH=%%~dpIffprobe.exe"
)

if not defined FFMPEG_PATH (
  echo FFmpeg not found. Install with: winget install --id Gyan.FFmpeg -e
  exit /b 1
)
"%FFMPEG_PATH%" -version >nul 2>&1
if errorlevel 1 (
  echo FFmpeg not runnable: %FFMPEG_PATH%
  exit /b 1
)

set "JAR=target\pixel-reveal-backend-0.1.0.jar"
echo Building...
call mvnw.cmd -q -DskipTests package
if errorlevel 1 (
  echo Maven package failed.
  exit /b 1
)
if not exist "%JAR%" (
  echo Missing %JAR%
  exit /b 1
)

cls
REM Fat jar avoids Windows CMD's ~8191-char classpath limit (broke dependency:build-classpath).
java "-Dloader.main=com.pixelreveal.batch.BatchRenderCli" -Dpixelreveal.ansi=true -cp "%JAR%" org.springframework.boot.loader.launch.PropertiesLauncher -ffmpeg "%FFMPEG_PATH%" -ffprobe "%FFPROBE_PATH%" %*
set ERR=%ERRORLEVEL%
if %ERR% neq 0 (
  echo.
  echo Batch FAILED with exit code %ERR%.
)
exit /b %ERR%
