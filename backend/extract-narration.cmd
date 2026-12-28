@echo off
setlocal EnableDelayedExpansion
cd /d "%~dp0"

rem One-off narration slicer: splits res\audio\narration\pixel-reveal-<locale>.mp3 into the
rem 25 clips per locale (WAV PCM16 48 kHz mono) and writes the extraction reports.
rem Does not start the server. Extra arguments are passed through, e.g.
rem   extract-narration.cmd --locales pt-BR --min-silence 0.6
rem   extract-narration.cmd --whisper-model C:\models\ggml-base.bin   (optional transcript check)

rem Refresh PATH from the user environment (picks up WinGet FFmpeg)
for /f "usebackq delims=" %%P in (`powershell -NoProfile -Command "[Environment]::GetEnvironmentVariable('Path','User')"`) do set "USER_PATH=%%P"
if defined USER_PATH set "PATH=%PATH%;%USER_PATH%"

if not defined FFMPEG_PATH set "FFMPEG_PATH=ffmpeg"
if not defined FFPROBE_PATH set "FFPROBE_PATH=ffprobe"
"%FFMPEG_PATH%" -version >nul 2>&1
if errorlevel 1 (
  echo FFmpeg not found. Install: winget install --id Gyan.FFmpeg -e
  echo or set FFMPEG_PATH / FFPROBE_PATH to the full exe paths.
  exit /b 1
)

call mvnw.cmd -q compile
if errorlevel 1 exit /b 1

java -cp target\classes com.pixelreveal.narration.NarrationExtractor ^
  --library ..\res\audio\narration --locales en-US,pt-BR ^
  --ffmpeg "%FFMPEG_PATH%" --ffprobe "%FFPROBE_PATH%" %*
