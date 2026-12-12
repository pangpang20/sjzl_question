# 本地依赖编排

本目录存放本地联调所需的配置与启停脚本：**默认路径是非容器化一键启停**（脚本 + 宿主机本地
PostgreSQL），Docker compose 保留为可选，二者互不改写。

## 一键启停（推荐，非容器化）

```bash
cp deploy/.env.example deploy/.env   # 首次；.env 已被 .gitignore 忽略
./start.sh                           # Linux / macOS，在仓库根执行
start.bat                            # Windows，在仓库根执行

./stop.sh                            # 反向停止：web → platform → algo
stop.bat
```

启动顺序 `PostgreSQL(5432) → algo(8080) → platform(8081) → web(5173)`，逐端等端口就绪后做
健康轮询（默认 60s，`./start.sh --timeout 120` 可覆盖），最后汇总健康地址。长驻进程后台化，
PID 与日志落 `deploy/run/`（已被 `.gitignore` 忽略）。

> Windows 实机补充：`start.bat` / `stop.bat` 为纯 ASCII 文本（中文 Windows 的 cmd 按 GBK 解析 UTF-8
> 会把字节拆成命令），默认把运行态写到 `%LOCALAPPDATA%\sjzl_question\run`（可用 `SJZL_RUN_DIR`
> 覆盖），以规避部分目录禁止覆盖已有文件；`psql` 为可选项，探活走 `pg_isready` 或 TCP；
> 自动探测 `%USERPROFILE%\.m2\settings-aliyun.xml` 作为 Maven 镜像，平台层使用
> `-Dspring-boot.run.fork=false` 避免脱离控制台的子进程退出；`SJZL_STAY=1` 可让监督进程前台常驻。

### 前置依赖

| 依赖 | 版本 | 安装提示（缺失时脚本自动打印同样的指引） |
|---|---|---|
| PostgreSQL（含 `psql` / `pg_isready`） | 14+ | Debian/Ubuntu `sudo apt install -y postgresql postgresql-client`；macOS `brew install postgresql@16`；Windows 官方安装包并加入 PATH |
| Python | 3.11+ | `apt install python3 python3-venv` / `brew install python@3.11` / python.org |
| JDK | 17+ | `apt install openjdk-17-jdk` / `brew install openjdk@17` / Temurin 安装包 |
| Maven | 3.9+ | `apt install maven` / `brew install maven` / Apache Maven 压缩包 |
| Node.js + npm | 18+ | NodeSource / `brew install node` / nodejs.org LTS |

首次启动会自动创建 `algo/.venv` 并安装依赖、安装 `web/node_modules`（耗时较长属正常）。

### 脚本结构

| 文件 | 职责 |
|---|---|
| `../start.sh` / `../stop.sh` | 根薄壳：参数解析 + 按序启停 + 汇总输出 |
| `../start.bat` / `../stop.bat` | Windows 等价实现（批处理，不依赖 PowerShell） |
| `scripts/lib.sh` | 环境文件加载、PID/日志、端口探测、带超时的健康轮询、单组件启停 |
| `scripts/checks.sh` | 命令存在性/版本、端口占用、PostgreSQL 探活（含安装提示） |
| `tests/start_script_selftest.sh` | 启停脚本自检入口 |
| `tests/stub_service.py` | 自检用桩服务（指定端口返回固定状态码） |

### 可覆盖变量（均有默认值）

