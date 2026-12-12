@echo off
rem ===========================================================================
rem  sjzl_question 一键启动（Windows / 非容器化）
rem
rem  顺序：PostgreSQL 探活 -> algo(8080) -> platform(8081) -> web(5173)
rem  与仓库根 start.sh 行为对齐：前置自检 -> 后台拉起 -> 端口就绪 -> 健康轮询 -> 汇总
rem  运行态：deploy\run\<组件>.pid / <组件>.log（已被 .gitignore 忽略）
rem
rem  用法：start.bat [--help] [--timeout 秒]
rem
rem  ⚠️ 未在 Windows 实机验证（无可用实机），实现与 start.sh 逐步对齐，
rem     验证状态见 agent_doc/sessions/2026-12-12-一键部署.md。
rem ===========================================================================
setlocal EnableExtensions EnableDelayedExpansion

set "ROOT=%~dp0"
if "%ROOT:~-1%"=="\" set "ROOT=%ROOT:~0,-1%"
set "DEPLOY=%ROOT%\deploy"

rem ---------------------------------------------------------------- 参数
rem  循环解析，与 start.sh 对齐：支持任意位置 --timeout N / --timeout=N / -h / --help；
rem  未知参数报错退出 2。
:parse_args
if "%~1"=="" goto :args_done
if /I "%~1"=="-h" goto :usage
if /I "%~1"=="--help" goto :usage
if /I "%~1"=="--timeout" (
    if "%~2"=="" (
        echo [ERROR] --timeout 需要一个秒数参数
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
echo [ERROR] 未知参数：%~1
exit /b 2
:args_done

echo == sjzl_question 一键启动（非容器化，Windows） ==
echo 仓库根：%ROOT%

rem ------------------------------------------- 环境配置：.env 优先，缺失回落模板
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
    echo [WARN] 未找到环境配置文件，使用脚本内置默认值
)
if "%FROM_TPL%"=="1" echo [WARN] 未找到 %DEPLOY%\.env，回落模板 %DEPLOY%\.env.example

rem ------------------------------------------------------------ 端口与默认值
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
rem 口令不在此处硬编码：由 deploy\.env 提供，未提供时平台层使用其自身默认值
if not defined SJZL_ALGO_BASE_URL set "SJZL_ALGO_BASE_URL=http://127.0.0.1:%SJZL_ALGO_PORT%"
if not defined SJZL_PLATFORM_URL set "SJZL_PLATFORM_URL=http://127.0.0.1:%SJZL_PLATFORM_PORT%"
set "SERVER_PORT=%SJZL_PLATFORM_PORT%"

rem ---------------------------------------------------------------- 运行目录
if not defined SJZL_RUN_DIR set "SJZL_RUN_DIR=%DEPLOY%\run"
if not exist "%SJZL_RUN_DIR%" mkdir "%SJZL_RUN_DIR%" 2>nul
echo probe>"%SJZL_RUN_DIR%\.write-probe" 2>nul
if errorlevel 1 (
    echo [ERROR] 运行目录不可写：%SJZL_RUN_DIR%
    echo         请确认目录权限，或设置环境变量 SJZL_RUN_DIR 指向可写目录
    exit /b 1
)
del /q "%SJZL_RUN_DIR%\.write-probe" 2>nul

rem ------------------------------------------------ 前置自检：命令存在性
set "MISSING=0"
for %%C in (python java mvn node npm psql) do (
    where %%C >nul 2>nul
    if errorlevel 1 (
        set "MISSING=1"
        call :hint %%C
    )
)
where python >nul 2>nul
if errorlevel 1 (
    where python3 >nul 2>nul
    if errorlevel 1 (
        set "MISSING=1"
        call :hint python3
    )
)
if "%MISSING%"=="1" (
    echo [ERROR] 缺少启动所需的命令，已中止（未拉起任何服务）
    exit /b 1
)
echo [INFO] 命令自检通过

rem ------------------------------------------------ 前置自检：JDK 版本（默认 17+）
if not defined SJZL_JAVA_MIN_MAJOR set "SJZL_JAVA_MIN_MAJOR=17"
set "JAVA_VER="
for /f tokens^=2^ delims^=^" %%V in ('java -version 2^>^&1') do (
    set "JAVA_VER=%%V"
    goto :java_ver_got
)
:java_ver_got
if defined JAVA_VER (
    call :check_java "%JAVA_VER%"
    if errorlevel 1 exit /b 1
) else (
    echo [WARN] 无法解析 java 版本（java -version 无输出），跳过 JDK 版本校验
)

