#!/usr/bin/env bash
# deploy/tests/start_script_selftest.sh — 一键启停脚本自检
#
# 覆盖（对应 Issue #12 验收清单）：
#   1. 语法门禁              bash -n 全部脚本
#   2. 依赖缺失              PATH 屏蔽 psql/pg_isready → PostgreSQL 安装提示 + 非 0 退出
#   3. 端口占用              预占 8080 等价端口 → 可读错误 + 不拉起后续服务
#   4. 幂等启动              连跑两次 start.sh → PID 不重复、无重复进程
#   5. 幂等停止              无 PID 时 stop.sh 退出 0；连跑两次 stop.sh 均 0
#   6. 环境配置回落模板      deploy/.env 缺失 → 回落 .env.example 并告警
#   6b/6c. 停止不误杀         无 PID / 残留 PID + 外部占端口 → 跳过端口回收
#   7. 运行目录不可写        deploy/run 不可创建 → 可读错误 + 非 0
#   8. 健康轮询超时          端口已监听但健康接口非 2xx → 超时报错 + 清理残留
#   9. 启动中途失败清理      后续组件启动失败 → 已拉起组件被回收
#  10. 平台等价性静态门禁    Windows 批处理存在、含关键步骤、无 PowerShell 依赖
#  10b. 结构化静态门禁       start.bat 启动命令路径解析（不得 algo\algo）+ 残留 PID/进程先清理再启动
#   3b/3c. 超时配置          --timeout 优先级；.env 非法值（0/非数字）可读报错
#
# 纪律：所有启动动作一律「起 → 轮询 → 停」一次性验证，禁止前台常驻；
#       三端启动命令用 deploy/tests/stub_service.py 桩服务替换（seam：SJZL_*_CMD），
#       数据库探活用 SJZL_DB_PROBE_CMD 注入，不依赖真实 PostgreSQL / JDK / npm 依赖。

set -uo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
TESTS_DIR="$ROOT/deploy/tests"
PY="$(command -v python3 || true)"
WORK="$(mktemp -d "${TMPDIR:-/tmp}/sjzl-selftest.XXXXXX")" || {
    echo "无法创建临时目录" >&2
    exit 1
}

P_ALGO=18180
P_PLATFORM=18181
P_WEB=18183

PASS=0
FAIL=0

cleanup() {
    # 用被测脚本自身的停止能力收尾，再兜底回收测试端口上的监听进程
    ( cd "$ROOT" && SJZL_RUN_DIR="$WORK/run" bash ./stop.sh >/dev/null 2>&1 ) || true
    for port in "$P_ALGO" "$P_PLATFORM" "$P_WEB"; do
        local pid
        pid="$(ss -lntp 2>/dev/null | awk -v p=":$port" '$4 ~ (p "$") {
            if (match($0, /pid=[0-9]+/)) { print substr($0, RSTART + 4, RLENGTH - 4); exit }
        }')"
        [ -n "$pid" ] && kill -KILL "$pid" 2>/dev/null
    done
}
trap cleanup EXIT

ok() { PASS=$((PASS + 1)); printf '  [PASS] %s\n' "$*"; }
bad() { FAIL=$((FAIL + 1)); printf '  [FAIL] %s\n' "$*"; }

assert_rc() {
    local got="$1" want="$2" desc="$3"
    if [ "$got" = "$want" ]; then ok "$desc"; else bad "$desc（期望退出码 $want，实际 $got）"; fi
}

assert_contains() {
    local file="$1" pattern="$2" desc="$3"
    if grep -qF -- "$pattern" "$file" 2>/dev/null; then
        ok "$desc"
    else
        bad "$desc（未命中「$pattern」）"
    fi
}

clear_run_dir() {
    # 只清理测试用运行目录内的 PID/日志文件，不做递归强制删除
    if [ -d "$SJZL_RUN_DIR" ]; then
        find "$SJZL_RUN_DIR" -maxdepth 1 -type f -name '*.pid' -delete 2>/dev/null
        find "$SJZL_RUN_DIR" -maxdepth 1 -type f -name '*.log' -delete 2>/dev/null
    fi
}

