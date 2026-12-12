@echo off
rem ===========================================================================
rem  sjzl_question one-click start (Windows / non-container)
rem
rem  Order: PostgreSQL probe -> algo(8080) -> platform(8081) -> web(5173)
rem  Aligned with start.sh: preflight -> background spawn -> port ready ->
rem  health poll -> summary. Runtime: %LOCALAPPDATA%\sjzl_question\run
rem
rem  The script exits as soon as all health checks pass; the services keep
rem  running in the background. Use stop.bat to stop them.
rem
rem  Usage: start.bat [--help] [--timeout <seconds>]
rem
rem  ASCII-only on purpose: cmd.exe on Chinese Windows decodes UTF-8 bytes as
rem  GBK; some byte pairs become '|' or '&' and break comments/echo lines.
rem  Inside a parenthesized block, literal '(' and ')' in echo text must be
rem  escaped as ^( and ^) or the block closes early.
rem ===========================================================================
setlocal EnableExtensions EnableDelayedExpansion

set "ROOT=%~dp0"
if "%ROOT:~-1%"=="\" set "ROOT=%ROOT:~0,-1%"
set "DEPLOY=%ROOT%\deploy"

rem ---------------------------------------------------------------- args ----
:parse_args
if "%~1"=="" goto :args_done
if /I "%~1"=="-h" goto :usage
if /I "%~1"=="--help" goto :usage
if /I "%~1"=="--timeout" (
    if "%~2"=="" (
        echo [ERROR] --timeout needs a seconds argument
        exit /b 2
    )
    set "SJZL_START_TIMEOUT=%~2"
    set "SJZL_HEALTH_TIMEOUT=%~2"
    shift
    shift
    goto :parse_args
)
set "ARG=%~1"
if /I "!ARG:~0,10!"=="--timeout=" (
    set "SJZL_START_TIMEOUT=!ARG:~10!"
    set "SJZL_HEALTH_TIMEOUT=!ARG:~10!"
    shift
    goto :parse_args
)
echo [ERROR] unknown argument: %~1
exit /b 2
:args_done

echo == sjzl_question one-click start (Windows / non-container) ==
echo Root: %ROOT%

rem -------------------------------------------------- env configuration ----
set "FROM_TPL=0"
set "ENVFILE=%DEPLOY%\.env"
if not exist "%ENVFILE%" (
    set "ENVFILE=%DEPLOY%\.env.example"
    set "FROM_TPL=1"
)
if exist "%ENVFILE%" (
    for /f "usebackq eol=# tokens=1,* delims==" %%A in ("%ENVFILE%") do (
        set "ENVKEY=%%~A"
        if not "!ENVKEY!"=="" if not defined !ENVKEY! set "!ENVKEY!=%%~B"
    )
) else (
    echo [WARN] no env file found; using built-in defaults
)
if "%FROM_TPL%"=="1" echo [WARN] %DEPLOY%\.env not found; falling back to %DEPLOY%\.env.example

rem ------------------------------------------------------- port defaults ----
if not defined SJZL_DB_HOST set "SJZL_DB_HOST=127.0.0.1"
if not defined SJZL_DB_PORT set "SJZL_DB_PORT=5432"
if not defined SJZL_DB_NAME set "SJZL_DB_NAME=sjzl"
if not defined SJZL_DB_USER set "SJZL_DB_USER=sjzl"
if not defined SJZL_ALGO_PORT set "SJZL_ALGO_PORT=8080"
if not defined SJZL_PLATFORM_PORT set "SJZL_PLATFORM_PORT=8081"
if not defined SJZL_WEB_PORT set "SJZL_WEB_PORT=5173"
if not defined SJZL_START_TIMEOUT set "SJZL_START_TIMEOUT=90"
if not defined SJZL_HEALTH_TIMEOUT set "SJZL_HEALTH_TIMEOUT=60"

if not defined SJZL_DB_URL set "SJZL_DB_URL=jdbc:postgresql://%SJZL_DB_HOST%:%SJZL_DB_PORT%/%SJZL_DB_NAME%"
if not defined SJZL_ALGO_BASE_URL set "SJZL_ALGO_BASE_URL=http://127.0.0.1:%SJZL_ALGO_PORT%"
if not defined SJZL_PLATFORM_URL set "SJZL_PLATFORM_URL=http://127.0.0.1:%SJZL_PLATFORM_PORT%"
set "SERVER_PORT=%SJZL_PLATFORM_PORT%"