rem ------------------------------------------------ 前置自检：端口占用
for %%S in (algo:%SJZL_ALGO_PORT% platform:%SJZL_PLATFORM_PORT% web:%SJZL_WEB_PORT%) do (
    call :check_port %%S
    if errorlevel 1 exit /b 1
)

rem ------------------------------------------------ 前置自检：PostgreSQL 探活
call :check_postgres
if errorlevel 1 exit /b 1

rem ------------------------------------------------------------------ 启动
echo [INFO] 开始按依赖顺序启动：algo(%SJZL_ALGO_PORT%) -^> platform(%SJZL_PLATFORM_PORT%) -^> web(%SJZL_WEB_PORT%)

rem 注意：启动器（:start_component）会先 cd /d "%SC_DIR%"（SC_DIR=%ROOT%\algo），
rem 故此处的解释器路径必须相对 algo 目录写 .venv\Scripts\python.exe，
rem 写成 algo\.venv\... 会被解析成 <repo>\algo\algo\.venv\...（Windows 报「系统找不到指定的路径」）。
if not defined SJZL_ALGO_CMD set "SJZL_ALGO_CMD=.venv\Scripts\python.exe -m uvicorn app.main:app --host 0.0.0.0 --port %SJZL_ALGO_PORT%"
if not defined SJZL_PLATFORM_CMD set "SJZL_PLATFORM_CMD=mvn -q spring-boot:run"
if not defined SJZL_WEB_CMD set "SJZL_WEB_CMD=npm run dev -- --port %SJZL_WEB_PORT% --strictPort"

call :start_component algo "algo" "%SJZL_ALGO_PORT%"
if errorlevel 1 goto :fail_cleanup
call :start_component platform "platform" "%SJZL_PLATFORM_PORT%"
if errorlevel 1 goto :fail_cleanup
call :start_component web "web" "%SJZL_WEB_PORT%"
if errorlevel 1 goto :fail_cleanup

rem ------------------------------------------------------------------ 健康轮询
call :check_health algo "http://127.0.0.1:%SJZL_ALGO_PORT%/health"
if errorlevel 1 goto :fail_cleanup
call :check_health platform "http://127.0.0.1:%SJZL_PLATFORM_PORT%/api/v1/health"
if errorlevel 1 goto :fail_cleanup
call :check_health web "http://localhost:%SJZL_WEB_PORT%/"
if errorlevel 1 goto :fail_cleanup

rem ------------------------------------------------------------------ 汇总
echo.
echo == 启动完成（全部健康检查通过） ==
echo   PostgreSQL  %SJZL_DB_HOST%:%SJZL_DB_PORT%/%SJZL_DB_NAME%
echo   algo        http://127.0.0.1:%SJZL_ALGO_PORT%/health
echo   platform    http://127.0.0.1:%SJZL_PLATFORM_PORT%/api/v1/health
echo   web         http://localhost:%SJZL_WEB_PORT%/
echo.
echo   日志：%SJZL_RUN_DIR%\*.log
echo   停止：stop.bat
exit /b 0

:fail_cleanup
echo [ERROR] 启动失败，正在回滚本次已拉起的进程...
call :stop_all
echo         可查看 %SJZL_RUN_DIR%\*.log 定位原因；用 stop.bat 清理残留进程
exit /b 1

rem ===========================================================================
rem  子过程
rem ===========================================================================

:usage
echo 用法：start.bat [选项]
echo.
echo 非容器化一键启动：PostgreSQL 探活 -^> algo(8080) -^> platform(8081) -^> web(5173)
echo.
echo   -h, --help        显示本帮助
echo   --timeout ^<秒^>    端口就绪与健康轮询的超时秒数（默认 90 / 60）
echo.
echo 前置依赖：PostgreSQL（本地库）、Python 3.11+、JDK 17+、Maven 3.9+、Node.js 18+
echo 常用变量：SJZL_DB_* / SJZL_ALGO_PORT / SJZL_PLATFORM_PORT / SJZL_WEB_PORT
echo 停止全部服务：stop.bat
exit /b 0

