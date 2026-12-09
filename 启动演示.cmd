@echo off
setlocal
cd /d "%~dp0"
if not exist "target\fixture-demo-0.1.0.jar" (
  echo Building the demo from source. Java 17+, Node 22.12+, and Maven are required.
  call npm.cmd --prefix frontend ci --no-audit --no-fund
  if errorlevel 1 goto failed
  call npm.cmd --prefix frontend run build
  if errorlevel 1 goto failed
  call mvn.cmd -B package
  if errorlevel 1 goto failed
)
echo Open http://127.0.0.1:18761/
echo Keep this window open while using the demo. Press Ctrl+C to stop.
powershell.exe -NoProfile -ExecutionPolicy RemoteSigned -File ".\local-login.ps1"
if errorlevel 1 goto failed
exit /b 0
:failed
echo See README.md for build and startup instructions.
pause
exit /b 1
