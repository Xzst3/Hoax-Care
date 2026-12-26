@echo off
setlocal
if defined HOAX_CARE_ENV call "%HOAX_CARE_ENV%"
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0build.ps1" %*
exit /b %ERRORLEVEL%