:hint
rem %1 = 命令名
if /I "%~1"=="python" goto :hint_python
if /I "%~1"=="python3" goto :hint_python
if /I "%~1"=="java" goto :hint_java
if /I "%~1"=="mvn" goto :hint_mvn
if /I "%~1"=="node" goto :hint_node
if /I "%~1"=="npm" goto :hint_node
if /I "%~1"=="psql" goto :hint_psql
echo   %~1（请安装后重试）
exit /b 0
:hint_python
echo   python3（Python 3.11+）：https://www.python.org/downloads/ （勾选 Add python.exe to PATH）
exit /b 0
:hint_java
echo   java（JDK 17+）：安装 Temurin/Oracle JDK 17 并配置 JAVA_HOME
exit /b 0
:hint_mvn
echo   mvn（Maven 3.9+）：下载 Apache Maven 解压后把 bin 加入 PATH
exit /b 0
:hint_node
echo   node / npm（Node.js 18+）：https://nodejs.org/ （LTS 安装包自带 npm）
exit /b 0
:hint_psql
echo   psql（PostgreSQL 客户端）：安装 PostgreSQL 官方安装包并把 bin 目录加入 PATH
echo     非容器化部署需要宿主机本地 PostgreSQL；仅联调也可用 Docker：cd deploy ^&^& docker compose up -d postgres
exit /b 0

:check_java
rem %1 = java 版本串（如 17.0.2 / 1.8.0_402）；低于门限返回 1
set "JV=%~1"
set "JM="
set "JS="
for /f "tokens=1,2 delims=._-" %%A in ("%JV%") do (
    set "JM=%%A"
    set "JS=%%B"
)
rem 老版本号形如 1.8.0，取第二段为真实主版本
if "%JM%"=="1" set "JM=%JS%"
rem 先判定主版本号是否为纯数字：无法解析（如 "openjdk"、空串）则告警跳过，
rem 避免 set /a 恒得 0 导致 if not defined 不可达、进而误报「版本过低」。
set "JMNUM="
echo %JM%| findstr /r /c:"^[0-9][0-9]*$" >nul
if errorlevel 1 (
    echo [WARN] 无法解析 JDK 主版本号（%JV%），跳过 JDK 版本门禁
    exit /b 0
)
set /a JMNUM=%JM% 2>nul
if %JMNUM% LSS %SJZL_JAVA_MIN_MAJOR% (
    echo [ERROR] JDK 版本过低：当前 %JV%，平台层需要 JDK %SJZL_JAVA_MIN_MAJOR%+
    call :hint java
    exit /b 1
)
echo [INFO] JDK 版本自检通过（%JV%）
exit /b 0

:check_port
rem %1 = "name:port"；被本脚本已启动的组件占用则跳过（幂等）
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
    echo [INFO] %CP_SVC%：端口 %CP_PORT% 由本脚本已启动的进程占用（PID %PORT_PID%），将跳过启动
    exit /b 0
)
echo [ERROR] 端口 %CP_PORT% 已被占用（%CP_SVC% 无法启动），占用进程 PID %PORT_PID%
echo         释放方式：taskkill /PID %PORT_PID% /T /F，或改用其他端口后重试
exit /b 1

:check_postgres
if defined SJZL_DB_PROBE_CMD (
    cmd /c "%SJZL_DB_PROBE_CMD%" >nul 2>nul
    if not errorlevel 1 (
        echo [INFO] PostgreSQL 探活通过（SJZL_DB_PROBE_CMD）
        exit /b 0
    )
    echo [ERROR] PostgreSQL 不可用（SJZL_DB_PROBE_CMD 返回非 0）
    exit /b 1
)
where pg_isready >nul 2>nul
if not errorlevel 1 (
    pg_isready -h %SJZL_DB_HOST% -p %SJZL_DB_PORT% -U %SJZL_DB_USER% -d %SJZL_DB_NAME% >nul 2>nul
    if not errorlevel 1 (
        echo [INFO] PostgreSQL 就绪：%SJZL_DB_HOST%:%SJZL_DB_PORT%（pg_isready）
        exit /b 0
    )
) else (
    rem pg_isready 缺失时回落 TCP 监听探测（与 start.sh 的 /dev/tcp 回落对齐）
    call :port_pid %SJZL_DB_PORT%
    if defined PORT_PID (
        echo [INFO] PostgreSQL 端口可连接：%SJZL_DB_HOST%:%SJZL_DB_PORT%（netstat 探测，未使用 pg_isready）
        exit /b 0
    )
)
echo [ERROR] PostgreSQL 未就绪：%SJZL_DB_HOST%:%SJZL_DB_PORT%（库名 %SJZL_DB_NAME%，用户 %SJZL_DB_USER%）
echo         启动方式：services.msc 中启动 postgresql-x64-16 服务
echo         首次使用还需建库建用户（示例）：
echo           psql -U postgres -c "CREATE USER %SJZL_DB_USER% PASSWORD '<口令>'"
echo           psql -U postgres -c "CREATE DATABASE %SJZL_DB_NAME% OWNER %SJZL_DB_USER%"
echo         仅联调可用 Docker：cd deploy ^&^& docker compose up -d postgres
exit /b 1

