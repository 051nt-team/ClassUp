@echo off
setlocal
cd /d "%~dp0"
chcp 65001>nul
call npm run sync
if errorlevel 1 exit /b %ERRORLEVEL%
call android\gradlew.bat -p android assembleRelease
exit /b %ERRORLEVEL%
