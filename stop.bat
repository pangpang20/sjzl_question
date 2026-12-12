@echo off
rem ===========================================================================
rem  sjzl_question 一键停止（Windows / 非容器化）
rem
rem  反向顺序：web -> platform -> algo
rem  幂等：无 PID 文件即跳过；残留 PID 文件自动清理；重复执行不报错
rem  不停止 PostgreSQL（宿主机服务，非本脚本拉起）
rem
rem  用法：stop.bat [--help]
rem
rem  ⚠️ 未在 Windows 实机验证（无可用实机），实现与 stop.sh 逐步对齐，
rem     验证状态见 agent_doc/sessions/2026-12-12-一键部署.md。
rem ===========================================================================
setlocal EnableExtensions EnableDelayedExpansion

set "ROOT=%~dp0"
if "%ROOT:~-1%"=="\" set "ROOT=%ROOT:~0,-1%"
set "DEPLOY=%ROOT%\deploy"

if /I "%~1"=="-h" goto :usage
if /I "%~1"=="--help" goto :usage

echo == sjzl_question 一键停止 ==

if not defined SJZL_RUN_DIR set "SJZL_RUN_DIR=%DEPLOY%\run"
if not exist "%SJZL_RUN_DIR%" (
    echo [INFO] 运行目录不存在：%SJZL_RUN_DIR% -^> 视为未启动
    echo 未发现运行态记录，无需停止（幂等）。
    exit /b 0
)

set "FAILED=0"
rem 反向顺序：web -> platform -> algo
for %%S in (web platform algo) do (
    call :stop_one %%S
    if errorlevel 1 set "FAILED=1"
)

echo.
if "%FAILED%"=="0" (
    echo == 停止完成（web / platform / algo 均已停止） ==
    exit /b 0
)
echo == 部分组件停止失败，请按上方提示人工检查 ==
exit /b 1

:usage
echo 用法：stop.bat [选项]
echo.
echo 按启动的反向顺序停止：web -^> platform -^> algo
echo.
echo   -h, --help    显示本帮助
echo.
echo 说明：
echo   - 幂等：无 PID 文件即跳过，重复执行不报错
echo   - 残留 PID 文件（进程已消失）自动清理
echo   - PostgreSQL 为宿主机服务，不由本脚本停止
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
echo [INFO] %~1：停止 PID %SO_PID% 及其子进程
taskkill /PID %SO_PID% /T /F >nul 2>nul
if errorlevel 1 (
    echo [ERROR] %~1：taskkill 失败（PID %SO_PID%），请以管理员身份重试
    exit /b 1
)
del /q "%SO_PIDFILE%" 2>nul
del /q "%SJZL_RUN_DIR%\%~1.cmd" 2>nul
echo [INFO] %~1：已停止
exit /b 0

:pid_alive
rem %1=pid；存活返回 0，否则 1
tasklist /FI "PID eq %~1" 2>nul | findstr /R /C:" %~1 " >nul
exit /b %errorlevel%