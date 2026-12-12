@echo off
setlocal
cd /d "%~dp0"
if not exist "target\fixture-demo-0.1.0.jar" (
  echo Missing JAR. Please build the project or extract the full trial package.
  pause
  exit /b 1
)
echo Open http://127.0.0.1:18762/ after startup. Press Ctrl+C to stop.
powershell.exe -NoProfile -ExecutionPolicy RemoteSigned -File ".\local-login.ps1" -Empty
if errorlevel 1 pause
