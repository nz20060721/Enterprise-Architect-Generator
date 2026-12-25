@echo off
setlocal
cd /d "%~dp0"
echo EA Generator v0.7.0 - EA 12 / EA 17 real-client acceptance
echo Close all EA windows before starting. Only disposable test copies are edited.
echo.
"%SystemRoot%\System32\WindowsPowerShell\v1.0\powershell.exe" -NoLogo -NoProfile -File "%~dp0tools\run_ea_client_acceptance.ps1" %*
set "RESULT=%ERRORLEVEL%"
echo.
echo Exit code: %RESULT%
echo The report path is printed above.
pause
exit /b %RESULT%
