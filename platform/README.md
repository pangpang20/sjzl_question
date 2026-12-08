# 平台层（Java 17 + Spring Boot 3 + MyBatis-Plus）

承载模块 A 的编排（导入任务、映射配置、质量闸门决策落库）、登录与四层权限中间件、
A–E 演示业务接口、审计日志与后续 MDM/工作台 API。

## 本地启动

依赖：JDK 17+、Maven 3.9+、PostgreSQL（`deploy/` 可一键起库）。

```bash
# 1) 起数据库
cd deploy && cp .env.example .env && docker compose up -d postgres
cd ..

# 2) 起算法层（模块 A 引擎）
cd algo && .venv/bin/python -m uvicorn app.main:app --port 8080 &
cd ..

# 3) 起平台层
cd platform
mvn spring-boot:run \
  -Dspring-boot.run.arguments="--SJZL_DB_URL=jdbc:postgresql://localhost:5432/sjzl --SJZL_DB_USER=sjzl --SJZL_DB_PASSWORD=sjzl_dev_password"
```

健康检查：`curl -s localhost:8081/api/v1/health`

## 测试

```bash
cd platform
mvn test
```

单元测试（Mockito）覆盖编排逻辑与健康降级；`ModuleAApiIntegrationTest` 以真实 Spring 上下文 +
H2 + MyBatis-Plus 跑通「导入 → 落库 → 审计 → 查询」与错误分支（算法层用替身）。
鉴权/权限测试：`AuthControllerTest`、`PermissionInterceptorTest`、`RowLevelFilterTest`、
`ColumnMaskingTest`、`SuspectReviewFlowTest`。

## 认证与四层权限（演示版）

- `POST /api/v1/auth/login`（公开）→ JWT + 用户 + 权限集合 + 菜单；`/logout`、`/me` 需 Bearer。
- 资源级：Controller 方法 `@RequiresPermission("module:action")`，由 `PermissionInterceptor` 统一校验；
  未登录 401、越权 403（`ApiError` 统一错误体）。
- 行级：`RowLevelFilter`（辖区 + 分级上限 + 时间窗）；列级：`MaskingService`（序列化出口脱敏）。
- 6 类演示账号口令统一 `Demo@123`，见 `docs/issue-6/演示说明.md`。
- `sjzl.security.enabled` 默认 `true`；测试 profile 关闭以兼容既有模块 A 集成测试。
  JWT 密钥默认值仅用于本地，生产必须用 `SJZL_JWT_SECRET` 注入。

## 数据库

Flyway 迁移：`src/main/resources/db/migration/`。启动自动建表，无需手工执行。

| 表 | 用途 |
|---|---|
| `ingest_job` | 导入任务（计数、错误定位、映射签名，不含业务明文） |
| `field_mapping` | 字段映射配置（按 source_sys + version 版本化） |
| `audit_log` | 审计日志（只追加） |

## 接口概览

| 方法 | 路径 | 用途 |
|---|---|---|
| GET | `/api/v1/health` | 平台 + 算法健康（算法不可用为降级而非 5xx） |
| POST | `/api/v1/ingest/jobs` | 触发导入（全量/增量） |
| GET | `/api/v1/ingest/jobs` | 最近导入任务 |
| GET | `/api/v1/ingest/jobs/{id}` | 单任务详情（含可定位错误行） |
| POST | `/api/v1/ingest/jobs/{id}/retry` | 按失败物理行号重试 |
| POST | `/api/v1/mappings/validate` | 校验映射配置（委托算法层） |
| PUT | `/api/v1/mappings/{sourceSys}` | 保存映射配置（版本化 + 审计） |
| GET | `/api/v1/mappings/{sourceSys}` | 当前启用映射 |
| GET | `/api/v1/audit?op=&operator=&limit=` | 审计检索 |

审计操作人取自认证令牌主体（`UserContext.operatorName()`），不采用客户端自报请求头。