listener_count() {
    local port="$1"
    ss -lnt 2>/dev/null | awk -v p=":$port" '$4 ~ (p "$") { n++ } END { print n + 0 }'
}

run_start() {
    local label="$1"
    shift
    ( cd "$ROOT" && "$@" ) >"$WORK/${label}.out" 2>&1
    echo $?
}

run_stop() {
    local label="$1"
    shift
    ( cd "$ROOT" && "$@" ) >"$WORK/${label}.out" 2>&1
    echo $?
}

# --------------------------------------------------------------------------- #
# 公共运行环境（seam 注入，不改动仓库内真实配置）
# --------------------------------------------------------------------------- #
export SJZL_ALGO_PORT="$P_ALGO"
export SJZL_PLATFORM_PORT="$P_PLATFORM"
export SJZL_WEB_PORT="$P_WEB"
export SJZL_DB_PROBE_CMD=true
export SJZL_RUN_DIR="$WORK/run"
export SJZL_ENV_FILE="$WORK/.env.absent"
export SJZL_ENV_TEMPLATE="$ROOT/deploy/.env.example"
export SJZL_START_TIMEOUT=15
export SJZL_HEALTH_TIMEOUT=15
export SJZL_HEALTH_INTERVAL=1
export SJZL_STOP_TIMEOUT=5
# 自检 hermetic：仅要求桩服务真正需要的命令（python3），不再依赖宿主机 mvn/node/psql；
# JDK 版本门禁由 2b 用假 java 桩单独验证，故流程用例把门限降到 1（任意版本均通过）。
export SJZL_REQUIRED_CMDS="python3"
export SJZL_JAVA_MIN_MAJOR=1
export SJZL_ALGO_CMD="$PY $TESTS_DIR/stub_service.py $P_ALGO"
export SJZL_PLATFORM_CMD="$PY $TESTS_DIR/stub_service.py $P_PLATFORM"
export SJZL_WEB_CMD="$PY $TESTS_DIR/stub_service.py $P_WEB"

echo "== 一键启停脚本自检（工作目录：$WORK） =="

if [ -z "$PY" ]; then
    echo "  [FAIL] 环境缺少 python3，无法运行桩服务，自检中止" >&2
    exit 1
fi

# --------------------------------------------------------------------------- #
# 1. 语法门禁
# --------------------------------------------------------------------------- #
echo "-- 1. 语法门禁"
syntax_fail=0
for f in start.sh stop.sh deploy/scripts/lib.sh deploy/scripts/checks.sh deploy/tests/start_script_selftest.sh; do
    if ! bash -n "$ROOT/$f" 2>"$WORK/syntax.err"; then
        syntax_fail=$((syntax_fail + 1))
        bad "bash -n $f 失败：$(head -n 2 "$WORK/syntax.err" | tr '\n' ' ')"
    fi
done
[ "$syntax_fail" -eq 0 ] && ok "bash -n 门禁通过（start.sh / stop.sh / deploy/scripts/*.sh）"

# --------------------------------------------------------------------------- #
# 2. 依赖缺失：PATH 屏蔽 psql / pg_isready
# --------------------------------------------------------------------------- #
echo "-- 2. 依赖缺失提示"
BIN_MIN="$WORK/bin-min"
mkdir -p "$BIN_MIN"
# 除 psql / pg_isready 外的依赖命令全部补齐，使缺失项**只有** PostgreSQL 客户端
for tool in bash sh env date mkdir rm cat tr cut awk sed grep head tail sleep ps ss netstat lsof curl dirname basename touch chmod \
            python3 java mvn node npm; do
    src="$(command -v "$tool" 2>/dev/null || true)"
    [ -n "$src" ] && ln -sf "$src" "$BIN_MIN/$tool"
done
# 只要求 psql：该用例只验证「PostgreSQL 客户端缺失」这一路径，隔离宿主机是否有 mvn/node 等
rc="$(run_start missing_deps env SJZL_REQUIRED_CMDS="psql" PATH="$BIN_MIN" bash ./start.sh)"
assert_rc "$rc" 1 "缺少 psql/pg_isready 时退出码为 1"
assert_contains "$WORK/missing_deps.out" "PostgreSQL 客户端" "缺失时输出 PostgreSQL 安装提示"
assert_contains "$WORK/missing_deps.out" "sudo apt install -y postgresql" "提示含可执行的安装命令"
[ ! -f "$SJZL_RUN_DIR/algo.pid" ] && ok "依赖缺失时未拉起任何服务" || bad "依赖缺失却写入了 PID 文件"

