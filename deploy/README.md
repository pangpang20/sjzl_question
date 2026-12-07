# 本地依赖编排（compose）

一键起 PostgreSQL（开发默认只起数据库，三端以本地进程运行）：

```bash
cd deploy
cp .env.example .env          # 按需修改口令（.env 已被 .gitignore 忽略）
docker compose up -d postgres
docker compose ps
```

## 服务

| 服务 | 端口 | 说明 |
|---|---|---|
| postgres | 5432 | 业务库（平台层 Flyway 自动建表） |
| algo | 8080 | 算法层 FastAPI（可选：`--profile full`） |
| platform | 8081 | 平台层 Spring Boot（可选：`--profile full`） |
| web | 5173 | 前端 Vite 预览（可选：`--profile full`） |

三端容器的镜像构建位于各自目录的 `Dockerfile`，需要 Docker 环境；未安装 Docker 时，
仅用本地进程方式启动（见各端 README）。

```bash
docker compose --profile full up -d --build
```

## 依赖就绪判定

```bash
docker compose exec postgres pg_isready -U sjzl -d sjzl
```

> 平台层 Flyway 迁移位于 `platform/src/main/resources/db/migration/`，启动时自动执行。