#!/usr/bin/env bash
# deploy/scripts/lib.sh — 一键启停共用实现（配置加载 / PID / 日志 / 端口 / 健康轮询）
#
# 由 start.sh、stop.sh、deploy/tests/start_script_selftest.sh 以 `source` 方式引入，不单独执行。
# 所有函数统一以 sjzl_ 前缀命名，避免污染调用方命名空间。
#
# 可覆盖变量（均有默认值，生产按需覆盖，自检用其注入测试 seam）：
#   SJZL_DEPLOY_DIR     deploy/ 目录（默认按本文件位置推导）
#   SJZL_ROOT_DIR       仓库根目录
#   SJZL_RUN_DIR        PID 与日志目录（默认 deploy/run）
#   SJZL_ENV_FILE       本地环境配置文件（默认 deploy/.env）
#   SJZL_ENV_TEMPLATE   模板示例文件（默认 deploy/.env.example）
#   SJZL_START_TIMEOUT  端口就绪等待秒数（默认 90）
#   SJZL_HEALTH_TIMEOUT 健康轮询秒数（默认 60）
#   SJZL_HEALTH_INTERVAL 健康轮询间隔秒数（默认 2）
#   SJZL_STOP_TIMEOUT   停止时等待进程退出的秒数（默认 20）

SJZL_DEPLOY_DIR="${SJZL_DEPLOY_DIR:-$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)}"
SJZL_ROOT_DIR="${SJZL_ROOT_DIR:-$(cd "$SJZL_DEPLOY_DIR/.." && pwd)}"
SJZL_RUN_DIR="${SJZL_RUN_DIR:-$SJZL_DEPLOY_DIR/run}"
SJZL_ENV_FILE="${SJZL_ENV_FILE:-$SJZL_DEPLOY_DIR/.env}"
SJZL_ENV_TEMPLATE="${SJZL_ENV_TEMPLATE:-$SJZL_DEPLOY_DIR/.env.example}"
SJZL_START_TIMEOUT="${SJZL_START_TIMEOUT:-90}"
SJZL_HEALTH_TIMEOUT="${SJZL_HEALTH_TIMEOUT:-60}"
SJZL_HEALTH_INTERVAL="${SJZL_HEALTH_INTERVAL:-2}"
SJZL_STOP_TIMEOUT="${SJZL_STOP_TIMEOUT:-20}"

#: 环境配置加载结果（供调用方在汇总里回显）：实际来源文件与是否回落模板
SJZL_ENV_SOURCE=""
SJZL_ENV_FROM_TEMPLATE=0

# --------------------------------------------------------------------------- #
# 日志
# --------------------------------------------------------------------------- #

__sjzl_log() {
    local level="$1"
    shift
    printf '%s [%s] %s\n' "$(date '+%H:%M:%S')" "$level" "$*" >&2
}

sjzl_info() { __sjzl_log INFO "$@"; }
sjzl_warn() { __sjzl_log WARN "$@"; }
sjzl_error() { __sjzl_log ERROR "$@"; }

#: 面向用户的汇总输出（走 stdout，不与日志混流）
sjzl_say() { printf '%s\n' "$*"; }

sjzl_die() {
    sjzl_error "$@"
    exit 1
}

# --------------------------------------------------------------------------- #
# 环境配置文件
# --------------------------------------------------------------------------- #

