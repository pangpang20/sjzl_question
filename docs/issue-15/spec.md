# Spec: Issue #15 — 新增业务报表功能（管理员/业务人员视角）

## Objective

新增独立的「数据报表」页面与聚合/导出接口：按时间范围、业务模块、状态、负责人查看核心指标卡片、趋势图与分页明细表格，并按当前筛选导出 CSV。管理员（`data_admin` / `security_officer` / `sys_admin`）按现有 ABAC 自然看到全量，业务人员（`customs_tax` / `analyst` / `algo_engineer`）仅统计授权范围内记录。

数据来源：`platform/.../demo/DemoStore.java` 内存业务记录（与 A–E 页面同源，不新增数据库表）：

| 业务模块 | 集合 | 状态字段 | 负责人 |
|---|---|---|---|
| `quality_report` 质量报告 | `qualityReports` | `status` | 未指定 |
| `suspect` 嫌疑清单 | `suspects` | `status` | `reviewedBy` |
| `price_anomaly` 价格异常 | `priceAnomalies` | `status` | 未指定 |
| `three_flow` 三流合一 | `threeFlows` | `status` | 未指定 |
| `release` 最小化发布 | `releases` | `status` | `approvedBy` |

## Commands

```bash
# 平台层（JDK 17+，本机使用 /opt/jdk21）
cd platform && mvn test
# 算法层（本 Issue 不涉及算法代码，回归执行）
cd algo && .venv/bin/python -m pytest
# 前端
cd web && npm run test && npm run build
```

## Project Structure

```
platform/src/main/java/com/sjzl/platform/report/   → ReportService / ReportController / ReportQuery / ReportViews
platform/src/main/java/com/sjzl/platform/security/  → PermissionCatalog（新增 report:read + 菜单）
web/src/views/ReportView.vue                        → 独立报表页面
web/src/api/client.ts, types.ts, auth/session.ts, router/index.ts → 契约、类型、菜单权限、路由
docs/issue-15/                                      → spec / plan / task
platform/src/test/java/com/sjzl/platform/report/    → ReportServiceTest / ReportControllerTest
web/src/__tests__/                                  → ReportView.spec.ts / api.spec.ts 补充
```

## 口径约定（唯一权威）

- 状态归类（互斥全覆盖）：完成 = {通过, 已核查, 已处置, 已发布, 已排除}；处理中 = {待核查, 待处置, 待审批, 草稿, 警告}；异常 = {阻断, 已确认}。
- 指标：`record_count`、`completed_count`、`in_progress_count`、`abnormal_count`、`completion_rate`（百分比 1 位小数，分母 0 记 `0.0`）、`period_over_period`（当前窗口 vs 紧邻等长前窗口，`(cur-prev)/prev*100`，prev=0 → `null`）。
- 时间范围：`preset` ∈ `today|week|month|last7d|last30d|custom`（默认 `last30d`）；或 `start`/`end`（`YYYY-MM-DD`，含首尾整天）；与用户 ABAC 时间窗取交集（先 `RowLevelFilter` 后窗口过滤）。`week` = 本周一至今天，`month` = 本月 1 日至今天。
- 明细 = 按（业务模块、状态、负责人）分组后的聚合行；`updated_at` = 组内最大 `created_at`；支持 `page` / `page_size`（默认 20，上限 200）/ `sort_by`（`record_count` / `completion_rate` / `updated_at`，默认 `record_count` 降序）/ `sort_dir`。
- 趋势：时间窗 ≤31 天按日分桶、>31 天按月分桶，返回 `[{bucket, record_count, completed_count, abnormal_count}]`，覆盖整个时间窗（无数据桶记 0）。
- CSV：`text/csv; charset=utf-8` + UTF-8 BOM，`Content-Disposition: attachment; filename="report_<yyyyMMdd_HHmmss>.csv"`，列顺序：业务模块,状态,负责人,记录数,完成数,处理中,异常数,完成率,环比变化,更新时间；RFC 4180 转义；不分页。

## Testing Strategy

- 平台层：`ReportServiceTest`（归一化 5 类、状态归类全覆盖、RowLevelFilter 过滤、环比 prev=0→null、排序分页、page_size 上限、趋势分桶、CSV 转义）；`ReportControllerTest`（401/403/400、summary/detail/export 契约、CSV 头/BOM/列顺序）。
- 前端：`ReportView.spec.ts`（筛选触发查询、卡片/表格渲染、loading/错误重试、导出参数等于当前筛选）；`api.spec.ts` 补 3 个报表端点契约。
- 权限：`PermissionCatalog` 6 类角色均含 `report:read`，菜单含「数据报表」`/report`，与 `docs/权限矩阵.md`、`web/src/auth/session.ts` 同步。

## Boundaries

- Always: 测试通过后提交；所有接口 `@RequiresPermission("report:read")`；输出不含实体名称/金额等敏感明文。
- Ask first: 新增数据库表、修改既有角色定义、改动既有四层权限语义。
- Never: 导入 Excel 依赖；写入 DemoStore；硬编码跳过 `RowLevelFilter`。

## Success Criteria

1. `/api/v1/reports/summary|detail|export` 均受 `report:read` 保护（未登录 401、无权限 403、非法参数 400）。
2. 聚合/环比/趋势/排序分页结果与口径表一致，且 `customs_tax` 仅见宁波辖区 + 180 天窗口内记录。
3. `/report` 路由可访问并出现在 6 类角色菜单；页面支持筛选、卡片、趋势图（折线/柱状切换）、明细分页排序、导出 CSV、loading/空态/错误重试。
4. `docs/权限矩阵.md`、`PermissionCatalog.java`、`web/src/auth/session.ts` 三处口径一致。
5. `mvn test`、`npm run test && npm run build`、`pytest` 全部通过（实测）。

## Open Questions

- 无（前端趋势图切换、CSV 中文模块名、`period_over_period` 逐行口径见 plan.md 决策表）。