# --------------------------------------------------------------------------- #
# 2b. JDK 版本门禁（用假 java 桩固定版本，不依赖宿主机 JDK 版本）
# --------------------------------------------------------------------------- #
echo "-- 2b. JDK 版本门禁"
BIN_JAVA="$WORK/bin-java"
mkdir -p "$BIN_JAVA"
cat >"$BIN_JAVA/java" <<'STUB'
#!/usr/bin/env bash
if [ "$1" = "-version" ]; then
    echo 'openjdk version "1.8.0_402"' >&2
    echo 'OpenJDK Runtime Environment (stub)' >&2
    exit 0
fi
exit 0
STUB
chmod +x "$BIN_JAVA/java"
rc="$(run_start java_version env SJZL_REQUIRED_CMDS="python3" PATH="$BIN_JAVA:$PATH" SJZL_JAVA_MIN_MAJOR=99 bash ./start.sh)"
assert_rc "$rc" 1 "JDK 版本低于门限时退出码为 1"
assert_contains "$WORK/java_version.out" "JDK 版本过低" "输出 JDK 版本不足的可读错误"

# --------------------------------------------------------------------------- #
# 3. 端口占用
# --------------------------------------------------------------------------- #
echo "-- 3. 端口占用"
"$PY" "$TESTS_DIR/stub_service.py" "$P_ALGO" >/dev/null 2>&1 &
OCCUPY_PID=$!
for _ in 1 2 3 4 5 6 7 8 9 10; do
    [ "$(listener_count "$P_ALGO")" -gt 0 ] && break
    sleep 0.2
done
rc="$(run_start port_busy bash ./start.sh)"
assert_rc "$rc" 1 "端口被占用时退出码为 1"
assert_contains "$WORK/port_busy.out" "端口 ${P_ALGO} 已被占用" "输出可读的端口占用错误"
[ ! -f "$SJZL_RUN_DIR/platform.pid" ] && ok "端口占用时未拉起后续服务" || bad "端口占用却拉起了后续服务"
kill -KILL "$OCCUPY_PID" 2>/dev/null
wait "$OCCUPY_PID" 2>/dev/null
[ "$(listener_count "$P_ALGO")" -eq 0 ] && ok "预占端口已释放" || bad "预占端口未释放"

# --------------------------------------------------------------------------- #
# 3b. --timeout 优先级：CLI 传参 > deploy/.env > 模板
#     用 .env 写入非法超时 0 制造「若被 CLI 覆盖则应成功、反之必失败」的判定点。
# --------------------------------------------------------------------------- #
echo "-- 3b. --timeout 优先级"
ENV_TIMEOUT="$WORK/.env.timeout"
printf 'SJZL_START_TIMEOUT=0\nSJZL_HEALTH_TIMEOUT=0\n' >"$ENV_TIMEOUT"
rc="$(run_start timeout_precedence env -u SJZL_START_TIMEOUT -u SJZL_HEALTH_TIMEOUT \
    SJZL_ENV_FILE="$ENV_TIMEOUT" bash ./start.sh --timeout 15)"
assert_rc "$rc" 0 "--timeout 覆盖 .env 的超时配置时启动成功"
assert_contains "$WORK/timeout_precedence.out" "启动完成" "CLI --timeout 生效后正常完成启动"
rc="$(run_stop stop_after_timeout bash ./stop.sh)"
assert_rc "$rc" 0 "--timeout 用例收尾停止成功"

# --------------------------------------------------------------------------- #
# 3c. .env 超时非法值：与 CLI 同一口径给出可读错误，不出现算术 unbound variable
#     非数字 → 「只接受正整数秒数」；0 → 「必须大于 0」；均退出 1 且不拉起服务。
# --------------------------------------------------------------------------- #
echo "-- 3c. .env 超时非法值校验"
ENV_BAD="$WORK/.env.timeout-bad"
printf 'SJZL_START_TIMEOUT=abc\nSJZL_HEALTH_TIMEOUT=abc\n' >"$ENV_BAD"
rc="$(run_start timeout_env_nonnumeric env -u SJZL_START_TIMEOUT -u SJZL_HEALTH_TIMEOUT \
    SJZL_ENV_FILE="$ENV_BAD" bash ./start.sh)"
