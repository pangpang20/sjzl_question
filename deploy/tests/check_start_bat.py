#!/usr/bin/env python3
"""start.bat 结构化静态门禁（对应 Issue #12 复审 Required/Optional ②）。

与自检脚本里「关键字是否出现」的弱断言不同，本检查解析批处理结构后断言：
  1. SJZL_ALGO_CMD 默认解释器路径锁定为 `.venv\\Scripts\\python.exe`（相对 algo 目录）；
  2. 该路径与 :start_component 里 venv 探测用的 `%SC_DIR%\\.venv\\Scripts\\python.exe`
     指向同一相对路径（二者自相矛盾会让 Windows 实机报「系统找不到指定的路径」）；
  3. 结合 SC_DIR=`%ROOT%\\<组件>` 与启动器 `cd /d "%SC_DIR%"` 推导实际解析路径，
     断言不会出现 `<repo>\\algo\\algo\\.venv\\...`；
  4. :start_component 含「PID 文件存在但进程已退出 → 清理后启动」与
     「PID 存活但端口未响应 → 先回收残留再启动」两条分支，且清理动作在拉起之前；
  5. :kill_residue 子过程存在且用 taskkill /T /F 回收进程树并有上限等待；
  6. 返回码极性：:component_running 约定「运行中返回 0、未运行返回 1」，其两个调用点
     （:check_port / :start_component）必须用 `if not errorlevel 1` 判「运行中→跳过」；
     写成 `if errorlevel 1`（= ERRORLEVEL>=1）会把「未运行」误判为已运行、跳过首次启动；
  7. :check_port 在「未运行但端口被外部占用」时必须落到 ERROR 分支；
  8. 批处理为纯 ASCII（中文 Windows 的 cmd 按 GBK 解析 UTF-8 会把字节拆成命令分隔符）；
  9. psql 从必需命令中移除（探活回落 pg_isready/TCP），首次 venv/npm 安装存在，
     Maven settings 可探测；启动成功后脚本必须直接退出（无前台保活循环），
     且服务在后台常驻、由 stop.bat 负责停止。

用法：python3 check_start_bat.py <start.bat>
输出：每行 `OK|FAIL\t描述\t细节`；存在 FAIL 时退出码 1。
"""

import re
import sys

LABEL_RE = re.compile(r"^:[A-Za-z_]")


def emit(state, desc, detail=""):
    print("%s\t%s\t%s" % (state, desc, detail))


def section(lines, label):
    """返回 (起始行号, 子过程正文)。

    正文终点 = 下一个「顶层 label」：批处理里循环标签（如 :kill_residue_wait）
    是段内 ``goto`` 目标，不算子过程边界，故被 goto 引用的 label 一并纳入本段。
    """
    goto_targets = set()
    for line in lines:
        for m in re.finditer(r"goto\s+:([A-Za-z_0-9]+)", line, re.IGNORECASE):
            goto_targets.add(m.group(1).lower())
    start = None
    for i, line in enumerate(lines):
        if line.strip().lower() == label.lower():
            start = i
            break
    if start is None:
        return None, []
    end = len(lines)
    for j in range(start + 1, len(lines)):
        m = re.match(r"^:([A-Za-z_0-9]+)", lines[j])
        if m and m.group(1).lower() not in goto_targets:
            end = j
            break
    return start, lines[start:end]


def find(lines, pattern, start=0):
    rx = re.compile(pattern)
    for i in range(start, len(lines)):
        if rx.search(lines[i]):
            return i, lines[i]
    return None, None


