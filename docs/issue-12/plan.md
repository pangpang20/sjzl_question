# Issue #12 实施计划（一键部署 · 非容器化）

> 需求与验收以 Issue #12 的两条 Spec 评论为准，本文只记录**实现路径、测试 seam 与任务拆解**。

## 1. 基线与约束

- 开发分支：`feat/issue-12`；目标合入基线：`1.0.0.0`（`GRAPE_WORK_BRANCH`）。
- base sha 动手前重新解析：`origin/1.0.0.0` = `68a268f116b8b3f6d29869032551a99dc708ac4c`，
  `HEAD` 与之相等（ahead/behind = 0/0）→ 无 non-ff / 无冲突，判定有效。
- 不改造 `deploy/docker-compose.yml`、不自动安装 PostgreSQL、不做服务级守护、不改三端业务逻辑。

## 2. 文件落点

| 文件 | 类型 | 说明 |
|---|---|---|
| `start.sh` / `stop.sh` | 新增 | 根薄壳：参数解析 + 按序启停 + 汇总输出 |
| `start.bat` / `stop.bat` | 新增 | Windows 等价实现（批处理，不用 PowerShell） |
| `deploy/scripts/lib.sh` | 新增 | 环境文件加载、PID/日志、端口探测、健康轮询、单组件启停 |
| `deploy/scripts/checks.sh` | 新增 | 命令存在性/版本、端口占用、PostgreSQL 探活 |
| `deploy/tests/start_script_selftest.sh` | 新增 | 自检入口（语法门禁 + 6 类行为用例） |
| `deploy/tests/stub_service.py` | 新增 | 自检用的桩服务（指定端口返回指定状态码），避免依赖真实三端 |
| `.gitignore` | 修改 | 忽略 `deploy/run/` |
| `README.md` / `deploy/README.md` | 修改 | 快速开始改为脚本用法 + 前置依赖 + 排障入口 |

## 3. 启停流程

启动（`start.sh`）：

```
参数解析 → 加载 deploy/.env（缺失回落 .env.example 并告警）
→ 准备 deploy/run（不可写即报错退出）
→ 前置自检：命令存在性 + JDK 版本 → 端口占用 → PostgreSQL 探活
→ algo(8080) → platform(8081) → web(5173) 依次后台拉起并等端口就绪
→ 健康轮询（默认 60s）→ 汇总健康地址
```

停止（`stop.sh`）：`web → platform → algo` 反向 `SIGTERM`（超时后 `SIGKILL` 进程组）→ 清理 PID 文件；
无 PID 文件即跳过（幂等）。

## 4. 测试 seam（编码前声明）

三端真实启动依赖 JDK 17 / PostgreSQL / npm 依赖，无可复现的端到端环境；因此把「**服务启动命令**」
与「**数据库探活命令**」作为可覆盖 seam，默认值与真实命令一致，测试以外不改变行为：

| seam | 默认 | 用途 |
|---|---|---|
| `SJZL_ALGO_CMD` / `SJZL_PLATFORM_CMD` / `SJZL_WEB_CMD` | 真实启动命令（uvicorn / mvn spring-boot:run / npm run dev） | 自检以桩服务替换，验证「启动 → 端口就绪 → 健康轮询 → 停止」主链路 |
| `SJZL_DB_PROBE_CMD` | 空（用 `pg_isready`，缺失回落 TCP 探活） | 自检用 `true` / `false` 模拟库就绪与未就绪 |
| `SJZL_RUN_DIR` | `deploy/run` | 自检隔离运行目录、验证不可写路径 |
| `SJZL_HEALTH_TIMEOUT` / `SJZL_START_TIMEOUT` / `SJZL_STOP_TIMEOUT` | 60 / 90 / 20 秒 | 自检缩短超时，验证健康轮询超时与清理 |
| `SJZL_ENV_FILE` | `deploy/.env` | 自检验证「配置文件缺失回落模板」 |

端口沿用既有约定（8080/8081/5173），自检用 18180/18181/18183 等高位端口注入，避免与真实服务互扰。

## 5. 任务拆解

1. `deploy/scripts/lib.sh` + `checks.sh`（共用实现）。
2. 根 `start.sh` / `stop.sh`。
3. `deploy/tests/start_script_selftest.sh` + `stub_service.py`，用例：语法门禁、缺依赖提示、端口占用、
   幂等启动、幂等停止、配置回落、运行目录不可写、健康轮询超时、中途失败残留清理。
4. `start.bat` / `stop.bat`（Windows 等价，实机未验证）。
5. `.gitignore` + 两份 README 同步。
6. `agent_doc/sessions/2026-12-12-一键部署.md` 记录实测结果与未验证项。