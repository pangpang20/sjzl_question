@echo off
rem ===========================================================================
rem  sjzl_question one-click stop (Windows / non-container)
rem
rem  Reverse order: web -> platform -> algo
rem  Idempotent: no PID file means skip; stale PID files are cleaned.
rem  PostgreSQL is a host service and is NOT stopped here.
rem
rem  ASCII-only on purpose: cmd.exe on Chinese Windows decodes UTF-8 as GBK.
rem ===========================================================================
setlocal EnableExtensions EnableDelayedExpansion

set "ROOT=%~dp0"
if "%ROOT:~-1%"=="\" set "ROOT=%ROOT:~0,-1%"
set "DEPLOY=%ROOT%\deploy"

if /I "%~1"=="-h" goto :usage
if /I "%~1"=="--help" goto :usage

echo == sjzl_question one-click stop ==

rem  Keep in sync with start.bat: runtime state in the user profile
if not defined SJZL_RUN_DIR (
    if defined LOCALAPPDATA (
        set "SJZL_RUN_DIR=%LOCALAPPDATA%\sjzl_question\run"
    ) else (
        set "SJZL_RUN_DIR=%TEMP%\sjzl_question\run"
    )
)
if not exist "%SJZL_RUN_DIR%" (
    echo [INFO] run directory missing: %SJZL_RUN_DIR% -^> treat as not started
    echo No runtime records found; nothing to stop.
    exit /b 0
)

set "FAILED=0"
for %%S in (web platform algo) do (
    call :stop_one %%S
    if errorlevel 1 set "FAILED=1"
)

echo.
if "%FAILED%"=="0" (
    echo == Stopped: web, platform, algo ==
    exit /b 0
)
echo == Some components failed to stop; check the messages above ==
exit /b 1

:usage
echo Usage: stop.bat [options]
echo.
echo Stops in reverse order: web -^> platform -^> algo
echo.
echo   -h, --help     show this help
echo.
echo Notes:
echo   - Idempotent: no PID file means skip, repeated runs are safe
echo   - Stale PID files (process gone) are cleaned
echo   - PostgreSQL is a host service and is not stopped
exit /b 0

:stop_one
rem %1=name
set "SO_PIDFILE=%SJZL_RUN_DIR%\%~1.pid"
if not exist "%SO_PIDFILE%" (
    echo [INFO] %~1: not running ^(no PID file^) - skip
    exit /b 0
)
set "SO_PID="
set /p SO_PID=<"%SO_PIDFILE%"
if not defined SO_PID (
    del /q "%SO_PIDFILE%" 2>nul
    echo [INFO] %~1: empty PID file, cleaned
    exit /b 0
)
call :pid_alive %SO_PID%
if errorlevel 1 (
    echo [INFO] %~1: PID %SO_PID% gone ^(stale PID file^) - clean
    del /q "%SO_PIDFILE%" 2>nul
    exit /b 0
)
echo [INFO] %~1: stopping PID %SO_PID% and its children
taskkill /PID %SO_PID% /T /F >nul 2>nul
if errorlevel 1 (
    echo [ERROR] %~1: taskkill failed for PID %SO_PID% - run as Administrator if needed
    exit /b 1
)
del /q "%SO_PIDFILE%" 2>nul
del /q "%SJZL_RUN_DIR%\%~1.cmd" 2>nul
echo [INFO] %~1: stopped
exit /b 0

:pid_alive
rem %1=pid; alive returns 0, otherwise 1
tasklist /FI "PID eq %~1" 2>nul | findstr /R /C:" %~1 " >nul
exit /b %errorlevel%
