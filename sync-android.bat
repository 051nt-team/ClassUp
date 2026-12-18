@echo off
setlocal
cd /d "%~dp0"
call npm install
if errorlevel 1 exit /b %ERRORLEVEL%
call npm run sync
exit /b %ERRORLEVEL%
