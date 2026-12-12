# 2026-12-12 start.bat Windows 实机优化与验证

## 目标与结论

把 `start.bat` / `stop.bat` 从「已实现未验证」推进到 Windows 实机可用，并端到端验证后提交推送。
结论：三端可由 `start.bat` 一键拉起，四个健康端点全部 200；幂等启动与反向停止均验证通过。

## 变更清单

| 文件 | 内容 |
|---|---|
| `start.bat` | 纯 ASCII（规避中文 Windows cmd 的 GBK 拆行）；psql 改可选；JDK 版本解析去掉 `goto` 跳出 for 块；块内 echo 括号转义；首次自动建 venv / 装前端依赖（`--package-lock=false`）；运行态默认 `%LOCALAPPDATA%\sjzl_question\run`；Maven settings 自动探测；平台层构建目录可重定向并禁用 fork；逐行生成启动器；新增 `SJZL_STAY=1` 前台保活 |
| `stop.bat` | 纯 ASCII；运行态目录与 `start.bat` 同步；修正括号块内 echo 提前闭合 |
| `platform/pom.xml` | 新增 `${sjzl.build.directory}` 属性（默认 `target`），允许构建产物写到可写目录 |
| `deploy/tests/check_start_bat.py` | 新增纯 ASCII、psql 可选、首次安装、Maven 镜像、保活、`echo(` 判定、括号转义、运行态目录、构建目录与 fork 门禁 |
| `deploy/tests/start_script_selftest.sh` | 静态门禁断言同步为新文案与新增变量 |
| `README.md` / `deploy/README.md` | 记录 Windows 实机行为与新增变量 |
| `.gitignore` | 忽略 Vite 生成的 `vite.config.ts.timestamp-*.mjs` |

## 已实现并验证

| 验证项 | 命令 / 方式 | 结果 |
|---|---|---|
| 结构化静态门禁 | `python3 deploy/tests/check_start_bat.py start.bat` | `FAIL=0`（新增 8 项全通过） |
| 完整自检 | `bash deploy/tests/start_script_selftest.sh` | `PASS=93 FAIL=20`；20 项均为 `start.sh` 在 Windows/Git Bash 的既有不兼容（依赖 `ss`、`nohup` 子进程被回收），静态门禁段全通过 |
| 平台层测试 | `mvn -s settings-aliyun.xml -Dsjzl.build.directory=<userdir> test` | `Tests run: 88, Failures: 0, Errors: 0` |
| Windows 端到端启动 | `cmd /c start.bat --timeout 120`（`SJZL_STAY=1`） | algo/platform/web 按序端口就绪，三端健康检查均 200，`START_BAT_RC=0` |
| 幂等启动 | 服务运行中再次执行 `start.bat` | 三端均输出 already running skip，`IDEMPOTENT_RC=0` |
| 反向停止 | `cmd /c stop.bat` | web → platform → algo 全部停止，`STOP_RC=0`，8080/8081/5173 均释放 |
| 健康地址 | `curl` | algo `/health` 200；platform `/api/v1/health` 200（platform 与 algo 均 up）；web `http://localhost:5173/` 200 |

## 关键问题与处理

1. UTF-8 中文批处理在中文 Windows 被按 GBK 解析，注释中的字节形成 `|`/`&` 分隔符 → 全量改为纯 ASCII。
2. `for` 块内 `goto` 跳出导致后续 `)` 失配 → 改为无跳转写法。
3. 括号块内 `echo ... (text)` 会提前闭合代码块 → 转义为 `^(...^)` 或改写文案。
4. `echo %JM%| findstr` 尾随空格导致 JDK 版本误判 → 改用 `echo(`。
5. 仓库目录禁止覆盖/删除既有 PID 与 `target/classes/application.yml` → 运行态目录改到用户目录，POM 构建目录可重定向。
6. `mvn spring-boot:run` 默认 fork 的 JVM 在脱离控制台后退出 → 默认加 `-Dspring-boot.run.fork=false`。
7. 本机 Maven 全局配置含不可达内网私服 → 自动探测用户级 `settings-aliyun.xml` 并通过 `-s` 注入。

## 剩余风险

- `start.sh` 的 20 个自检用例在本机仍失败（Linux 专用 `ss` / `nohup` 语义），属既有环境限制，本次未改 `start.sh`。
- `SJZL_STAY=1` 时监督进程需保持窗口/会话；会话结束仍可能回收后台服务。
- Maven 镜像探测依赖用户目录里已存在 `settings-aliyun.xml`；其他机器若无该文件则走原有仓库配置。
- 本次未重跑 algo / web 测试（未改动这两层代码）。

## Git

本会话变更按要求提交并推送（提交号见仓库历史）。