# 加载本地环境配置：优先 $SJZL_ENV_FILE（deploy/.env），缺失时回落模板示例并告警。
# 已存在的环境变量优先（不覆盖调用方显式注入的值），保证「脚本传参 > 配置文件 > 模板」。
sjzl_load_env() {
    local source_file="" line key val
    if [ -f "$SJZL_ENV_FILE" ]; then
        source_file="$SJZL_ENV_FILE"
        SJZL_ENV_FROM_TEMPLATE=0
    elif [ -f "$SJZL_ENV_TEMPLATE" ]; then
        source_file="$SJZL_ENV_TEMPLATE"
        SJZL_ENV_FROM_TEMPLATE=1
        sjzl_warn "未找到 ${SJZL_ENV_FILE}，回落模板 ${SJZL_ENV_TEMPLATE}（默认值可直接联调；生产请复制为 .env 后按需修改）"
    else
        SJZL_ENV_SOURCE=""
        sjzl_warn "未找到环境配置文件（${SJZL_ENV_FILE} / ${SJZL_ENV_TEMPLATE}），全部使用脚本内置默认值"
        return 0
    fi

    while IFS= read -r line || [ -n "$line" ]; do
        line="${line%$'\r'}"                       # CRLF 兼容（Windows 编辑器保存的文件）
        case "$line" in
            '' | '#'*) continue ;;
        esac
        case "$line" in
            *=*) ;;
            *) continue ;;
        esac
        key="${line%%=*}"
        val="${line#*=}"
        key="$(printf '%s' "$key" | tr -d '[:space:]')"
        # 去掉值两侧的成对引号，保留内部空格
        case "$val" in
            \"*\") val="${val#\"}"; val="${val%\"}" ;;
            \'*\') val="${val#\'}"; val="${val%\'}" ;;
        esac
        case "$key" in
            '' | [0-9]* | *[!A-Za-z0-9_]*) continue ;;
        esac
        # 调用方显式注入的环境变量优先（printenv 判存在；含空串也算已设置）
        # 不用 ${!key+x}：该形式在 bash 3.2（macOS 自带）语义不一致
        if printenv "$key" >/dev/null 2>&1; then
            continue
        fi
        export "$key=$val"
    done < "$source_file"

    # 供调用方回显环境配置来源（start.sh / 自检使用），lib 内不自用
    # shellcheck disable=SC2034
    SJZL_ENV_SOURCE="$source_file"
    if [ "$SJZL_ENV_FROM_TEMPLATE" -eq 1 ]; then
        sjzl_info "已加载环境配置（模板回落）：$source_file"
    else
        sjzl_info "已加载环境配置：$source_file"
    fi
}

# 超时配置校验（.env 与 CLI 同一口径）：正整数且 >= 1，避免 0s 超时与非数字在算术展开时报 unbound variable。
sjzl_validate_timeout() {
    local label="$1"
    local value="${2:-}"
    case "$value" in
        '' | *[!0-9]*) sjzl_error "$label 只接受正整数秒数，收到：${value:-<空>}"; return 1 ;;
    esac
    if [ "$value" -lt 1 ]; then
        sjzl_error "$label 必须大于 0（收到：${value}）"
        return 1
    fi
    return 0
}

# --------------------------------------------------------------------------- #
# 运行目录 / PID / 日志
# --------------------------------------------------------------------------- #

sjzl_pid_file() { printf '%s/%s.pid' "$SJZL_RUN_DIR" "$1"; }
sjzl_log_file() { printf '%s/%s.log' "$SJZL_RUN_DIR" "$1"; }

# 准备运行目录：创建 + 实测可写（root 下 `test -w` 会假阳性，一律用实测写探针）。
sjzl_prepare_run_dir() {
    if ! mkdir -p "$SJZL_RUN_DIR" 2>/dev/null; then
        sjzl_error "运行目录不可创建：$SJZL_RUN_DIR"
        sjzl_error "请确认目录权限，或通过 SJZL_RUN_DIR 指定可写目录"
        return 1
    fi
    if ! ( : > "$SJZL_RUN_DIR/.write-probe.$$" ) 2>/dev/null; then
        sjzl_error "运行目录不可写：$SJZL_RUN_DIR（PID 与日志无法落盘）"
        sjzl_error "请确认目录权限（例如 chmod u+w \"$SJZL_RUN_DIR\"），或通过 SJZL_RUN_DIR 指定可写目录"
        return 1
    fi
    rm -f "$SJZL_RUN_DIR/.write-probe.$$" 2>/dev/null || true
    return 0
}

sjzl_read_pid() {
    local pidfile
    pidfile="$(sjzl_pid_file "$1")"
    [ -f "$pidfile" ] || return 0
    tr -d '[:space:]' < "$pidfile" 2>/dev/null || true
}

sjzl_remove_pid_file() {
    local pidfile
    pidfile="$(sjzl_pid_file "$1")"
    rm -f "$pidfile" 2>/dev/null || true
}

# PID 存活判定：kill -0 只对真实存在的进程返回成功（数字校验排除脏值）。
sjzl_pid_alive() {
    local pid="${1:-}"
    [ -n "$pid" ] || return 1
    case "$pid" in
        *[!0-9]*) return 1 ;;
    esac
    kill -0 "$pid" 2>/dev/null
}

# --------------------------------------------------------------------------- #
# 端口
# --------------------------------------------------------------------------- #

