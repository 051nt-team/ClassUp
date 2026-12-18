@echo off
setlocal
cd /d "%~dp0"
chcp 65001>nul
call android\gradlew.bat -p android assembleRelease
exit /b %ERRORLEVEL%