rem --------------------------------------------- maven mirror (optional) ----
rem  A reachable mirror avoids hanging on unreachable private repositories.
rem  Users can override with SJZL_MAVEN_SETTINGS pointing to any settings.xml.
set "MAVEN_SETTINGS_ARG="
if not defined SJZL_MAVEN_SETTINGS (
    if exist "%USERPROFILE%\.m2\settings-aliyun.xml" set "SJZL_MAVEN_SETTINGS=%USERPROFILE%\.m2\settings-aliyun.xml"
)
if defined SJZL_MAVEN_SETTINGS (
    if exist "%SJZL_MAVEN_SETTINGS%" set MAVEN_SETTINGS_ARG=-s "%SJZL_MAVEN_SETTINGS%"
)
if defined MAVEN_SETTINGS_ARG echo [INFO] Maven settings: %MAVEN_SETTINGS_ARG%

rem ----------------------------------------------------------- run dir ----
rem  Runtime state lives in the user profile: some Windows directories deny
rem  overwrite/delete of existing files, which breaks PID file rotation.
if not defined SJZL_RUN_DIR (
    if defined LOCALAPPDATA (
        set "SJZL_RUN_DIR=%LOCALAPPDATA%\sjzl_question\run"
    ) else (
        set "SJZL_RUN_DIR=%TEMP%\sjzl_question\run"
    )
)
if not exist "%SJZL_RUN_DIR%" mkdir "%SJZL_RUN_DIR%" 2>nul
rem  Unique probe name: overwriting an existing file is blocked on some paths
set "PROBE_FILE=%SJZL_RUN_DIR%\.write-probe-%RANDOM%"
echo probe>"%PROBE_FILE%" 2>nul
if errorlevel 1 (
    echo [ERROR] run directory is not writable: %SJZL_RUN_DIR%
    echo         Set SJZL_RUN_DIR to a writable directory
    exit /b 1
)
del /q "%PROBE_FILE%" 2>nul

rem --------------------------------------------- preflight: commands ----
rem  psql is optional: PostgreSQL readiness falls back to pg_isready/TCP.
if not defined SJZL_REQUIRED_CMDS set "SJZL_REQUIRED_CMDS=python java mvn node npm"
set "MISSING=0"
for %%C in (%SJZL_REQUIRED_CMDS%) do (
    where %%C >nul 2>nul
    if errorlevel 1 (
        set "MISSING=1"
        call :hint %%C
    )
)
set "SJZL_PYTHON_CMD=python"
where python >nul 2>nul
if errorlevel 1 (
    where python3 >nul 2>nul
    if errorlevel 1 (
        set "MISSING=1"
        call :hint python3
    ) else (
        set "SJZL_PYTHON_CMD=python3"
    )
)
if "%MISSING%"=="1" (
    echo [ERROR] missing required commands; nothing was started
    exit /b 1
)
echo [INFO] command preflight passed (%SJZL_REQUIRED_CMDS%)

rem --------------------------------------------- preflight: JDK version ----
if not defined SJZL_JAVA_MIN_MAJOR set "SJZL_JAVA_MIN_MAJOR=17"
set "JAVA_VER="
rem  Do not goto out of this for block: cmd.exe then sees an unmatched ')'
for /f tokens^=2^ delims^=^" %%V in ('java -version 2^>^&1') do (
    if not defined JAVA_VER set "JAVA_VER=%%V"
)
if defined JAVA_VER (
    call :check_java "%JAVA_VER%"
    if errorlevel 1 exit /b 1
) else (
    echo [WARN] cannot parse java version; skipping JDK gate
)

rem --------------------------------------------- preflight: ports ----
for %%S in (algo:%SJZL_ALGO_PORT% platform:%SJZL_PLATFORM_PORT% web:%SJZL_WEB_PORT%) do (
    call :check_port %%S
    if errorlevel 1 exit /b 1
)

rem --------------------------------------------- preflight: PostgreSQL ----
call :check_postgres
if errorlevel 1 exit /b 1

