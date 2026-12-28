@echo off
REM Convenience wrapper from the repo root.
call "%~dp0backend\render_videos.cmd" %*
exit /b %ERRORLEVEL%
