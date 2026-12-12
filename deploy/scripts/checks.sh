#!/usr/bin/env bash
# deploy/scripts/checks.sh — 一键启动前置自检（命令存在性 / 端口占用 / PostgreSQL 探活）
#
# 依赖 lib.sh 的日志与端口函数；单独 source 时自动引入同目录 lib.sh。
# 每个 sjzl_check_* 函数在失败时已输出「现象 + 可操作提示」，调用方只负责退出非 0。

if ! declare -F sjzl_info >/dev/null 2>&1; then
    __sjzl_checks_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
    # shellcheck source=deploy/scripts/lib.sh
    . "$__sjzl_checks_dir/lib.sh"
fi

#: 前置依赖命令（自检通过 SJZL_REQUIRED_CMDS 覆盖，仅测试使用）
SJZL_REQUIRED_CMDS="${SJZL_REQUIRED_CMDS:-python3 java mvn node npm psql}"

# 缺失命令的可操作提示（安装指引按平台给出，避免用户只看到「命令不存在」）。
sjzl_cmd_hint() {
    case "$1" in
        python3)
            sjzl_say "  python3（Python 3.11+）"
            sjzl_say "    Debian/Ubuntu: sudo apt install -y python3 python3-venv"
            sjzl_say "    macOS:         brew install python@3.11"
            sjzl_say "    Windows:       https://www.python.org/downloads/ （勾选 Add python.exe to PATH）"
            ;;
        java)
            sjzl_say "  java（JDK 17+，平台层 Spring Boot 3 要求）"
            sjzl_say "    Debian/Ubuntu: sudo apt install -y openjdk-17-jdk"
            sjzl_say "    macOS:         brew install openjdk@17"
            sjzl_say "    Windows:       安装 Temurin/Oracle JDK 17 并配置 JAVA_HOME"
            ;;
        mvn)
            sjzl_say "  mvn（Maven 3.9+）"
            sjzl_say "    Debian/Ubuntu: sudo apt install -y maven"
            sjzl_say "    macOS:         brew install maven"
            sjzl_say "    Windows:       下载 Apache Maven 解压后把 bin 加入 PATH"
            ;;
        node | npm)
            sjzl_say "  node / npm（Node.js 18+，含 npm）"
            sjzl_say "    Debian/Ubuntu: curl -fsSL https://deb.nodesource.com/setup_20.x | sudo -E bash - && sudo apt install -y nodejs"
            sjzl_say "    macOS:         brew install node"
            sjzl_say "    Windows:       https://nodejs.org/ （LTS 安装包自带 npm）"
            ;;
        psql)
            sjzl_say "  psql（PostgreSQL 客户端；非容器化部署需要宿主机本地 PostgreSQL）"
            sjzl_say "    Debian/Ubuntu: sudo apt install -y postgresql postgresql-client"
            sjzl_say "    macOS:         brew install postgresql@16 && brew services start postgresql@16"
            sjzl_say "    Windows:       安装 PostgreSQL 官方安装包，并把 bin 目录加入 PATH"
            sjzl_say "    可选：若已有 Docker，可改用 cd deploy && docker compose up -d postgres"
            ;;
        *)
            sjzl_say "  $1（请安装后重试）"
            ;;
    esac
}

# 命令存在性自检：任一缺失即汇总输出并返回 1（不静默失败）。
sjzl_check_commands() {
    local cmd missing=0
    for cmd in $SJZL_REQUIRED_CMDS; do
        if command -v "$cmd" >/dev/null 2>&1; then
            continue
        fi
        if [ "$missing" -eq 0 ]; then
            sjzl_error "缺少启动所需的命令，无法继续："
        fi
        missing=$((missing + 1))
        sjzl_cmd_hint "$cmd"
    done
    if [ "$missing" -gt 0 ]; then
        sjzl_error "共 ${missing} 个命令缺失。安装后重新执行 ./start.sh 即可。"
        return 1
    fi
    sjzl_info "命令自检通过（$SJZL_REQUIRED_CMDS）"
    return 0
}

# JDK 版本自检：平台层 Spring Boot 3 需要 17+，低于版本给出可操作提示。
# 门限可由 SJZL_JAVA_MIN_MAJOR 覆盖（默认 17）；仅在特殊环境（如已改造平台层）才应下调。
sjzl_check_java_version() {
    local min_major="${1:-${SJZL_JAVA_MIN_MAJOR:-17}}"
    local raw major
    command -v java >/dev/null 2>&1 || return 0
    raw="$(java -version 2>&1 | awk -F'"' '/version/ {print $2; exit}')"
    if [ -z "$raw" ]; then
        sjzl_warn "无法解析 java 版本（java -version 无输出），跳过 JDK 版本校验"
        return 0
    fi
    case "$raw" in
        1.*) major="$(printf '%s' "$raw" | cut -d. -f2)" ;;
        *) major="$(printf '%s' "$raw" | cut -d. -f1)" ;;
    esac
    case "$major" in
        '' | *[!0-9]*)
            sjzl_warn "无法解析 java 版本号：${raw}，跳过 JDK 版本校验"
            return 0
            ;;
    esac
    if [ "$major" -lt "$min_major" ]; then
        sjzl_error "JDK 版本过低：当前 ${raw}，平台层需要 JDK ${min_major}+"
        sjzl_cmd_hint java
        return 1
    fi
    sjzl_info "JDK 版本自检通过（${raw}）"
    return 0
}

