# Issue #6 技术方案

## 1. 总体结构

```
web (Vue3 + TS + Element Plus + ECharts)
  │  /api/v1/**（JWT Bearer；vite 代理 8081）
  ▼
platform (Spring Boot 3)
  ├─ auth      登录/登出/me/JWT/演示账号
  ├─ security  资源级注解拦截 + ABAC（部门/分级/时间窗）+ 行级过滤 + 列级脱敏
  ├─ demo      A–E 演示业务（内存种子数据，确定性、可增删改查）
  └─ 既有      ingest / mapping / audit / health
  │  /api/v1/**（可降级）
  ▼
algo (FastAPI) 确定性演示接口：价格分位数、三流比对、候选对
```

## 2. 认证与会话

- `POST /api/v1/auth/login`：`{username,password}` → `{token,user,permissions,menus}`。
- `POST /api/v1/auth/logout`：JWT 加入进程内黑名单（演示级）。
- `GET /api/v1/auth/me`：按 token 返回当前身份、权限与菜单。
- JWT：HS256 自实现（`javax.crypto.Mac`），payload 含 `sub/role/dep/jur/maxc/exp/jti`；
  密钥由 `sjzl.security.jwt-secret` 注入，默认值仅用于演示，生产必须覆盖。
- 口令：PBKDF2-HMAC-SHA256（`javax.crypto.SecretKeyFactory`），种子账号口令 `Demo@123`。

## 3. 四层权限

| 层 | 落点 | 实现 |
|---|---|---|
| 菜单 | 前端侧边栏 | 后端返回 `menus`（按权限过滤），前端 `buildMenu` 二次过滤 |
| 接口 | 平台层 | `@RequiresPermission("d:review")` + `PermissionInterceptor` |
| 数据行 | 查询出口 | `RowLevelFilter`：辖区（非全辖区角色仅本辖区）+ 数据分级上限 + 时间窗 |
| 字段 | 序列化出口 | `MaskingService`：字段敏感级别 > `max_classification` 时掩码 |

判定集中：`PermissionEvaluator`（RBAC 集合）+ `RowLevelFilter`（行）+ `MaskingService`（列），
避免分散在各 Controller。

401/403 语义：未登录/凭据无效 → 401 `UNAUTHORIZED`；已登录但资源/属性/数据不满足 → 403 `FORBIDDEN`。
列表接口对越级数据**静默过滤**（空列表而非报错），单条详情越权 → 403。

## 4. 演示数据

`DemoStore` 为进程内并发安全存储，启动时写入确定性种子（企业、嫌疑、价格异常、三流、发布、PPRL 批次、
候选对、标签函数、质量报告、分级规则）。审计仍落 `audit_log` 表（Flyway/H2）。

演示级取舍：业务演示数据不落库，重启即重置；说明写入 `docs/issue-6/plan.md` 与本会话记录。
选择理由：演示版不要求生产持久化，内存种子可保证「开箱即点通」与确定性测试；避免为演示实体引入
多套 PostgreSQL/H2 双兼容迁移的风险。

## 5. 模块接口