| 变量 | 默认 | 说明 |
|---|---|---|
| `SJZL_ALGO_PORT` / `SJZL_PLATFORM_PORT` / `SJZL_WEB_PORT` | 8080 / 8081 / 5173 | 沿用既有端口约定，不新增端口体系 |
| `SJZL_DB_HOST` / `SJZL_DB_PORT` / `SJZL_DB_NAME` / `SJZL_DB_USER` / `SJZL_DB_PASSWORD` | 127.0.0.1 / 5432 / sjzl / sjzl / 开发占位口令 | 本地库连接参数 |
| `SJZL_RUN_DIR` | `deploy/run` | PID 与日志目录（不可写时可用它改指） |
| `SJZL_START_TIMEOUT` / `SJZL_HEALTH_TIMEOUT` / `SJZL_STOP_TIMEOUT` | 90 / 60 / 20 秒 | 端口就绪 / 健康轮询 / 停止等待 |
| `SJZL_JAVA_MIN_MAJOR` | 17 | JDK 版本门限（仅特殊环境才应下调） |
| `SJZL_ALGO_CMD` / `SJZL_PLATFORM_CMD` / `SJZL_WEB_CMD` | 真实启动命令 | 测试 seam：替换组件启动命令（自检用桩服务） |
| `SJZL_DB_PROBE_CMD` | 空（用 `pg_isready`，缺失回落 TCP 探活） | 测试 seam：替换数据库探活命令（仅 `start.sh`） |
| `SJZL_REQUIRED_CMDS` | `python java mvn node npm`（Windows，psql 可选） | 覆盖必需命令列表 |
| `SJZL_PYTHON_CMD` / `SJZL_PIP_INDEX_URL` | `python` / 未设置 | 首次建 venv 的解释器与 pip 镜像 |
| `SJZL_MAVEN_SETTINGS` | 探测 `%USERPROFILE%\.m2\settings-aliyun.xml` | Maven settings.xml |
| `SJZL_WEB_INSTALL_CMD` | `npm install --package-lock=false` | 首次前端安装命令 |
| `SJZL_STAY` | 空 | `1` 时 `start.bat` 前台常驻 |

## 服务与端口

| 服务 | 端口 | 健康端点 | 说明 |
|---|---|---|---|
| postgres | 5432 | `pg_isready` | 业务库（平台层 Flyway 自动建表） |
| algo | 8080 | `GET /health` | 算法层 FastAPI |
| platform | 8081 | `GET /api/v1/health` | 平台层 Spring Boot |
| web | 5173 | `GET /` | 前端 Vite dev server（`/api` 反代到 8081） |

## 排障

| 现象 | 处置 |
|---|---|
| `PostgreSQL 未就绪` | 启动本地库服务（`systemctl start postgresql` / `brew services start postgresql@16` / `services.msc`），并按提示建库建用户 |
| `端口 xxxx 已被占用` | 脚本打印占用 PID；`kill <PID>` 释放，或换端口（如 `SJZL_ALGO_PORT=8090 ./start.sh`） |
| 某组件启动失败 | 看 `deploy/run/<组件>.log` 末尾 15 行（脚本会自动打印）；必要时删 `deploy/run/*.pid` 后重试 |
| 健康检查超时 | 同上；`./start.sh --timeout 120` 放宽等待，并检查平台层是否已连上数据库 |
| 需要回归脚本自身 | `bash deploy/tests/start_script_selftest.sh`（起 → 轮询 → 停，一次性验证，不留常驻进程） |
| 停止后端口仍被占用 | `stop.sh` 对**由本脚本启动（有 PID 记录）**的组件做进程树 + 端口兜底回收；无 PID 文件或残留 PID 已失效（进程已消失）时无归属证据，跳过回收并告警，避免误杀外部进程。若仍残留，按日志中的 PID 手工 `kill` |

## 容器方式（可选）

一键起 PostgreSQL（开发默认只起数据库，三端以本地进程运行）：

```bash
cd deploy
cp .env.example .env          # 按需修改口令（.env 已被 .gitignore 忽略）
docker compose up -d postgres
docker compose ps
```

三端容器的镜像构建位于各自目录的 `Dockerfile`，需要 Docker 环境：

```bash
docker compose --profile full up -d --build
```

## 依赖就绪判定

```bash
docker compose exec postgres pg_isready -U sjzl -d sjzl   # 容器方式
pg_isready -h 127.0.0.1 -p 5432 -U sjzl -d sjzl           # 本地方式
```

> 平台层 Flyway 迁移位于 `platform/src/main/resources/db/migration/`，启动时自动执行。
> 一键启停脚本（`../start.sh` / `../start.bat`）为非容器化默认路径，`docker-compose.yml` 未做任何改动。