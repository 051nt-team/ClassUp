@echo off
setlocal
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0build.ps1" -Setup %*
set EXITCODE=%ERRORLEVEL%
echo.
if not "%EXITCODE%"=="0" (
  echo ClassUp VS Code setup failed with exit code %EXITCODE%.
) else (
  echo ClassUp VS Code setup succeeded.
)
if /i not "%CLASSUP_NO_PAUSE%"=="1" pause
exit /b %EXITCODE%
