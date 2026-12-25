@echo off
setlocal
cd /d "%~dp0"
echo EA 12 only - no EA 17 retest
echo Optional PNG export is skipped; native diagram activation and edit/reopen checks remain required.
echo Close existing EA windows normally first. A live checkpoint log records the last client call.
echo.
"%SystemRoot%\System32\WindowsPowerShell\v1.0\powershell.exe" -NoLogo -NoProfile -File "%~dp0tools\run_ea_client_acceptance.ps1" -Format eap -SkipDiagramImages -TimeoutSeconds 60 %*
set "RESULT=%ERRORLEVEL%"
echo.
echo Exit code: %RESULT%
pause
exit /b %RESULT%