| 方法 | 路径 | 权限 |
|---|---|---|
| GET | `/api/v1/a/quality-reports` | `a:read` |
| POST/PUT/DELETE | `/api/v1/a/quality-reports[/{id}]` | `a:create` / `a:update` / `a:delete` |
| GET | `/api/v1/a/classification-rules` | `a:read` |
| POST/PUT/DELETE | `/api/v1/a/classification-rules[/{id}]` | `a:create` / `a:update` / `a:delete` |
| GET | `/api/v1/pprl/batches` | `b:read` |
| POST/PUT/DELETE | `/api/v1/pprl/batches[/{id}]` | `b:update` |
| POST | `/api/v1/pprl/batches/{id}/run` | `b:run` |
| GET | `/api/v1/er/candidate-pairs` | `c:read` |
| PUT | `/api/v1/er/candidate-pairs/{id}` | `c:update` |
| GET | `/api/v1/er/weak-labels` | `c:read` |
| GET | `/api/v1/er/metrics` | `c:read` |
| POST | `/api/v1/er/run` | `c:run` |
| GET | `/api/v1/d/price-anomalies` | `d:read` |
| POST/PUT/DELETE | `/api/v1/d/price-anomalies[/{id}]` | `d:update` |
| GET | `/api/v1/d/three-flows` | `d:read` |
| GET | `/api/v1/d/suspects` | `d:read` |
| POST/PUT/DELETE | `/api/v1/d/suspects[/{id}]` | `d:create` / `d:update` / `d:delete` |
| POST | `/api/v1/d/suspects/{id}/review` | `d:review` |
| GET | `/api/v1/d/suspects/{id}/reviews` | `d:read` |
| POST | `/api/v1/d/detect` | `d:run` |
| GET | `/api/v1/d/summary` | `d:read` |
| GET | `/api/v1/entities/{id}/profile` | `e:read` |
| GET | `/api/v1/audit` | `audit:read` |
| GET | `/api/v1/e/releases` | `release:read` |
| POST/PUT/DELETE | `/api/v1/e/releases[/{id}]` | `release:update` |
| POST | `/api/v1/e/releases/{id}/approve` | `release:approve` |

既有 `/api/v1/ingest/**`、`/api/v1/mappings/**` 补 `a:run` / `a:read` 注解。

## 6. 算法层

新增 `algo/app/api/demo.py`（确定性、无随机）：

- `POST /api/v1/demo/price-quantile` `{hs_code, prices[]}` → `{p50,p90,benchmark}`；
- `POST /api/v1/demo/three-flow` `{customs_value,forex_value,refund_value}` → `{conclusion,deviations}`；
- `POST /api/v1/demo/candidate-pairs` `{left[],right[]}` → 基于 q-gram Dice 的候选对。

平台层对算法层**可降级**：不可用时用同口径本地确定性实现，保证演示主线不依赖算法层进程。

## 7. 前端结构

- `auth/store.ts`：会话（localStorage 持久化）、`can()`、`canSeeField()`、`buildMenu()`。
- `router/index.ts` + `guard.ts`：未登录跳 `/login`；无权限跳 `/403`；无权限菜单不渲染。
- `layouts/AppLayout.vue`：侧边菜单 + 顶栏（角色/部门/分级标识）+ 登出。
- `CrudPage.vue`：通用列表/筛选/新增/编辑/删除/详情，按资源声明列与表单字段。
- 页面：A（导入/映射/质量/分级）、B（PPRL 批次）、C（候选对/弱监督/基线）、D（价格/三流/嫌疑/检测）、
  E（画像/审计/发布）、登录、403、工作台。
- 跨模块跳转：嫌疑 → 画像、异常/三流 → 嫌疑、审计 → 对应模块。

## 8. 测试 seam

| 层 | seam | 用例 |
|---|---|---|
| 后端认证 | `/api/v1/auth/**` HTTP | AuthControllerTest：登录成功/失败、me 无 token 401、登出后 token 失效 |
| 后端资源级 | 注解拦截 | PermissionInterceptorTest：无 token 401、越权 403、有权 200 |
| 行级 | `RowLevelFilter.visible` | RowLevelFilterTest：辖区、分级、时间窗 |
| 列级 | `MaskingService.mask` | ColumnMaskingTest：各角色字段掩码差异 |
| 业务闭环 | `ModuleDService.review` | SuspectReviewFlowTest：核查回写 + 审计 |
| 前端守卫 | `resolveNavigation` 纯函数 | router.spec.ts |
| 前端菜单 | `buildMenu` 纯函数 | menu.spec.ts |
| 前端按钮 | `can()` | permission.spec.ts |

## 9. 风险与限制

- 业务演示数据为内存存储，重启重置（演示级取舍）。
- 本机无 Maven/JDK17，平台测试无法在本次执行；命令与用例已就绪，需 CI 或本地 mvn 验证。
- 算法层 B/C/D 为确定性演示替身，指标标注「演示值/待验证」，不作为生产结论。