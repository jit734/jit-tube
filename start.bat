@echo off
title JIT TUBE Server
cd /d "%~dp0"

if not exist "node_modules" (
  echo Installing JIT TUBE dependencies...
  call npm install --no-audit --no-fund
  if errorlevel 1 (
    echo Failed to install dependencies. Please make sure Node.js is installed.
    pause
    exit /b 1
  )
)

echo Starting JIT TUBE...
start "" cmd /c "timeout /t 2 /nobreak >nul && start http://localhost:3000"
node server.js
pause
