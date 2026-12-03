@echo off
setlocal
cd /d "%~dp0"
powershell.exe -NoProfile -File ".\local-login.ps1" -Show
pause