assert_rc "$rc" 1 ".env 非数字超时退出码为 1"
assert_contains "$WORK/timeout_env_nonnumeric.out" "只接受正整数秒数" ".env 非数字超时给出可读错误（非 unbound variable）"
printf 'SJZL_START_TIMEOUT=0\nSJZL_HEALTH_TIMEOUT=0\n' >"$ENV_BAD"
rc="$(run_start timeout_env_zero env -u SJZL_START_TIMEOUT -u SJZL_HEALTH_TIMEOUT \
    SJZL_ENV_FILE="$ENV_BAD" bash ./start.sh)"
assert_rc "$rc" 1 ".env 超时为 0 时退出码为 1"
assert_contains "$WORK/timeout_env_zero.out" "必须大于 0" ".env 超时为 0 时给出可读错误（非 0s 超时）"
[ ! -f "$SJZL_RUN_DIR/algo.pid" ] && ok "非法超时配置时未拉起任何服务" || bad "非法超时配置却写入了 PID 文件"

# --------------------------------------------------------------------------- #
# 4. 环境配置回落模板（无 deploy/.env）
# --------------------------------------------------------------------------- #
echo "-- 4. 环境配置回落模板"
rc="$(run_start fallback bash ./start.sh)"
assert_rc "$rc" 0 "模板回落时启动成功"
assert_contains "$WORK/fallback.out" "回落模板" "缺失 .env 时输出模板回落告警"
assert_contains "$WORK/fallback.out" "启动完成" "启动完成后输出汇总"

# --------------------------------------------------------------------------- #
# 5. 幂等启动（紧接着上一步：服务已在运行）
# --------------------------------------------------------------------------- #
echo "-- 5. 幂等启动"
algo_pid_1="$(cat "$SJZL_RUN_DIR/algo.pid" 2>/dev/null)"
platform_pid_1="$(cat "$SJZL_RUN_DIR/platform.pid" 2>/dev/null)"
web_pid_1="$(cat "$SJZL_RUN_DIR/web.pid" 2>/dev/null)"
rc="$(run_start idempotent_start bash ./start.sh)"
assert_rc "$rc" 0 "重复启动退出码为 0"
assert_contains "$WORK/idempotent_start.out" "已在运行" "重复启动识别为已运行并跳过"
[ -n "$algo_pid_1" ] && ok "首次启动记录了 algo PID" || bad "首次启动未记录 algo PID"
[ "$(cat "$SJZL_RUN_DIR/algo.pid" 2>/dev/null)" = "$algo_pid_1" ] &&
    ok "algo PID 未变化（无重复进程）" || bad "algo PID 发生变化（疑似重复拉起）"
[ "$(cat "$SJZL_RUN_DIR/platform.pid" 2>/dev/null)" = "$platform_pid_1" ] &&
    ok "platform PID 未变化（无重复进程）" || bad "platform PID 发生变化（疑似重复拉起）"
[ "$(cat "$SJZL_RUN_DIR/web.pid" 2>/dev/null)" = "$web_pid_1" ] &&
    ok "web PID 未变化（无重复进程）" || bad "web PID 发生变化（疑似重复拉起）"
[ "$(listener_count "$P_ALGO")" -eq 1 ] && ok "algo 端口仅 1 个监听者" || bad "algo 端口监听者数量异常"
[ "$(listener_count "$P_PLATFORM")" -eq 1 ] && ok "platform 端口仅 1 个监听者" || bad "platform 端口监听者数量异常"
[ "$(listener_count "$P_WEB")" -eq 1 ] && ok "web 端口仅 1 个监听者" || bad "web 端口监听者数量异常"