:start_component
rem %1=name %2=dir %3=port
set "SC_NAME=%~1"
set "SC_DIR=%ROOT%\%~2"
set "SC_PORT=%~3"
set "SC_CMD=!SJZL_%~1_CMD!"

call :component_running %SC_NAME% %SC_PORT%
if not errorlevel 1 (
    echo [INFO] %SC_NAME%：已在运行，跳过启动
    exit /b 0
)

rem 残留处理（与 start.sh 235-243「PID 文件存在但进程已退出 / 残留进程」分支对齐）：
rem   ① PID 文件存在但进程已退出 → 先清理 PID 文件与启动器，避免陈旧记录影响后续幂等判断；
rem   ② PID 仍存活但端口未监听 → 属上次启动残留，先回收进程树再启动，避免重复拉起/端口冲突。
set "SC_OLD_PID="
if exist "%SJZL_RUN_DIR%\%SC_NAME%.pid" set /p SC_OLD_PID=<"%SJZL_RUN_DIR%\%SC_NAME%.pid"
if defined SC_OLD_PID (
    call :pid_alive !SC_OLD_PID!
    if errorlevel 1 (
        echo [INFO] %SC_NAME%：残留 PID 文件（PID !SC_OLD_PID! 已退出），清理后继续
    ) else (
        echo [WARN] %SC_NAME%：存在残留进程 PID !SC_OLD_PID!，但端口 %SC_PORT% 未响应，先清理再启动
        call :kill_residue !SC_OLD_PID! %SC_NAME%
        if errorlevel 1 (
            echo [ERROR] %SC_NAME%：残留进程清理失败（PID !SC_OLD_PID!）
            exit /b 1
        )
    )
    del /q "%SJZL_RUN_DIR%\%SC_NAME%.pid" 2>nul
    del /q "%SJZL_RUN_DIR%\%SC_NAME%.cmd" 2>nul
)

if not exist "%SC_DIR%" (
    echo [ERROR] %SC_NAME%：工作目录不存在 %SC_DIR%
    exit /b 1
)

rem 首次运行：算法层缺虚拟环境 / 前端缺依赖时先安装
if /I "%SC_NAME%"=="algo" if not exist "%SC_DIR%\.venv\Scripts\python.exe" (
    echo [INFO] algo：创建虚拟环境并安装依赖（首次执行较慢）
    pushd "%SC_DIR%"
    python -m venv .venv
    .venv\Scripts\python -m pip install -q -r requirements-dev.txt
    popd
)
if /I "%SC_NAME%"=="web" if not exist "%SC_DIR%\node_modules" (
    echo [INFO] web：安装前端依赖（首次执行较慢）
    pushd "%SC_DIR%"
    call npm install
    popd
)

rem 生成一次性启动器：避免 start /D 与重定向嵌套引号问题，并保证工作目录正确
> "%SJZL_RUN_DIR%\%SC_NAME%.cmd" (
    echo @echo off
    echo cd /d "%SC_DIR%"
    echo %SC_CMD% ^>^> "%SJZL_RUN_DIR%\%SC_NAME%.log" 2^>^&1
)
start "sjzl-%SC_NAME%" /B cmd /c ""%SJZL_RUN_DIR%\%SC_NAME%.cmd""
echo [INFO] %SC_NAME%：已后台启动，日志 %SJZL_RUN_DIR%\%SC_NAME%.log

