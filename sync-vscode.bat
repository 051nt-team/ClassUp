@echo off
setlocal
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0build.ps1" -SyncVscode %*
set EXITCODE=%ERRORLEVEL%
echo.
if not "%EXITCODE%"=="0" (
  echo VS Code sync failed with exit code %EXITCODE%.
) else (
  echo VS Code Java IntelliSense sync succeeded.
)
if /i not "%CLASSUP_NO_PAUSE%"=="1" pause
exit /b %EXITCODE%