echo [INFO] starting in dependency order: algo(%SJZL_ALGO_PORT%) -^> platform(%SJZL_PLATFORM_PORT%) -^> web(%SJZL_WEB_PORT%)

rem  Launcher already does cd /d "%SC_DIR%" (SC_DIR=%ROOT%\algo), so keep the
rem  interpreter relative to that directory: .venv\Scripts\python.exe.
if not defined SJZL_ALGO_CMD set "SJZL_ALGO_CMD=.venv\Scripts\python.exe -m uvicorn app.main:app --host 0.0.0.0 --port %SJZL_ALGO_PORT%"
set "SJZL_PLATFORM_TARGET=%SJZL_RUN_DIR%\platform-target"
rem  fork=false keeps the app in the Maven JVM: a forked child exits when the
rem  detached launcher loses its console, which kills platform health checks.
if not defined SJZL_PLATFORM_CMD set "SJZL_PLATFORM_CMD=mvn %MAVEN_SETTINGS_ARG% -Dsjzl.build.directory="%SJZL_PLATFORM_TARGET%" -Dspring-boot.run.fork=false -q spring-boot:run"
if not defined SJZL_WEB_CMD set "SJZL_WEB_CMD=npm run dev -- --port %SJZL_WEB_PORT% --strictPort"

call :start_component algo "algo" "%SJZL_ALGO_PORT%"
if errorlevel 1 goto :fail_cleanup
call :start_component platform "platform" "%SJZL_PLATFORM_PORT%"
if errorlevel 1 goto :fail_cleanup
call :start_component web "web" "%SJZL_WEB_PORT%"
if errorlevel 1 goto :fail_cleanup

call :check_health algo "http://127.0.0.1:%SJZL_ALGO_PORT%/health"
if errorlevel 1 goto :fail_cleanup
call :check_health platform "http://127.0.0.1:%SJZL_PLATFORM_PORT%/api/v1/health"
if errorlevel 1 goto :fail_cleanup
call :check_health web "http://localhost:%SJZL_WEB_PORT%/"
if errorlevel 1 goto :fail_cleanup

echo.
echo == Started (all health checks passed) ==
echo   PostgreSQL  %SJZL_DB_HOST%:%SJZL_DB_PORT%/%SJZL_DB_NAME%
echo   algo        http://127.0.0.1:%SJZL_ALGO_PORT%/health
echo   platform    http://127.0.0.1:%SJZL_PLATFORM_PORT%/api/v1/health
echo   web         http://localhost:%SJZL_WEB_PORT%/
echo.
echo   Logs: %SJZL_RUN_DIR%\*.log
echo   Stop: stop.bat
echo.
echo [INFO] startup complete; services keep running in background; this script exits.
exit /b 0

:fail_cleanup
echo [ERROR] startup failed; rolling back components started in this run...
call :stop_all
echo         Check %SJZL_RUN_DIR%\*.log; use stop.bat to clean up leftovers
exit /b 1

rem ===========================================================================
rem  Subroutines
rem ===========================================================================

:usage
echo Usage: start.bat [options]
echo.
echo One-click start: PostgreSQL probe -^> algo(8080) -^> platform(8081) -^> web(5173)
echo.
echo   -h, --help         show this help
echo   --timeout ^<sec^>     port-ready and health poll timeout (default 90 / 60)
echo.
echo Optional variables:
echo   SJZL_REQUIRED_CMDS   required commands (default: python java mvn node npm)
echo   SJZL_PYTHON_CMD      python executable used to create the venv
echo   SJZL_PIP_INDEX_URL   pip index URL for first-time install
echo   SJZL_MAVEN_SETTINGS  Maven settings.xml, auto-detects settings-aliyun.xml
echo   SJZL_WEB_INSTALL_CMD override frontend install command
echo   SJZL_DB_* / SJZL_ALGO_PORT / SJZL_PLATFORM_PORT / SJZL_WEB_PORT
echo.
echo Note: this script exits after health checks pass; services keep running
echo       in the background. Run stop.bat to stop them.
echo Stop all services: stop.bat
exit /b 0