# --------------------------------------------------------------------------- #
# 6. 幂等停止
# --------------------------------------------------------------------------- #
echo "-- 6. 幂等停止"
rc="$(run_stop stop_first bash ./stop.sh)"
assert_rc "$rc" 0 "首次停止退出码为 0"
for port in "$P_ALGO" "$P_PLATFORM" "$P_WEB"; do
    [ "$(listener_count "$port")" -eq 0 ] && ok "端口 $port 已释放" || bad "端口 $port 仍被占用"
done
[ ! -f "$SJZL_RUN_DIR/algo.pid" ] && ok "PID 文件已清理" || bad "PID 文件残留"
rc="$(run_stop stop_again bash ./stop.sh)"
assert_rc "$rc" 0 "无 PID 文件时停止退出码仍为 0（幂等）"
assert_contains "$WORK/stop_again.out" "未运行" "无 PID 文件时提示未运行而非报错"
rc="$(run_stop stop_third bash ./stop.sh)"
assert_rc "$rc" 0 "连续第三次停止仍为 0"

# --------------------------------------------------------------------------- #
# 6b. 无 PID 文件时不得误杀外部监听进程
#     端口兜底回收只应作用于本脚本启动（有 PID 文件归属）的组件；无 PID 文件时
#     端口上的监听进程可能属于其它程序，stop 必须跳过而非强行 kill。
# --------------------------------------------------------------------------- #
echo "-- 6b. 无 PID 文件不误杀外部进程"
clear_run_dir
mkdir -p "$SJZL_RUN_DIR"
"$PY" "$TESTS_DIR/stub_service.py" "$P_ALGO" >/dev/null 2>&1 &
EXTERNAL_PID=$!
for _ in 1 2 3 4 5 6 7 8 9 10; do
    [ "$(listener_count "$P_ALGO")" -gt 0 ] && break
    sleep 0.2
done
rc="$(run_stop stop_no_pid_ext bash ./stop.sh)"
assert_rc "$rc" 0 "无 PID 文件时停止退出码为 0"
if kill -0 "$EXTERNAL_PID" 2>/dev/null; then
    ok "无 PID 文件时未误杀外部监听进程（PID ${EXTERNAL_PID}）"
else
    bad "无 PID 文件时误杀了外部监听进程（PID ${EXTERNAL_PID}）"
fi
[ "$(listener_count "$P_ALGO")" -eq 1 ] && ok "外部占用端口保持不变" || bad "外部占用端口被回收"
kill -KILL "$EXTERNAL_PID" 2>/dev/null
wait "$EXTERNAL_PID" 2>/dev/null
[ "$(listener_count "$P_ALGO")" -eq 0 ] && ok "外部进程已清理（测试收尾）" || bad "外部进程未清理"

# --------------------------------------------------------------------------- #
# 6c. 残留 PID + 外部占端口时不得误杀外部监听进程
#     存在 PID 文件但记录进程已消失，不足以证明端口归属；端口监听 PID 不在记录进程树
#     内时必须告警跳过，不能按端口强行回收。
# --------------------------------------------------------------------------- #
echo "-- 6c. 残留 PID 不误杀外部进程"
clear_run_dir
mkdir -p "$SJZL_RUN_DIR"
"$PY" "$TESTS_DIR/stub_service.py" "$P_ALGO" >/dev/null 2>&1 &
EXTERNAL_PID2=$!
for _ in 1 2 3 4 5 6 7 8 9 10; do
    [ "$(listener_count "$P_ALGO")" -gt 0 ] && break
    sleep 0.2
done
bash -c 'exit 0' &
DEAD_PID=$!
wait "$DEAD_PID" 2>/dev/null
printf '%s\n' "$DEAD_PID" >"$SJZL_RUN_DIR/algo.pid"
rc="$(run_stop stop_stale_pid_ext bash ./stop.sh)"
assert_rc "$rc" 0 "残留 PID + 外部占端口时停止退出码为 0"
assert_contains "$WORK/stop_stale_pid_ext.out" "残留 PID" "识别残留 PID 文件"
if kill -0 "$EXTERNAL_PID2" 2>/dev/null; then
    ok "残留 PID 时未误杀外部监听进程（PID ${EXTERNAL_PID2}）"
else
    bad "残留 PID 时误杀了外部监听进程（PID ${EXTERNAL_PID2}）"