# 打印监听指定端口的 PID（尽力而为：ss → lsof → netstat，可能为空）。
sjzl_port_pid() {
    local port="$1"
    if command -v ss >/dev/null 2>&1; then
        local out
        out="$(ss -lntp 2>/dev/null | awk -v p="$port" '
            $4 ~ (":" p "$") {
                if (match($0, /pid=[0-9]+/)) {
                    print substr($0, RSTART + 4, RLENGTH - 4)
                    exit
                }
            }')"
        [ -n "$out" ] && { printf '%s\n' "$out"; return 0; }
    fi
    if command -v lsof >/dev/null 2>&1; then
        local lpid
        lpid="$(lsof -nP -iTCP:"$port" -sTCP:LISTEN -t 2>/dev/null | head -n 1)"
        [ -n "$lpid" ] && { printf '%s\n' "$lpid"; return 0; }
    fi
    if command -v netstat >/dev/null 2>&1; then
        netstat -lntp 2>/dev/null | awk -v p="$port" '
            $4 ~ (":" p "$") && $7 ~ /\// {
                split($7, parts, "/")
                if (parts[1] ~ /^[0-9]+$/) { print parts[1]; exit }
            }'
    fi
    return 0
}

# 端口是否被占用：监听态优先；工具缺失时回落 TCP 连接探测（bash /dev/tcp）。
sjzl_port_in_use() {
    local port="$1"
    local pid
    pid="$(sjzl_port_pid "$port")"
    [ -n "$pid" ] && return 0
    if command -v ss >/dev/null 2>&1; then
        ss -lnt 2>/dev/null | awk -v p="$port" '$4 ~ (":" p "$") { found = 1 } END { exit !found }' && return 0
    fi
    if command -v netstat >/dev/null 2>&1; then
        netstat -lnt 2>/dev/null | awk -v p="$port" '$4 ~ (":" p "$") { found = 1 } END { exit !found }' && return 0
    fi
    (exec 3<>"/dev/tcp/127.0.0.1/$port") >/dev/null 2>&1 && { exec 3<&- 2>/dev/null; exec 3>&- 2>/dev/null; return 0; }
    return 1
}

# 端口是否空闲：探测超时即视为空闲（工具缺失时的合理回落）。
sjzl_wait_port() {
    local port="$1"
    local timeout="${2:-$SJZL_START_TIMEOUT}"
    local pid="${3:-}"
    local deadline
    deadline=$(( $(date +%s) + timeout ))
    while [ "$(date +%s)" -lt "$deadline" ]; do
        sjzl_port_in_use "$port" && return 0
        if [ -n "$pid" ] && ! sjzl_pid_alive "$pid"; then
            return 2
        fi
        sleep 1
    done
    return 1
}

# --------------------------------------------------------------------------- #
# HTTP 健康检查
# --------------------------------------------------------------------------- #

sjzl_http_ok() {
    local url="$1"
    local timeout="${2:-5}"
    if command -v curl >/dev/null 2>&1; then
        local code
        code="$(curl -s -o /dev/null -w '%{http_code}' --max-time "$timeout" "$url" 2>/dev/null || true)"
        case "$code" in
            2* | 3*) return 0 ;;
            *) return 1 ;;
        esac
    fi
    if command -v wget >/dev/null 2>&1; then
        wget -q -O /dev/null --timeout="$timeout" --tries=1 "$url" >/dev/null 2>&1 && return 0
        return 1
    fi
    if command -v python3 >/dev/null 2>&1; then
        python3 - "$url" "$timeout" <<'PY' >/dev/null 2>&1 && return 0
import sys
import urllib.request

url = sys.argv[1]
timeout = float(sys.argv[2])
try:
    with urllib.request.urlopen(url, timeout=timeout) as resp:
        sys.exit(0 if 200 <= resp.status < 400 else 1)
except Exception:
    sys.exit(1)
PY
        return 1
    fi
    sjzl_warn "curl / wget / python3 均不可用，无法做 HTTP 健康检查"
    return 1
}

# 健康轮询：0=就绪；1=超时；2=进程已退出。
sjzl_wait_health() {
    local url="$1"
    local timeout="${2:-$SJZL_HEALTH_TIMEOUT}"
    local pid="${3:-}"
    local deadline
    deadline=$(( $(date +%s) + timeout ))
    while [ "$(date +%s)" -lt "$deadline" ]; do
        sjzl_http_ok "$url" && return 0
        if [ -n "$pid" ] && ! sjzl_pid_alive "$pid"; then
            return 2
        fi
        sleep "$SJZL_HEALTH_INTERVAL"
    done
    return 1
}