:hint
if /I "%~1"=="python" goto :hint_python
if /I "%~1"=="python3" goto :hint_python
if /I "%~1"=="java" goto :hint_java
if /I "%~1"=="mvn" goto :hint_mvn
if /I "%~1"=="node" goto :hint_node
if /I "%~1"=="npm" goto :hint_node
if /I "%~1"=="psql" goto :hint_psql
echo   %~1 (install and retry)
exit /b 0
:hint_python
echo   python / python3 (3.11+): https://www.python.org/downloads/
exit /b 0
:hint_java
echo   java (JDK 17+): install Temurin/Oracle JDK 17 and set JAVA_HOME
exit /b 0
:hint_mvn
echo   mvn (Maven 3.9+): download Apache Maven and add bin to PATH
exit /b 0
:hint_node
echo   node / npm (Node.js 18+): https://nodejs.org/
exit /b 0
:hint_psql
echo   psql is optional; readiness uses pg_isready or a TCP probe
exit /b 0

:check_java
rem %1 = version string (17.0.2 / 1.8.0_402); lower than gate returns 1
set "JV=%~1"
set "JM="
set "JS="
for /f "tokens=1,2 delims=._-" %%A in ("%JV%") do (
    set "JM=%%A"
    set "JS=%%B"
)
if "%JM%"=="1" set "JM=%JS%"
set "JMNUM="
echo(%JM%| findstr /r /c:"^[0-9][0-9]*$" >nul
if errorlevel 1 (
    echo [WARN] cannot parse JDK major version %JV% - skipping gate
    exit /b 0
)
set /a JMNUM=%JM% 2>nul
if %JMNUM% LSS %SJZL_JAVA_MIN_MAJOR% (
    echo [ERROR] JDK version too low: %JV%; platform needs JDK %SJZL_JAVA_MIN_MAJOR%+
    call :hint java
    exit /b 1
)
echo [INFO] JDK gate passed (%JV%)
exit /b 0

:check_port
rem %1 = "name:port"; a component started by this script may keep its port
set "CP_NAME=%~1"
set "CP_NAME=!CP_NAME::= !"
for /f "tokens=1,2" %%A in ("!CP_NAME!") do (
    set "CP_SVC=%%A"
    set "CP_PORT=%%B"
)
call :port_pid %CP_PORT%
if not defined PORT_PID exit /b 0
call :component_running %CP_SVC% %CP_PORT%
if not errorlevel 1 (
    echo [INFO] %CP_SVC%: port %CP_PORT% held by this script process, PID %PORT_PID% - skip
    exit /b 0
)
echo [ERROR] port %CP_PORT% already in use (%CP_SVC% cannot start), PID %PORT_PID%
echo         Release it with taskkill /PID %PORT_PID% /T /F, or use another port
exit /b 1

:check_postgres
where pg_isready >nul 2>nul
if not errorlevel 1 (
    pg_isready -h %SJZL_DB_HOST% -p %SJZL_DB_PORT% -U %SJZL_DB_USER% -d %SJZL_DB_NAME% >nul 2>nul
    if not errorlevel 1 (
        echo [INFO] PostgreSQL ready: %SJZL_DB_HOST%:%SJZL_DB_PORT% ^(pg_isready^)
        exit /b 0
    )
) else (
    call :port_pid %SJZL_DB_PORT%
    if defined PORT_PID (
        echo [INFO] PostgreSQL port reachable: %SJZL_DB_HOST%:%SJZL_DB_PORT% ^(netstat probe^)
        exit /b 0
    )
)
echo [ERROR] PostgreSQL not ready: %SJZL_DB_HOST%:%SJZL_DB_PORT%
echo         Start local PostgreSQL and retry
echo         First use also needs a role and database:
echo           psql -U postgres -c "CREATE USER %SJZL_DB_USER% PASSWORD '<password>'"
echo           psql -U postgres -c "CREATE DATABASE %SJZL_DB_NAME% OWNER %SJZL_DB_USER%"
exit /b 1

:start_component
rem %1=name %2=dir %3=port
set "SC_NAME=%~1"
set "SC_DIR=%ROOT%\%~2"
set "SC_PORT=%~3"
set "SC_CMD=!SJZL_%~1_CMD!"

call :component_running %SC_NAME% %SC_PORT%
if not errorlevel 1 (
    echo [INFO] %SC_NAME%: already running, skip
    exit /b 0
)

set "SC_OLD_PID="
if exist "%SJZL_RUN_DIR%\%SC_NAME%.pid" set /p SC_OLD_PID=<"%SJZL_RUN_DIR%\%SC_NAME%.pid"
if defined SC_OLD_PID (
    call :pid_alive !SC_OLD_PID!
    if errorlevel 1 (
        echo [INFO] %SC_NAME%: stale PID file, PID !SC_OLD_PID! gone; clean and continue
    ) else (
        echo [WARN] %SC_NAME%: orphan PID !SC_OLD_PID! but port %SC_PORT% is not responding
        call :kill_residue !SC_OLD_PID! %SC_NAME%
        if errorlevel 1 (
            echo [ERROR] %SC_NAME%: failed to recycle orphan PID !SC_OLD_PID!
            exit /b 1
        )
    )
    del /q "%SJZL_RUN_DIR%\%SC_NAME%.pid" 2>nul
    del /q "%SJZL_RUN_DIR%\%SC_NAME%.cmd" 2>nul
)

if not exist "%SC_DIR%" (
    echo [ERROR] %SC_NAME%: working directory missing: %SC_DIR%
    exit /b 1
)

rem  first-run dependency installation
if /I "%SC_NAME%"=="algo" if not exist "%SC_DIR%\.venv\Scripts\python.exe" (
    echo [INFO] algo: creating venv and installing Python deps ^(first run, may be slow^)
    pushd "%SC_DIR%"
    call %SJZL_PYTHON_CMD% -m venv .venv
    if exist ".venv\Scripts\python.exe" (
        if defined SJZL_PIP_INDEX_URL (
            .venv\Scripts\python.exe -m pip install -q -r requirements-dev.txt -i "%SJZL_PIP_INDEX_URL%"
        ) else (
            .venv\Scripts\python.exe -m pip install -q -r requirements-dev.txt
        )
    )
    popd
    if not exist "%SC_DIR%\.venv\Scripts\python.exe" (
        echo [ERROR] algo: venv creation failed
        exit /b 1
    )
)
if /I "%SC_NAME%"=="web" if not exist "%SC_DIR%\node_modules" (
    echo [INFO] web: installing frontend deps ^(first run, may be slow^)
    pushd "%SC_DIR%"
    if defined SJZL_WEB_INSTALL_CMD (
        call %SJZL_WEB_INSTALL_CMD%
    ) else (
        rem  --package-lock=false avoids EPERM on directories that deny overwrite
        call npm install --package-lock=false --no-audit --no-fund
    )
    popd
    if not exist "%SC_DIR%\node_modules" (
        echo [ERROR] web: npm install failed
        exit /b 1
    )
)

rem  one-shot launcher: avoids nested quoting and guarantees the work dir
> "%SJZL_RUN_DIR%\%SC_NAME%.cmd" echo @echo off
>> "%SJZL_RUN_DIR%\%SC_NAME%.cmd" echo cd /d "%SC_DIR%"
>> "%SJZL_RUN_DIR%\%SC_NAME%.cmd" echo %SC_CMD% ^>^> "%SJZL_RUN_DIR%\%SC_NAME%.log" 2^>^&1
start "sjzl-%SC_NAME%" /B "%SJZL_RUN_DIR%\%SC_NAME%.cmd"
echo [INFO] %SC_NAME%: started in background; log %SJZL_RUN_DIR%\%SC_NAME%.log

call :wait_port %SC_PORT%
if errorlevel 1 (
    echo [ERROR] %SC_NAME%: port %SC_PORT% not ready in time
    type "%SJZL_RUN_DIR%\%SC_NAME%.log" 2>nul
    exit /b 1
)
call :port_pid %SC_PORT%
if defined PORT_PID (
    > "%SJZL_RUN_DIR%\%SC_NAME%.pid" echo %PORT_PID%
    echo [INFO] %SC_NAME%: port %SC_PORT% ready ^(PID %PORT_PID%^)
) else (
    echo [WARN] %SC_NAME%: port %SC_PORT% listening but PID not resolved
)
exit /b 0

:check_health
rem %1=name %2=url
set "CH_NAME=%~1"
set "CH_URL=%~2"
echo [INFO] %CH_NAME%: health check -^> %CH_URL%
set /a CH_TRIES=0
:check_health_loop
call :http_ok "%CH_URL%"
if not errorlevel 1 (
    echo [INFO] %CH_NAME%: health check passed
    exit /b 0
)
set /a CH_TRIES+=1
if !CH_TRIES! GEQ %SJZL_HEALTH_TIMEOUT% (
    echo [ERROR] %CH_NAME%: health check timeout ^(%CH_URL%, %SJZL_HEALTH_TIMEOUT%s^)
    type "%SJZL_RUN_DIR%\%CH_NAME%.log" 2>nul
    exit /b 1
)
ping -n 3 127.0.0.1 >nul 2>nul
goto :check_health_loop

:http_ok
rem %1=url; curl ships with Windows 10+
set "HTTP_CODE="
where curl >nul 2>nul
if errorlevel 1 goto :http_ok_fail
for /f %%H in ('curl -s -o nul -w "%%{http_code}" --max-time 3 %~1 2^>nul') do set "HTTP_CODE=%%H"
if not defined HTTP_CODE goto :http_ok_fail
set "HTTP_HEAD=!HTTP_CODE:~0,1!"
if "!HTTP_HEAD!"=="2" exit /b 0
if "!HTTP_HEAD!"=="3" exit /b 0
:http_ok_fail
exit /b 1

:wait_port
rem %1=port; wait until listening (timeout %SJZL_START_TIMEOUT%s)
set /a WP_TRIES=0
:wait_port_loop
call :port_pid %~1
if defined PORT_PID exit /b 0
set /a WP_TRIES+=1
if !WP_TRIES! GEQ %SJZL_START_TIMEOUT% exit /b 1
ping -n 2 127.0.0.1 >nul 2>nul
goto :wait_port_loop

:port_pid
rem %1=port; result in PORT_PID (cleared when not listening)
set "PORT_PID="
for /f "tokens=5" %%P in ('netstat -ano ^| findstr /R /C:":%~1 " ^| findstr /I "LISTENING"') do (
    if not defined PORT_PID set "PORT_PID=%%P"
)
exit /b 0

:pid_alive
rem %1=pid; alive returns 0, otherwise 1
tasklist /FI "PID eq %~1" 2>nul | findstr /R /C:" %~1 " >nul
exit /b %errorlevel%

:kill_residue
rem %1=pid %2=name; recycle process tree with bounded wait
set "KR_PID=%~1"
set "KR_NAME=%~2"
taskkill /PID %KR_PID% /T /F >nul 2>nul
set /a KR_TRIES=0
:kill_residue_wait
call :pid_alive %KR_PID%
if errorlevel 1 (
    echo [INFO] %KR_NAME%: orphan PID %KR_PID% recycled
    exit /b 0
)
set /a KR_TRIES+=1
if !KR_TRIES! GEQ 5 exit /b 1
ping -n 2 127.0.0.1 >nul 2>nul
goto :kill_residue_wait

:component_running
rem %1=name %2=port; alive PID AND listening port means running
if not exist "%SJZL_RUN_DIR%\%~1.pid" exit /b 1
set "CR_PID="
set /p CR_PID=<"%SJZL_RUN_DIR%\%~1.pid"
if not defined CR_PID exit /b 1
call :pid_alive %CR_PID%
if errorlevel 1 exit /b 1
call :port_pid %~2
if defined PORT_PID exit /b 0
exit /b 1

:stop_all
for %%S in (web platform algo) do call :stop_one %%S
exit /b 0

:stop_one
rem %1=name
set "SO_PIDFILE=%SJZL_RUN_DIR%\%~1.pid"
if not exist "%SO_PIDFILE%" (
    echo [INFO] %~1: not running ^(no PID file^), skip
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
    echo [INFO] %~1: PID %SO_PID% gone ^(stale PID file^), clean
    del /q "%SO_PIDFILE%" 2>nul
    exit /b 0
)
echo [INFO] %~1: stopping PID %SO_PID%
taskkill /PID %SO_PID% /T /F >nul 2>nul
del /q "%SO_PIDFILE%" 2>nul
del /q "%SJZL_RUN_DIR%\%~1.cmd" 2>nul
echo [INFO] %~1: stopped
exit /b 0
