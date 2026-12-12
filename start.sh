#!/usr/bin/env bash
# 一键启动（非容器化）：PostgreSQL 探活 → algo(8080) → platform(8081) → web(5173)
#
# 用法：./start.sh [--help] [--timeout <秒>]
# 依赖：宿主机已安装 PostgreSQL（本地库，非容器）、Python 3.11+、JDK 17+、Maven 3.9+、Node.js 18+。
# 运行态：deploy/run/<组件>.pid 与 <组件>.log（已被 .gitignore 忽略）。
#
# 可用环境变量覆盖（等同于修改 deploy/.env）：
#   SJZL_DB_HOST/SJZL_DB_PORT/SJZL_DB_NAME/SJZL_DB_USER/SJZL_DB_PASSWORD
#   SJZL_ALGO_PORT/SJZL_PLATFORM_PORT/SJZL_WEB_PORT
#   SJZL_RUN_DIR（PID 与日志目录）、SJZL_START_TIMEOUT/SJZL_HEALTH_TIMEOUT（秒）

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=deploy/scripts/lib.sh
source "$SCRIPT_DIR/deploy/scripts/lib.sh"
# shellcheck source=deploy/scripts/checks.sh
source "$SCRIPT_DIR/deploy/scripts/checks.sh"

SJZL_ROOT_DIR="$SCRIPT_DIR"