def main():
    if len(sys.argv) < 2:
        print("用法：check_start_bat.py <start.bat>", file=sys.stderr)
        return 2
    path = sys.argv[1]
    try:
        with open(path, encoding="utf-8", errors="replace") as fh:
            lines = fh.read().splitlines()
    except OSError as exc:
        emit("FAIL", "可读取 start.bat", str(exc))
        return 1

    fails = 0
    # ---- 1/2. 默认启动命令的解释器路径 ----
    idx, line = find(lines, r'^\s*if not defined SJZL_ALGO_CMD set "([^"]+)"')
    rel_py = ""
    if idx is None:
        emit("FAIL", "start.bat 定义 SJZL_ALGO_CMD 默认启动命令", "未找到 if not defined SJZL_ALGO_CMD set 行")
        fails += 1
    else:
        m = re.match(r'^\s*if not defined SJZL_ALGO_CMD set "([^"]+)"', line or "")
        value = m.group(1) if m else ""
        # 引号内形如 SJZL_ALGO_CMD=<命令>，剥掉变量名前缀后再取解释器
        if value.upper().startswith("SJZL_ALGO_CMD="):
            value = value.split("=", 1)[1]
        rel_py = value.split()[0].replace("\\", "/")
        emit("OK", "SJZL_ALGO_CMD 默认启动命令定义于 start.bat:%d" % (idx + 1))
        if rel_py == ".venv/Scripts/python.exe":
            emit("OK", "SJZL_ALGO_CMD 默认解释器锁定为 .venv\\Scripts\\python.exe（相对 algo 目录）")
        else:
            emit(
                "FAIL",
                "SJZL_ALGO_CMD 默认解释器应为 .venv\\Scripts\\python.exe（启动器已 cd 到 algo 目录）",
                "实际 %s" % (rel_py or "<空>"),
            )
            fails += 1
        bad_prefix = rel_py.startswith("algo/") or rel_py.startswith("/") and not rel_py.startswith("//")
        has_abs = bool(re.match(r"^[A-Za-z]:", rel_py)) or "%" in rel_py
        if bad_prefix or has_abs:
            emit(
                "FAIL",
                "SJZL_ALGO_CMD 默认解释器不得带重复 algo\\ 前缀或绝对路径/变量",
                rel_py,
            )
            fails += 1
        else:
            emit("OK", "SJZL_ALGO_CMD 默认解释器为组件相对路径（无重复 algo\\ 前缀、非绝对路径）")

    # ---- 3. :start_component 的工作目录与启动器 ----
    start, body = section(lines, ":start_component")
    if not body:
        emit("FAIL", "start.bat 存在 :start_component 子过程", "")
        fails += 1
        print("")
        print("结构化门禁：FAIL=%d" % fails)
        return 1

    sc_dir_idx, sc_dir_line = find(body, r'set "SC_DIR=%ROOT%\\%~2"')
    if sc_dir_line is None:
        emit("FAIL", ":start_component 以 %ROOT%\\<组件目录> 计算 SC_DIR", "未找到 set \"SC_DIR=%ROOT%\\%~2\"")
        fails += 1
    else:
        emit(
            "OK",
            ":start_component 以 %ROOT%\\<组件目录> 计算 SC_DIR（SC_DIR=start.bat:"
            + str((start or 0) + (sc_dir_idx or 0) + 1)
            + "）",
        )

    cd_idx, cd_line = find(body, r'cd /d "%SC_DIR%"')
    if cd_line is None:
        emit("FAIL", ":start_component 一次性启动器 cd /d \"%SC_DIR%\"", "未找到该行")
        fails += 1
    else:
        emit("OK", ":start_component 一次性启动器 cd /d \"%SC_DIR%\"（工作目录 = 组件目录）")

    # ---- 4. venv 探测路径与默认命令一致 ----
    probe_idx, probe_line = find(body, r'%SC_DIR%\\\.venv\\Scripts\\python\.exe')
    rel_probe = ""
    if probe_line is None:
        emit("FAIL", ":start_component 用 %SC_DIR%\\.venv\\Scripts\\python.exe 探测虚拟环境", "未找到该行")
        fails += 1
    else:
        pm = re.search(r'%SC_DIR%\\([^"]+)', probe_line or "")
        rel_probe = (pm.group(1) if pm else "").replace("\\", "/")
        emit("OK", ":start_component 以 %SC_DIR%\\.venv\\Scripts\\python.exe 探测虚拟环境")
        if rel_probe == rel_py:
            emit("OK", "venv 探测路径与 SJZL_ALGO_CMD 默认解释器一致（%s）" % rel_probe)
        else:
            emit(
                "FAIL",
                "venv 探测路径与 SJZL_ALGO_CMD 默认解释器不一致",
                "探测 %s ≠ 启动命令 %s" % (rel_probe, rel_py),
            )
            fails += 1

    # ---- 5. 实际解析路径：SC_DIR(=ROOT\\algo) + 解释器相对路径 ----
    # 启动器先 cd /d "%SC_DIR%"，命令里的相对路径以组件目录为基准解析，
    # 故实际路径 = ROOT/algo + rel_py；断言不出现 algo/algo 重复目录
    #（rel_py 自带 algo\\ 前缀即为「系统找不到指定的路径」的根因）。
    if rel_py and cd_line is not None:
        resolved = "ROOT/algo/" + rel_py
        if "algo/algo/" in resolved:
            emit("FAIL", "SC_DIR(ROOT\\algo) + 默认解释器路径 不产生 algo\\algo 重复目录", resolved)
            fails += 1
        else:
            emit("OK", "SC_DIR(ROOT\\algo) + 默认解释器路径 = %s（无重复 algo 目录）" % resolved)

    # ---- 6. 残留 PID 分支：进程已退出 → 清理后启动 ----
    dead_idx, dead_line = find(body, r"stale PID file")
    if dead_line is None:
        emit("FAIL", ":start_component 含「PID 文件存在但进程已退出 → 清理后启动」分支", "未找到「stale PID file」分支")
        fails += 1
    else:
        emit("OK", ":start_component 含「PID 文件存在但进程已退出 → 清理后启动」分支")

    # ---- 7. 残留进程分支：PID 存活但端口未响应 → 先回收再启动 ----
    alive_idx, alive_line = find(body, r"call :kill_residue")
    if alive_line is None:
        emit("FAIL", ":start_component 含「PID 存活但端口未响应 → 先回收残留再启动」分支", "未找到 call :kill_residue")
        fails += 1
    else:
        warn_idx, warn_line = find(body, r"but port %SC_PORT% is not responding")
        if warn_line is None:
            emit("FAIL", "残留进程分支带可读告警（端口未响应）", "未找到告警文案")
            fails += 1
        else:
            emit("OK", ":start_component 含「PID 存活但端口未响应 → 先回收残留再启动」分支")

    # ---- 8. 清理动作必须先于拉起 ----
    spawn_idx, spawn_line = find(body, r'^start "sjzl-')
    if spawn_line is None:
        emit("FAIL", ":start_component 通过 start \"sjzl-<组件>\" 拉起进程", "未找到拉起行")
        fails += 1
    else:
        emit("OK", ":start_component 通过 start \"sjzl-<组件>\" 拉起进程")
        order_marks = [x for x in (dead_idx, alive_idx) if isinstance(x, int)]
        spawn_pos = spawn_idx if isinstance(spawn_idx, int) else len(body)
        if order_marks and max(order_marks) < spawn_pos:
            emit("OK", "残留 PID/进程清理分支位于拉起之前（清理 → 拉起顺序正确）")
        else:
            emit(
                "FAIL",
                "残留 PID/进程清理分支必须在拉起之前",
                "清理行=%s，拉起行=%s" % (order_marks, spawn_pos),
            )
            fails += 1

    # ---- 9. :kill_residue 子过程结构 ----
    kr_start, kr_body = section(lines, ":kill_residue")
    if not kr_body:
        emit("FAIL", "start.bat 存在 :kill_residue 残留进程回收子过程", "未找到该 label")
        fails += 1
    else:
        emit("OK", "start.bat 存在 :kill_residue 残留进程回收子过程")
        if any(re.search(r"taskkill /PID .* /T /F", l) for l in kr_body):
            emit("OK", ":kill_residue 用 taskkill /T /F 回收残留进程树")
        else:
            emit("FAIL", ":kill_residue 用 taskkill /T /F 回收残留进程树", "未找到 taskkill /PID ... /T /F")
            fails += 1
        if any(re.search(r"if !KR_TRIES! GEQ \d+ exit /b 1", l) for l in kr_body):
            emit("OK", ":kill_residue 有上限等待并返回失败（避免无限循环）")
        else:
            emit("FAIL", ":kill_residue 有上限等待并返回失败（避免无限循环）", "未找到 KR_TRIES 上限判断")
            fails += 1

    # ---- 10. 返回码极性：:component_running 运行中返回 0、未运行返回 1 ----
    cr_start, cr_body = section(lines, ":component_running")
    if not cr_body:
        emit("FAIL", "start.bat 存在 :component_running 子过程", "未找到该 label")
        fails += 1
    else:
        emit("OK", "start.bat 存在 :component_running 子过程")
        run_ok = find(cr_body, r"if defined PORT_PID exit /b 0")[1] is not None
        fallthrough_1 = any(re.search(r"^\s*exit /b 1\s*$", l) for l in cr_body)
        if run_ok and fallthrough_1:
            emit("OK", ":component_running 约定「运行中返回 0、未运行返回 1」")
        else:
            emit(
                "FAIL",
                ":component_running 约定应为「运行中返回 0、未运行返回 1」",
                "if defined PORT_PID exit /b 0=%s, exit /b 1=%s" % (run_ok, fallthrough_1),
            )
            fails += 1

    # ---- 11. 调用方极性：仅「运行中(0)」才跳过；if errorlevel N 表示 ERRORLEVEL>=N，必须用 if not errorlevel 1 ----
    for label in (":check_port", ":start_component"):
        sec_start, sec_body = section(lines, label)
        if not sec_body:
            emit("FAIL", "start.bat 存在 %s 子过程" % label, "")
            fails += 1
            continue
        call_idx, _ = find(sec_body, r"call :component_running")
        if call_idx is None:
            emit("FAIL", "%s 调用 :component_running 判运行态" % label, "未找到 call :component_running")
            fails += 1
            continue
        guard_idx, guard_line = find(sec_body, r"if\b.*errorlevel", start=call_idx + 1)
        if guard_line is None:
            emit("FAIL", "%s 在 component_running 后按 errorlevel 判运行态" % label, "未找到 errorlevel 判定")
            fails += 1
            continue
        if re.search(r"\bnot\s+errorlevel\b", guard_line, re.IGNORECASE):
            emit("OK", "%s 用 if not errorlevel 1 判「运行中→跳过」" % label)
        else:
            emit(
                "FAIL",
                "%s 必须用 if not errorlevel 1（运行中返回 0）判已运行" % label,
                "实际 %s（if errorlevel 1 = ERRORLEVEL>=1，会把未运行误判为已运行）" % guard_line.strip(),
            )
            fails += 1

    # ---- 12. :check_port 在「未运行但端口被外部占用」时进入 ERROR 分支 ----
    cp_start, cp_body = section(lines, ":check_port")
    if cp_body:
        cp_call_idx, _ = find(cp_body, r"call :component_running")
        err_idx, err_line = find(cp_body, r"\[ERROR\] port", start=(cp_call_idx or 0))
        if err_line is not None:
            emit("OK", ":check_port 未运行但端口被外部占用时进入 ERROR 分支")
        else:
            emit("FAIL", ":check_port 端口被外部占用时必须进入 ERROR 分支", "未找到「[ERROR] port」行")
            fails += 1

    # ---- 13. 纯 ASCII：中文 Windows cmd 按 GBK 解析 UTF-8 中文会把字节拆成命令 ----
    try:
        raw = open(path, "rb").read()
        bad = [b for b in raw if b > 127]
        if bad:
            emit("FAIL", "start.bat 为纯 ASCII（避免 GBK 代码页拆行）", "%d 个非 ASCII 字节" % len(bad))
            fails += 1
        else:
            emit("OK", "start.bat 为纯 ASCII（避免中文 Windows GBK 拆行）")
    except OSError as exc:
        emit("FAIL", "start.bat 为纯 ASCII", str(exc))
        fails += 1

    # ---- 14. psql 可选 + 首次依赖安装 + Maven settings + 启动后退出 ----
    req_idx, req_line = find(lines, r'if not defined SJZL_REQUIRED_CMDS set "SJZL_REQUIRED_CMDS=')
    if req_line and "psql" not in req_line:
        emit("OK", "psql 不在必需命令列表（探活回落 pg_isready/TCP）")
    else:
        emit("FAIL", "psql 必须从必需命令列表移除", "当前行：%s" % (req_line or "缺失"))
        fails += 1

    for marker, desc in (
        (r"call %SJZL_PYTHON_CMD% -m venv \.venv", "algo 首次创建 venv"),
        (r"\.venv\\Scripts\\python\.exe -m pip install -q -r requirements-dev\.txt", "algo 首次安装 Python 依赖"),
        (r"call npm install --package-lock=false", "web 首次安装前端依赖（--package-lock=false 规避 EPERM）"),
        (r"set MAVEN_SETTINGS_ARG=-s", "Maven settings 参数可注入"),
        (r"startup complete; services keep running in background; this script exits\.", "启动完成后打印退出提示"),
        (r"echo\(%JM%\| findstr /r", "JDK 版本门禁用 echo( 避免尾随空格误判"),
        (r"\^\(pg_isready\^\)", "块内 echo 的括号已转义，避免提前闭合代码块"),
        (r"LOCALAPPDATA", "运行态目录默认落在用户目录，规避仓库目录 ACL 限制"),
        (r"-Dsjzl.build.directory=", "Maven 构建目录可重定向"),
        (r"-Dspring-boot.run.fork=false", "平台层禁用 fork，避免脱离控制台的子进程退出"),
    ):
        if any(re.search(marker, line) for line in lines):
            emit("OK", desc)
        else:
            emit("FAIL", desc, "未找到标记 %s" % marker)
            fails += 1

    # ---- 15. 启动成功后必须退出：不得有前台保活循环或 SJZL_STAY 开关 ----
    banned = []
    for label, pattern in (
        ("SJZL_STAY 开关", r"SJZL_STAY"),
        (":stay 保活子过程", r"^\s*:stay\b"),
        ("goto :stay 跳转", r"goto\s+:stay\b"),
        ("ping 保活循环", r"ping -n \d+ 127\.0\.0\.1 >nul 2>nul\s*\r?$\n\s*goto :stay"),
    ):
        hit = next((i for i, l in enumerate(lines) if re.search(pattern, l)), None)
        if hit is not None:
            banned.append((label, hit + 1))
    # 多行循环模式单独判定（逐行扫描抓不到跨行结构）
    if re.search(r":stay_loop[\s\S]{0,200}goto :stay_loop", "\n".join(lines)):
        banned.append((":stay_loop 循环", 0))
    if banned:
        emit(
            "FAIL",
            "启动成功后脚本必须退出：不得残留前台保活循环",
            ", ".join("%s@%d" % (n, ln) for n, ln in banned),
        )
        fails += 1
    else:
        emit("OK", "无 SJZL_STAY / :stay 保活逻辑（启动完成后脚本直接退出）")

    summary_idx, _ = find(lines, r"== Started \(all health checks passed\) ==")
    if summary_idx is None:
        emit("FAIL", "存在启动完成汇总输出", "未找到 == Started 汇总行")
        fails += 1
    else:
        tail = lines[summary_idx:]
        exit_idx = next((i for i, l in enumerate(tail) if re.match(r"\s*exit /b 0\s*$", l)), None)
        if exit_idx is None or exit_idx > 25:
            emit("FAIL", "汇总输出后随即 exit /b 0（启动完成即退出）", "exit /b 0 缺失或距汇总过远")
            fails += 1
        else:
            emit("OK", "启动汇总后 exit /b 0（脚本退出，服务后台常驻）")

    print("")
    print("结构化门禁：FAIL=%d" % fails)
    return 1 if fails else 0


if __name__ == "__main__":
    sys.exit(main())