# 端口占用自检：入参为 "name:port" 列表；属本脚本负责且已在运行的组件跳过（幂等）。
# 占用时输出可读错误与释放方式，返回 1。
sjzl_check_ports() {
    local spec name port pid
    local failed=0
    for spec in "$@"; do
        name="${spec%%:*}"
        port="${spec##*:}"
        sjzl_port_in_use "$port" || continue
        pid="$(sjzl_port_pid "$port")"
        if sjzl_component_running "$name" "$port"; then
            sjzl_info "${name}: 端口 ${port} 由本脚本已启动的进程占用（PID ${pid}），将跳过启动"
            continue
        fi
        failed=$((failed + 1))
        sjzl_error "端口 ${port} 已被占用（${name} 无法启动）${pid:+，占用进程 PID ${pid}}"
        sjzl_say "    释放方式：停止占用该端口的进程（kill ${pid:-<PID>}），或改用其他端口："
        case "$name" in
            algo) sjzl_say "      SJZL_ALGO_PORT=<端口> ./start.sh" ;;
            platform) sjzl_say "      SJZL_PLATFORM_PORT=<端口> ./start.sh" ;;
            web) sjzl_say "      SJZL_WEB_PORT=<端口> ./start.sh" ;;
            db) sjzl_say "      SJZL_DB_PORT=<端口> ./start.sh" ;;
            *) sjzl_say "      参见 ./start.sh --help" ;;
        esac
    done
    if [ "$failed" -gt 0 ]; then
        sjzl_error "共 ${failed} 个端口被占用，已中止（未拉起任何服务）。"
        return 1
    fi
    sjzl_info "端口自检通过"
    return 0
}

# PostgreSQL 探活：pg_isready 优先，缺失回落 TCP 连接探测；失败给出本地库启动提示。
sjzl_check_postgres() {
    local host="${SJZL_DB_HOST:-127.0.0.1}"
    local port user db

    port="$(sjzl_db_port)"
    user="${SJZL_DB_USER:-sjzl}"
    db="${SJZL_DB_NAME:-sjzl}"

    # 测试 seam：外部注入探活命令时以其结果为准（默认不设置，走真实探测）
    if [ -n "${SJZL_DB_PROBE_CMD:-}" ]; then
        if bash -c "$SJZL_DB_PROBE_CMD" >/dev/null 2>&1; then
            sjzl_info "PostgreSQL 探活通过（SJZL_DB_PROBE_CMD）"
            return 0
        fi
        sjzl_error "PostgreSQL 不可用（SJZL_DB_PROBE_CMD 返回非 0）：${host}:${port}"
        return 1
    fi

    if command -v pg_isready >/dev/null 2>&1; then
        if pg_isready -h "$host" -p "$port" -U "$user" -d "$db" >/dev/null 2>&1; then
            sjzl_info "PostgreSQL 就绪：${host}:${port}（pg_isready）"
            return 0
        fi
    elif (exec 3<>"/dev/tcp/${host}/${port}") >/dev/null 2>&1; then
        exec 3<&- 2>/dev/null || true
        exec 3>&- 2>/dev/null || true
        sjzl_info "PostgreSQL 端口可连接：${host}:${port}（TCP 探测，未使用 pg_isready）"
        return 0
    fi

    sjzl_error "PostgreSQL 未就绪：${host}:${port}（库名 ${db}，用户 ${user}）"
    sjzl_say "    启动本地 PostgreSQL 后再执行 ./start.sh："
    sjzl_say "      Debian/Ubuntu: sudo systemctl start postgresql"
    sjzl_say "      macOS:         brew services start postgresql@16"
    sjzl_say "      Windows:       services.msc 中启动 postgresql-x64-16 服务"
    sjzl_say "    首次使用还需建库建用户（示例）："
    sjzl_say "      sudo -u postgres psql -c \"CREATE USER ${user} PASSWORD '<口令>'\""
    sjzl_say "      sudo -u postgres psql -c \"CREATE DATABASE ${db} OWNER ${user}\""
    sjzl_say "    仅联调可用容器库（需 Docker）：cd deploy && docker compose up -d postgres"
    sjzl_say "    连接参数可用 SJZL_DB_HOST / SJZL_DB_PORT / SJZL_DB_NAME / SJZL_DB_USER 覆盖"
    return 1
}