# --------------------------------------------------------------------------- #
# 进程拉起 / 停止（PID + 存活态双判定，保证幂等）
# --------------------------------------------------------------------------- #

# 后台拉起长驻进程：独立进程组（setsid）+ 日志落盘 + 记录 PID。
sjzl_spawn() {
    local name="$1"
    local cmd="$2"
    local dir="$3"
    local pidfile log pid

    if [ ! -d "$dir" ]; then
        sjzl_error "$name: 工作目录不存在：$dir"
        return 1
    fi
    pidfile="$(sjzl_pid_file "$name")"
    log="$(sjzl_log_file "$name")"
    if ! : > "$log" 2>/dev/null; then
        sjzl_error "$name: 日志文件不可写：$log"
        return 1
    fi

    if command -v setsid >/dev/null 2>&1; then
        ( cd "$dir" && setsid bash -c "$cmd" >>"$log" 2>&1 </dev/null & echo $! > "$pidfile" )
    else
        ( cd "$dir" && nohup bash -c "$cmd" >>"$log" 2>&1 </dev/null & echo $! > "$pidfile" )
    fi

    pid="$(cat "$pidfile" 2>/dev/null || true)"
    if [ -z "$pid" ]; then
        sjzl_error "$name: 记录 PID 失败（${pidfile} 不可写）"
        return 1
    fi
    sjzl_info "$name: 已后台启动，PID=${pid}，日志=${log}"
    return 0
}

# 组件是否已在运行：PID 存活 **且** 端口可连接，两者同时成立才算（防「假启动」）。
sjzl_component_running() {
    local name="$1"
    local port="$2"
    local pid
    pid="$(sjzl_read_pid "$name")"
    sjzl_pid_alive "$pid" || return 1
    sjzl_port_in_use "$port"
}

# 输出进程及其全部后代（含自身，深度优先）。ps 不支持 --ppid 时只输出自身。
sjzl_process_tree() {
    local root="$1"
    printf '%s\n' "$root"
    ps -o pid= --ppid "$root" >/dev/null 2>&1 || return 0
    local kids kid
    kids="$(ps -o pid= --ppid "$root" 2>/dev/null | tr -d ' ')"
    for kid in $kids; do
        [ -n "$kid" ] || continue
        sjzl_process_tree "$kid"
    done
}

# 停止单个组件：SIGTERM 整棵进程树 → 等待 → SIGKILL 存活者 → 端口兜底回收 → 清理 PID 文件。
# 无 PID 文件即跳过（幂等）。传入端口时，若停止后端口仍被监听，回收该端口上的孤儿进程。
sjzl_stop_component() {
    local name="$1"
    local port="${2:-}"
    local pidfile pid pgid i=0
    local pids p

    pidfile="$(sjzl_pid_file "$name")"
    pid="$(cat "$pidfile" 2>/dev/null | tr -d '[:space:]' || true)"

    if [ -z "$pid" ]; then
        # 无 PID 文件 = 无归属证据：端口上的监听进程可能属于其它程序，不做兜底回收，避免误杀外部进程。
        sjzl_info "$name: 未运行（无 PID 文件），跳过"
        return 0
    fi
    if ! sjzl_pid_alive "$pid"; then
        # 残留 PID = 记录进程已消失，此时端口上的监听者无法证明属于本脚本启动的进程树；
        # 不做端口回收，避免 PID 被复用或外部进程占用时误杀无关服务。
        sjzl_info "$name: PID ${pid} 已不存在（残留 PID 文件），清理"
        sjzl_remove_pid_file "$name"
        if [ -n "$port" ] && sjzl_port_in_use "$port"; then
            sjzl_warn "$name: 端口 ${port} 仍被占用，但残留 PID 已失效、无进程树归属证据，跳过回收（避免误杀外部进程）"
        fi
        return 0
    fi

    pids="$(sjzl_process_tree "$pid" 2>/dev/null | tr -d ' ')"
    pgid="$(ps -o pgid= -p "$pid" 2>/dev/null | tr -d '[:space:]' || true)"
    sjzl_info "$name: 停止 PID ${pid}（进程树 ${pids//$'\n'/ }；进程组 ${pgid:-无}）"

    # ① 组长可整组回收（setsid 启动时 pgid == pid），② 同时逐 pid 终止整棵树
    #    （容器/受限 PID 命名空间下 ps 的 pgid 可能不可读，只靠整组会漏掉子进程）
    if [ -n "$pgid" ] && [ "$pgid" = "$pid" ]; then
        kill -TERM -"$pid" 2>/dev/null || true
    fi
    for p in $pids; do
        kill -TERM "$p" 2>/dev/null || true
    done

    while [ "$i" -lt "$SJZL_STOP_TIMEOUT" ]; do
        sjzl_pid_alive "$pid" || break
        sleep 1
        i=$((i + 1))
    done

    for p in $pids; do
        if sjzl_pid_alive "$p"; then
            sjzl_warn "$name: ${SJZL_STOP_TIMEOUT}s 内未退出，强制终止 PID ${p}"
            kill -KILL "$p" 2>/dev/null || true
        fi
    done
    if [ -n "$pgid" ] && [ "$pgid" = "$pid" ]; then
        kill -KILL -"$pid" 2>/dev/null || true
    fi
    sleep 1

    if sjzl_pid_alive "$pid"; then
        sjzl_error "$name: 强制终止后根进程仍存活（PID ${pid}），请人工检查"
        sjzl_remove_pid_file "$name"
        return 1
    fi

    sjzl_remove_pid_file "$name"
    sjzl_reclaim_port "$name" "$port" "$pids"
    sjzl_info "$name: 已停止"
    return 0
}