usage() {
    cat <<'EOF'
用法：./start.sh [选项]

非容器化一键启动：PostgreSQL 探活 → algo(8080) → platform(8081) → web(5173)。

选项：
  -h, --help        显示本帮助
  --timeout <秒>    端口就绪与健康轮询的超时秒数（默认：端口 90s、健康 60s）

前置依赖（缺失时会给出安装提示并退出）：
  PostgreSQL（本地库，端口 5432）、Python 3.11+、JDK 17+、Maven 3.9+、Node.js 18+

常用变量（也可写入 deploy/.env，参考 deploy/.env.example）：
  SJZL_DB_HOST/ SJZL_DB_PORT / SJZL_DB_NAME / SJZL_DB_USER / SJZL_DB_PASSWORD
  SJZL_ALGO_PORT (默认 8080) / SJZL_PLATFORM_PORT (默认 8081) / SJZL_WEB_PORT (默认 5173)

停止全部服务：./stop.sh
排障：日志在 deploy/run/*.log；自检：bash deploy/tests/start_script_selftest.sh
EOF
}

# --------------------------------------------------------------------------- #
# 参数解析
# --------------------------------------------------------------------------- #

while [ $# -gt 0 ]; do
    case "$1" in
        -h | --help)
            usage
            exit 0
            ;;
        --timeout)
            [ $# -ge 2 ] || sjzl_die "--timeout 需要一个秒数参数"
            SJZL_START_TIMEOUT="$2"
            SJZL_HEALTH_TIMEOUT="$2"
            # 导出后 sjzl_load_env 的 printenv 判定才会识别到「调用方显式传参」，保证 CLI > 配置文件 > 模板
            export SJZL_START_TIMEOUT SJZL_HEALTH_TIMEOUT
            shift 2
            ;;
        --timeout=*)
            SJZL_START_TIMEOUT="${1#*=}"
            SJZL_HEALTH_TIMEOUT="${1#*=}"
            export SJZL_START_TIMEOUT SJZL_HEALTH_TIMEOUT
            shift
            ;;
        *)
            sjzl_error "未知参数：$1"
            usage >&2
            exit 2
            ;;
    esac
done

case "$SJZL_START_TIMEOUT" in
    '' | *[!0-9]*) sjzl_die "--timeout 只接受正整数秒数，收到：${SJZL_START_TIMEOUT}" ;;
esac
case "$SJZL_HEALTH_TIMEOUT" in
    '' | *[!0-9]*) sjzl_die "--timeout 只接受正整数秒数，收到：${SJZL_HEALTH_TIMEOUT}" ;;
esac
if [ "$SJZL_START_TIMEOUT" -lt 1 ] || [ "$SJZL_HEALTH_TIMEOUT" -lt 1 ]; then
    sjzl_die "--timeout 必须大于 0（收到：${SJZL_HEALTH_TIMEOUT}）"
fi

# --------------------------------------------------------------------------- #
# 已启动组件跟踪（启动中途失败时反向清理，避免残留）
# --------------------------------------------------------------------------- #

STARTED=()

cleanup_started() {
    local i name rc=0
    if [ "${#STARTED[@]}" -eq 0 ]; then
        return 0
    fi
    sjzl_warn "回滚本次已拉起的进程（保持环境干净）"
    for ((i = ${#STARTED[@]} - 1; i >= 0; i--)); do
        name="${STARTED[$i]}"
        sjzl_stop_component "$name" "$(sjzl_component_port "$name")" || rc=1
    done
    STARTED=()
    return "$rc"
}

on_exit() {
    local rc=$?
    if [ "$rc" -ne 0 ]; then
        cleanup_started || true
        sjzl_error "启动失败（退出码 ${rc}）。可查看 deploy/run/*.log 定位原因；用 ./stop.sh 清理残留进程。"
    fi
    exit "$rc"
}
trap on_exit EXIT

# --------------------------------------------------------------------------- #
# 环境准备
# --------------------------------------------------------------------------- #

sjzl_say "== sjzl_question 一键启动（非容器化） =="
sjzl_say "仓库根：$SJZL_ROOT_DIR"

sjzl_load_env || true
if [ "$SJZL_ENV_FROM_TEMPLATE" -eq 1 ]; then
    sjzl_say "环境配置：${SJZL_ENV_SOURCE}（模板回落，无 deploy/.env）"
elif [ -n "$SJZL_ENV_SOURCE" ]; then
    sjzl_say "环境配置：${SJZL_ENV_SOURCE}"
else
    sjzl_say "环境配置：脚本内置默认值（未找到 deploy/.env 与模板）"
fi

ALGO_PORT="$(sjzl_algo_port)"
PLATFORM_PORT="$(sjzl_platform_port)"
WEB_PORT="$(sjzl_web_port)"
DB_HOST="${SJZL_DB_HOST:-127.0.0.1}"
DB_PORT="$(sjzl_db_port)"
DB_NAME="${SJZL_DB_NAME:-sjzl}"
DB_USER="${SJZL_DB_USER:-sjzl}"

sjzl_prepare_run_dir || sjzl_die "运行目录不可用，已中止（未拉起任何服务）"

# 平台层与前端所需变量统一导出（复用既有配置，不新增端口体系）
export SJZL_DB_URL="${SJZL_DB_URL:-jdbc:postgresql://${DB_HOST}:${DB_PORT}/${DB_NAME}}"
export SJZL_DB_USER="$DB_USER"
# 口令不在此处硬编码：由 deploy/.env（已导出）或环境变量提供，未提供时平台层使用其自身默认值
export SJZL_ALGO_BASE_URL="${SJZL_ALGO_BASE_URL:-http://127.0.0.1:${ALGO_PORT}}"
export SERVER_PORT="$PLATFORM_PORT"
export SJZL_PLATFORM_URL="${SJZL_PLATFORM_URL:-http://127.0.0.1:${PLATFORM_PORT}}"

# --------------------------------------------------------------------------- #
# 前置自检：命令 → 端口 → PostgreSQL
# --------------------------------------------------------------------------- #

sjzl_check_commands || sjzl_die "前置命令缺失，已中止（未拉起任何服务）"
sjzl_check_java_version "${SJZL_JAVA_MIN_MAJOR:-17}" || sjzl_die "JDK 版本不满足要求，已中止（未拉起任何服务）"

# 数据库端口不在此处判占用：该端口被本地 PostgreSQL 占用正是期望状态（就绪性由 sjzl_check_postgres 判定）
sjzl_check_ports "algo:${ALGO_PORT}" "platform:${PLATFORM_PORT}" "web:${WEB_PORT}" \
    || sjzl_die "端口被占用，已中止（未拉起任何服务）"

sjzl_check_postgres || sjzl_die "PostgreSQL 未就绪，已中止（未拉起任何服务）"

# --------------------------------------------------------------------------- #
# 组件启动命令（seam：SJZL_*_CMD 覆盖，默认即真实启动命令）
# --------------------------------------------------------------------------- #

ALGO_DIR="$SCRIPT_DIR/algo"
PLATFORM_DIR="$SCRIPT_DIR/platform"
WEB_DIR="$SCRIPT_DIR/web"

algo_command() {
    if [ -n "${SJZL_ALGO_CMD:-}" ]; then
        printf '%s' "$SJZL_ALGO_CMD"
        return 0
    fi
    local py="$ALGO_DIR/.venv/bin/python"
    if [ ! -x "$py" ]; then
        local boot="${SJZL_PYTHON:-python3}"
        sjzl_info "algo: 未找到 .venv，创建虚拟环境并安装依赖（首次执行较慢）"
        (
            cd "$ALGO_DIR"
            "$boot" -m venv .venv
            .venv/bin/pip install -q -r requirements-dev.txt
        ) || {
            sjzl_error "algo: 虚拟环境创建或依赖安装失败"
            return 1
        }
    fi
    printf '%s -m uvicorn app.main:app --host 0.0.0.0 --port %s' "$py" "$ALGO_PORT"
}

platform_command() {
    if [ -n "${SJZL_PLATFORM_CMD:-}" ]; then
        printf '%s' "$SJZL_PLATFORM_CMD"
        return 0
    fi
    printf 'mvn -q spring-boot:run'
}

web_command() {
    if [ -n "${SJZL_WEB_CMD:-}" ]; then
        printf '%s' "$SJZL_WEB_CMD"
        return 0
    fi
    if [ ! -d "$WEB_DIR/node_modules" ]; then
        sjzl_info "web: 未找到 node_modules，安装前端依赖（首次执行较慢）"
        (
            cd "$WEB_DIR"
            if [ -f package-lock.json ]; then
                npm ci
            else
                npm install
            fi
        ) || {
            sjzl_error "web: 前端依赖安装失败"
            return 1
        }
    fi
    printf 'npm run dev -- --port %s --strictPort' "$WEB_PORT"
}

# --------------------------------------------------------------------------- #
# 启动 / 健康检查
# --------------------------------------------------------------------------- #

start_component() {
    local name="$1"
    local dir="$2"
    local port="$3"
    local cmd="$4"
    local pid rc

    if sjzl_component_running "$name" "$port"; then
        sjzl_info "${name}: 已在运行（PID $(sjzl_read_pid "$name")，端口 ${port} 可访问），跳过启动"
        return 0
    fi

    local old_pid
    old_pid="$(sjzl_read_pid "$name")"
    if sjzl_pid_alive "$old_pid"; then
        sjzl_warn "${name}: 存在残留进程 PID ${old_pid}，但端口 ${port} 未响应 → 先清理再启动"
        sjzl_stop_component "$name" "$port" || {
            sjzl_error "${name}: 残留进程清理失败"
            return 1
        }
    fi

    if sjzl_port_in_use "$port"; then
        sjzl_error "${name}: 端口 ${port} 已被占用，无法启动"
        return 1
    fi

    sjzl_spawn "$name" "$cmd" "$dir" || return 1
    STARTED+=("$name")

    pid="$(sjzl_read_pid "$name")"
    if sjzl_wait_port "$port" "$SJZL_START_TIMEOUT" "$pid"; then
        sjzl_info "${name}: 端口 ${port} 已就绪（PID ${pid}）"
        return 0
    else
        rc=$?
    fi

    if [ "$rc" -eq 2 ]; then
        sjzl_error "${name}: 进程已退出（PID ${pid}），端口 ${port} 未监听"
    else
        sjzl_error "${name}: 等待端口 ${port} 超时（${SJZL_START_TIMEOUT}s）"
    fi
    sjzl_say "    最近日志（$(sjzl_log_file "$name")）："
    tail -n 15 "$(sjzl_log_file "$name")" 2>/dev/null | sed 's/^/      /' || true
    return 1
}

check_health() {
    local name="$1"
    local url="$2"
    local pid rc
    pid="$(sjzl_read_pid "$name")"
    sjzl_info "${name}: 健康检查 → ${url}"
    if sjzl_wait_health "$url" "$SJZL_HEALTH_TIMEOUT" "$pid"; then
        return 0
    else
        rc=$?
    fi
    if [ "$rc" -eq 2 ]; then
        sjzl_error "${name}: 健康检查期间进程已退出（PID ${pid}）"
    else
        sjzl_error "${name}: 健康检查超时（${url}，${SJZL_HEALTH_TIMEOUT}s 内未返回 2xx/3xx）"
    fi
    sjzl_say "    最近日志（$(sjzl_log_file "$name")）："
    tail -n 15 "$(sjzl_log_file "$name")" 2>/dev/null | sed 's/^/      /' || true
    return 1
}

sjzl_say ""
sjzl_info "开始按依赖顺序启动：algo(${ALGO_PORT}) → platform(${PLATFORM_PORT}) → web(${WEB_PORT})"

ALGO_CMD="$(algo_command)" || sjzl_die "algo 启动命令准备失败"
start_component "algo" "$ALGO_DIR" "$ALGO_PORT" "$ALGO_CMD" || sjzl_die "algo 启动失败"

PLATFORM_CMD="$(platform_command)" || sjzl_die "platform 启动命令准备失败"
start_component "platform" "$PLATFORM_DIR" "$PLATFORM_PORT" "$PLATFORM_CMD" || sjzl_die "platform 启动失败"

WEB_CMD="$(web_command)" || sjzl_die "web 启动命令准备失败"
start_component "web" "$WEB_DIR" "$WEB_PORT" "$WEB_CMD" || sjzl_die "web 启动失败"

check_health "algo" "$(sjzl_algo_health_url)" || sjzl_die "algo 健康检查失败"
check_health "platform" "$(sjzl_platform_health_url)" || sjzl_die "platform 健康检查失败"
check_health "web" "$(sjzl_web_health_url)" || sjzl_die "web 健康检查失败"

# --------------------------------------------------------------------------- #
# 汇总
# --------------------------------------------------------------------------- #

sjzl_say ""
sjzl_say "== 启动完成（全部健康检查通过） =="
sjzl_say "  PostgreSQL  ${DB_HOST}:${DB_PORT}/${DB_NAME}（本地库，由宿主机服务提供）"
sjzl_say "  algo        $(sjzl_algo_health_url)        PID $(sjzl_read_pid algo)"
sjzl_say "  platform    $(sjzl_platform_health_url)  PID $(sjzl_read_pid platform)"
sjzl_say "  web         $(sjzl_web_health_url)                      PID $(sjzl_read_pid web)"
sjzl_say ""
sjzl_say "  日志：${SJZL_RUN_DIR}/*.log"
sjzl_say "  停止：./stop.sh"
sjzl_say ""