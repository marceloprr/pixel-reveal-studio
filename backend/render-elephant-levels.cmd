@echo off
REM Convenience: elephant easy/medium/hard with the dated manifest + theme-2 soundtrack.
cd /d "%~dp0"
call render_videos.cmd -jsonfile elephant-english-levels_20261211.json %*
exit /b %ERRORLEVEL%