# 端口兜底回收：停止本脚本启动（有 PID 文件归属）的组件后，若端口仍被**其进程树内**的子进程残留监听，回收该监听进程。
# 必须传入停止前抓取的进程树 PID 列表（$3）；端口监听 PID 不在列表内即视为外部进程，只告警并跳过。
# 无进程树归属证据（未传 $3）时一律不回收，避免误杀外部监听进程。
sjzl_reclaim_port() {
    local name="$1"
    local port="${2:-}"
    local owned="${3:-}"
    local o_pid i=0
    [ -n "$port" ] || return 0
    sjzl_port_in_use "$port" || return 0
    o_pid="$(sjzl_port_pid "$port")"
    if [ -z "$o_pid" ]; then
        sjzl_warn "$name: 端口 ${port} 仍被占用，但无法解析占用进程，请人工检查"
        return 0
    fi
    if [ -z "$owned" ] || ! printf '%s\n' "$owned" | grep -qx "$o_pid" 2>/dev/null; then
        sjzl_warn "$name: 端口 ${port} 被 PID ${o_pid} 监听，但无法确认属于本次启动的进程树，跳过回收（避免误杀外部进程）"
        return 0
    fi
    sjzl_warn "$name: 端口 ${port} 仍被 PID ${o_pid} 监听（子进程残留），强制回收"
    kill -TERM "$o_pid" 2>/dev/null || true
    while [ "$i" -lt 3 ]; do
        sjzl_pid_alive "$o_pid" || break
        sleep 1
        i=$((i + 1))
    done
    sjzl_pid_alive "$o_pid" && kill -KILL "$o_pid" 2>/dev/null || true
    sjzl_pid_alive "$o_pid" && sjzl_warn "$name: 端口 ${port} 的监听进程 ${o_pid} 仍未退出" || true
    return 0
}

# --------------------------------------------------------------------------- #
# 端口映射（沿用既有约定，不新增端口体系）
# --------------------------------------------------------------------------- #

sjzl_db_port() { printf '%s' "${SJZL_DB_PORT:-5432}"; }
sjzl_algo_port() { printf '%s' "${SJZL_ALGO_PORT:-8080}"; }
sjzl_platform_port() { printf '%s' "${SJZL_PLATFORM_PORT:-8081}"; }
sjzl_web_port() { printf '%s' "${SJZL_WEB_PORT:-5173}"; }

sjzl_algo_health_url() { printf 'http://127.0.0.1:%s/health' "$(sjzl_algo_port)"; }
sjzl_platform_health_url() { printf 'http://127.0.0.1:%s/api/v1/health' "$(sjzl_platform_port)"; }
# web 健康检查用 localhost：Vite 默认绑定 localhost（可能解析到 ::1），127.0.0.1 不一定可达
sjzl_web_health_url() { printf 'http://localhost:%s/' "$(sjzl_web_port)"; }

# 组件名 → 端口（停止与兜底回收用）
sjzl_component_port() {
    case "$1" in
        algo) sjzl_algo_port ;;
        platform) sjzl_platform_port ;;
        web) sjzl_web_port ;;
        *) printf '' ;;
    esac
}

# 组件启动顺序（依赖方向）：algo → platform → web；停止时反向（web → platform → algo）