fi
[ "$(listener_count "$P_ALGO")" -eq 1 ] && ok "残留 PID 时外部占用端口保持不变" || bad "残留 PID 时外部占用端口被回收"
[ ! -f "$SJZL_RUN_DIR/algo.pid" ] && ok "残留 PID 文件已清理" || bad "残留 PID 文件未清理"
kill -KILL "$EXTERNAL_PID2" 2>/dev/null
wait "$EXTERNAL_PID2" 2>/dev/null
[ "$(listener_count "$P_ALGO")" -eq 0 ] && ok "残留 PID 用例外部进程已清理（测试收尾）" || bad "残留 PID 用例外部进程未清理"

# --------------------------------------------------------------------------- #
# 7. 运行目录不可写
# --------------------------------------------------------------------------- #
echo "-- 7. 运行目录不可写"
printf 'blocker' >"$WORK/blocker"
rc="$(run_start run_dir_unwritable env SJZL_RUN_DIR="$WORK/blocker/run" bash ./start.sh)"
assert_rc "$rc" 1 "运行目录不可创建时退出码为 1"
assert_contains "$WORK/run_dir_unwritable.out" "运行目录不可创建" "输出可读的运行目录错误"
assert_contains "$WORK/run_dir_unwritable.out" "SJZL_RUN_DIR" "提示可用 SJZL_RUN_DIR 指定可写目录"

# --------------------------------------------------------------------------- #
# 8. 健康轮询超时（端口已监听但健康接口返回 500）
# --------------------------------------------------------------------------- #
echo "-- 8. 健康轮询超时"
clear_run_dir
rc="$(run_start health_timeout env \
    SJZL_HEALTH_TIMEOUT=3 \
    SJZL_ALGO_CMD="$PY $TESTS_DIR/stub_service.py $P_ALGO 500" \
    bash ./start.sh)"
assert_rc "$rc" 1 "健康接口非 2xx 时退出码为 1"
assert_contains "$WORK/health_timeout.out" "健康检查超时" "输出健康检查超时错误"
for port in "$P_ALGO" "$P_PLATFORM" "$P_WEB"; do
    [ "$(listener_count "$port")" -eq 0 ] && ok "健康超时后端口 $port 已回收" || bad "健康超时后端口 $port 仍在监听"
done
[ ! -f "$SJZL_RUN_DIR/algo.pid" ] && ok "健康超时后取消 PID 文件" || bad "健康超时后 PID 文件残留"

# --------------------------------------------------------------------------- #
# 9. 启动中途失败：web 启动即退出 → 已拉起的 algo/platform 必须回收
# --------------------------------------------------------------------------- #
echo "-- 9. 启动中途失败残留清理"
clear_run_dir
rc="$(run_start midway_failure env \
    SJZL_START_TIMEOUT=6 \
    SJZL_WEB_CMD="bash -c 'exit 1'" \
    bash ./start.sh)"
assert_rc "$rc" 1 "后续组件启动失败时退出码为 1"
assert_contains "$WORK/midway_failure.out" "进程已退出" "输出 web 启动失败原因"
assert_contains "$WORK/midway_failure.out" "回滚" "启动失败后执行回滚清理"
[ "$(listener_count "$P_ALGO")" -eq 0 ] && ok "中途失败后 algo 已回收" || bad "中途失败后 algo 仍在监听"
[ "$(listener_count "$P_PLATFORM")" -eq 0 ] && ok "中途失败后 platform 已回收" || bad "中途失败后 platform 仍在监听"
[ ! -f "$SJZL_RUN_DIR/algo.pid" ] && ok "中途失败后 algo PID 文件已清理" || bad "中途失败后 algo PID 文件残留"

# --------------------------------------------------------------------------- #
# 10. Windows 等价性与仓库卫生静态门禁
# --------------------------------------------------------------------------- #
echo "-- 10. 静态门禁"
for f in start.bat stop.bat; do
    [ -s "$ROOT/$f" ] && ok "存在 $f" || bad "缺少 $f"
done
if grep -qi "powershell" "$ROOT/start.bat" "$ROOT/stop.bat" 2>/dev/null; then
    bad "Windows 脚本依赖 PowerShell（AGENTS.md 禁止）"
