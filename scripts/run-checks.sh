#!/usr/bin/env bash
# 三端本地/CI 统一门禁：依次执行「算法层 pytest / 平台层 mvn test / 前端 vitest+build」，
# 汇总失败；任一端失败即返回非零。用于本地自测，也可在 CI 中作为单一入口调用。
#
# 用法：bash scripts/run-checks.sh [algo|platform|web ...]
#   不带参数时执行全部三端；带参数时只执行指定端（便于分端调试）。

set -uo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
FAILED=0

run_step() {
    local name="$1"
    shift
    echo "==> [${name}] $*"
    if "$@"; then
        echo "==> [${name}] OK"
    else
        echo "==> [${name}] FAILED" >&2
        FAILED=1
    fi
}

run_algo() {
    ( cd "${ROOT}/algo" && PYTHONPATH=. python3 -m pytest -q )
}

run_platform() {
    ( cd "${ROOT}/platform" && mvn -B -q test )
}

run_web() {
    ( cd "${ROOT}/web" && npm ci && npm run test && npm run build )
}

if [ "$#" -eq 0 ]; then
    set -- algo platform web
fi

for target in "$@"; do
    case "${target}" in
        algo) run_step algo run_algo ;;
        platform) run_step platform run_platform ;;
        web) run_step web run_web ;;
        *) echo "未知目标: ${target}（可选：algo / platform / web）" >&2; FAILED=1 ;;
    esac
done

if [ "${FAILED}" -ne 0 ]; then
    echo "==> 三端检查未全部通过" >&2
else
    echo "==> 三端检查全部通过"
fi
exit "${FAILED}"