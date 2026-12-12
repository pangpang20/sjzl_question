#!/usr/bin/env bash
# 一键停止（非容器化）：web → platform → algo（启动的反向顺序）
#
# 用法：./stop.sh [--help]
# 幂等：无 PID 文件即跳过；残留 PID 文件自动清理；重复执行不报错。
# 不停止 PostgreSQL（宿主机服务，非本脚本拉起）。

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=deploy/scripts/lib.sh
source "$SCRIPT_DIR/deploy/scripts/lib.sh"

SJZL_ROOT_DIR="$SCRIPT_DIR"

usage() {
    cat <<'EOF'
用法：./stop.sh [选项]

按启动的反向顺序停止：web → platform → algo。

选项：
  -h, --help    显示本帮助

说明：
  - 幂等：无 PID 文件即跳过，重复执行不报错
  - 残留 PID 文件（进程已消失）自动清理
  - PostgreSQL 为宿主机服务，不由本脚本停止

排障：日志在 deploy/run/*.log
EOF
}

while [ $# -gt 0 ]; do
    case "$1" in
        -h | --help)
            usage
            exit 0
            ;;
        *)
            sjzl_error "未知参数：$1"
            usage >&2
            exit 2
            ;;
    esac
done

# 读取 deploy/.env（若存在）以获知组件端口，停止后做端口兜底回收
sjzl_load_env || true

sjzl_say "== sjzl_question 一键停止 =="

if [ ! -d "$SJZL_RUN_DIR" ]; then
    sjzl_info "运行目录不存在：$SJZL_RUN_DIR → 视为未启动"
    sjzl_say "未发现运行态记录，无需停止（幂等）。"
    exit 0
fi

FAILED=0
# 反向顺序：web → platform → algo
sjzl_stop_component web "$(sjzl_web_port)" || FAILED=1
sjzl_stop_component platform "$(sjzl_platform_port)" || FAILED=1
sjzl_stop_component algo "$(sjzl_algo_port)" || FAILED=1

sjzl_say ""
if [ "$FAILED" -eq 0 ]; then
    sjzl_say "== 停止完成（web / platform / algo 均已停止） =="
    exit 0
fi
sjzl_say "== 部分组件停止失败，请按上方提示人工检查 =="
exit 1