else
    ok "Windows 脚本未依赖 PowerShell"
fi
assert_contains "$ROOT/.gitignore" "deploy/run/" "deploy/run/ 已被 .gitignore 忽略"
for key in "SJZL_RUN_DIR" "taskkill" "netstat"; do
    assert_contains "$ROOT/start.bat" "$key" "start.bat 含关键实现（$key）"
done
# 与 sh 版对齐的健壮性门禁：JDK 版本门禁、PostgreSQL TCP 回落、健康检查 HTTP_CODE 复位
assert_contains "$ROOT/start.bat" "JDK version too low" "start.bat 含 JDK 版本门禁"
assert_contains "$ROOT/start.bat" "netstat probe" "start.bat 含 PostgreSQL TCP 回落（netstat）"
assert_contains "$ROOT/start.bat" 'set "HTTP_CODE="' "start.bat 健康检查前复位 HTTP_CODE（防上一轮残留）"
assert_contains "$ROOT/start.bat" "SJZL_REQUIRED_CMDS" "start.bat 必需命令可配置（psql 可选）"
assert_contains "$ROOT/start.bat" "--package-lock=false" "start.bat 首次安装前端依赖规避 lock 文件覆盖"
assert_contains "$ROOT/start.bat" "SJZL_MAVEN_SETTINGS" "start.bat 支持 Maven settings 镜像注入"
if grep -nE 'SJZL_STAY|:stay(_loop)?\b|goto :stay' "$ROOT/start.bat" 2>/dev/null; then
    bad "start.bat 不得保留前台保活循环（启动完成应直接退出，服务后台常驻）"
else
    ok "start.bat 无保活循环（启动完成后脚本直接退出）"
fi
if grep -qF -- "this script exits" "$ROOT/start.bat" 2>/dev/null; then
    ok "start.bat 启动完成后输出退出提示"
else
    bad "start.bat 缺少启动完成后的退出提示"
fi
assert_contains "$ROOT/stop.bat" "taskkill" "stop.bat 用 taskkill 停止进程"

# --------------------------------------------------------------------------- #
# 10b. start.bat 结构化门禁（解析脚本结构，不依赖关键字是否出现）
#      Required：SJZL_ALGO_CMD 默认解释器必须相对 algo 目录（一次启动器已 cd /d "%SC_DIR%"），
#                且与 :start_component 的 venv 探测路径一致 —— 否则 Windows 实机解析成
#                <repo>\algo\algo\.venv\Scripts\python.exe，报「系统找不到指定的路径」。
#      Optional：PID 文件存在但进程已退出 / PID 存活但端口未响应 → 先清理再启动。
# --------------------------------------------------------------------------- #
echo "-- 10b. start.bat 结构化门禁"
if "$PY" -c 'import ast,sys; ast.parse(open(sys.argv[1], encoding="utf-8").read())' "$TESTS_DIR/check_start_bat.py" 2>"$WORK/pyparse.err"; then
    ok "check_start_bat.py 语法解析通过"
else
    bad "check_start_bat.py 语法解析失败：$(head -n 2 "$WORK/pyparse.err" | tr '\n' ' ')"
fi
struct_fails=0
while IFS=$'\t' read -r st_desc_kind st_desc_text st_desc_detail; do
    case "$st_desc_kind" in
        OK) ok "$st_desc_text" ;;
        FAIL)
            struct_fails=$((struct_fails + 1))
            bad "$st_desc_text${st_desc_detail:+（$st_desc_detail）}"
            ;;
        *) : ;;   # 空行与汇总行（结构化门禁：FAIL=n）不计入用例
    esac
done < <("$PY" "$TESTS_DIR/check_start_bat.py" "$ROOT/start.bat" 2>&1)
[ "$struct_fails" -eq 0 ] && ok "start.bat 结构化断言全部通过（启动命令路径解析 + 残留进程分支）"

echo ""
echo "== 自检结果：PASS=${PASS} FAIL=${FAIL} =="
if [ "$FAIL" -gt 0 ]; then
    echo "失败用例输出保留在：$WORK（排查后可手工删除）"
    exit 1
fi
echo "全部用例通过。"
exit 0