call :wait_port %SC_PORT%
if errorlevel 1 (
    echo [ERROR] %SC_NAME%：等待端口 %SC_PORT% 就绪失败
    type "%SJZL_RUN_DIR%\%SC_NAME%.log" 2>nul
    exit /b 1
)
call :port_pid %SC_PORT%
if defined PORT_PID (
    > "%SJZL_RUN_DIR%\%SC_NAME%.pid" echo %PORT_PID%
    echo [INFO] %SC_NAME%：端口 %SC_PORT% 已就绪（PID %PORT_PID%）
) else (
    echo [WARN] %SC_NAME%：端口 %SC_PORT% 已监听但未能解析 PID，停止时需手工处理
)
exit /b 0

:check_health
rem %1=name %2=url
set "CH_NAME=%~1"
set "CH_URL=%~2"
echo [INFO] %CH_NAME%：健康检查 -^> %CH_URL%
set /a CH_TRIES=0
:check_health_loop
call :http_ok "%CH_URL%"
if not errorlevel 1 (
    echo [INFO] %CH_NAME%：健康检查通过
    exit /b 0
)
set /a CH_TRIES+=1
if !CH_TRIES! GEQ %SJZL_HEALTH_TIMEOUT% (
    echo [ERROR] %CH_NAME%：健康检查超时（%CH_URL%，%SJZL_HEALTH_TIMEOUT%s 内未返回 2xx/3xx）
    type "%SJZL_RUN_DIR%\%CH_NAME%.log" 2>nul
    exit /b 1
)
ping -n 3 127.0.0.1 >nul 2>nul
goto :check_health_loop

:http_ok
rem %1=url；优先 curl（Windows 10+ 自带）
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
rem %1=port；等待端口进入监听态（超时 %SJZL_START_TIMEOUT% 秒）
set /a WP_TRIES=0
:wait_port_loop
call :port_pid %~1
if defined PORT_PID exit /b 0
set /a WP_TRIES+=1
if !WP_TRIES! GEQ %SJZL_START_TIMEOUT% exit /b 1
ping -n 2 127.0.0.1 >nul 2>nul
goto :wait_port_loop

:port_pid
rem %1=port；结果写入 PORT_PID（未监听则清除）
set "PORT_PID="
for /f "tokens=5" %%P in ('netstat -ano ^| findstr /R /C:":%~1 " ^| findstr /I "LISTENING"') do (
    if not defined PORT_PID set "PORT_PID=%%P"
)
exit /b 0

:pid_alive
rem %1=pid；存活返回 0，否则 1
tasklist /FI "PID eq %~1" 2>nul | findstr /R /C:" %~1 " >nul
exit /b %errorlevel%

:kill_residue
rem %1=pid %2=name；回收残留进程树并等待退出（最多约 5s）；仍在运行返回 1
set "KR_PID=%~1"
set "KR_NAME=%~2"
taskkill /PID %KR_PID% /T /F >nul 2>nul
set /a KR_TRIES=0
:kill_residue_wait
call :pid_alive %KR_PID%
if errorlevel 1 (
    echo [INFO] %KR_NAME%：残留进程 PID %KR_PID% 已回收
    exit /b 0
)
set /a KR_TRIES+=1
if !KR_TRIES! GEQ 5 exit /b 1
ping -n 2 127.0.0.1 >nul 2>nul
goto :kill_residue_wait

:component_running
rem %1=name %2=port；PID 存活且端口监听才视为运行中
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
rem 反向停止：web -^> platform -^> algo
for %%S in (web platform algo) do call :stop_one %%S
exit /b 0

:stop_one
rem %1=name
set "SO_PIDFILE=%SJZL_RUN_DIR%\%~1.pid"
if not exist "%SO_PIDFILE%" (
    echo [INFO] %~1：未运行（无 PID 文件），跳过
    exit /b 0
)
set "SO_PID="
set /p SO_PID=<"%SO_PIDFILE%"
if not defined SO_PID (
    del /q "%SO_PIDFILE%" 2>nul
    echo [INFO] %~1：PID 文件为空，已清理
    exit /b 0
)
call :pid_alive %SO_PID%
if errorlevel 1 (
    echo [INFO] %~1：PID %SO_PID% 已不存在（残留 PID 文件），清理
    del /q "%SO_PIDFILE%" 2>nul
    exit /b 0
)
echo [INFO] %~1：停止 PID %SO_PID%
taskkill /PID %SO_PID% /T /F >nul 2>nul
del /q "%SO_PIDFILE%" 2>nul
del /q "%SJZL_RUN_DIR%\%~1.cmd" 2>nul
echo [INFO] %~1：已停止
exit /b 0