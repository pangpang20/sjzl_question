# Plan: Issue #15 — 业务报表（聚合 + CSV 导出）

## 1. 组件与依赖

```
ReportController  (GET /api/v1/reports/{summary,detail,export}, @RequiresPermission("report:read"))
   └── ReportService  (读取 DemoStore → RowLevelFilter → 归一化 → 筛选 → 聚合/环比/趋势/排序分页 → CSV)
          ├── DemoStore（只读复用 5 类集合）
          ├── RowLevelFilter（辖区 / 分级上限 / 时间窗）
          └── ReportQuery / ReportViews / ReportCsvWriter（包内）
```

前端：`ReportView.vue` → `api.reportSummary / reportDetail / reportExport` → `/api/v1/reports/*`；
菜单权限由 `PermissionCatalog` 下发，`web/src/auth/session.ts` 二次过滤，`router/index.ts` 路由 meta 守卫。

## 2. 实施顺序（竖切片）

1. **权限与菜单**：`PermissionCatalog` 6 类角色加 `report:read` + 顶层菜单「数据报表」`/report`；同步 `docs/权限矩阵.md`、`web/src/auth/session.ts`、`router/index.ts`（+ 路由/菜单测试）。
2. **归一化与聚合核心**：`ReportService`（窗口解析 → 归一化 5 类记录 → 过滤 → 指标/环比 → 趋势分桶 → 分组明细排序分页）。先写 `ReportServiceTest`（红）再实现（绿）。
3. **HTTP 契约**：`ReportController` + `ReportViews` + CSV 输出；`ReportControllerTest` 覆盖 401/403/400/200 与 CSV 头/BOM/列序。
4. **前端页面**：`ReportView.vue`（筛选区 + 指标卡片 + ECharts 折线/柱状 + 分页排序表格 + 导出 + loading/空态/错误重试）；`client.ts` 三个端点 + `types.ts` 类型；`ReportView.spec.ts` 与 `api.spec.ts` 补测。
5. **回归**：`mvn test`、`npm run test`、`npm run build`、`pytest`；会话文档 `agent_doc/sessions/`。

## 3. 关键设计决策

| 决策 | 选项 | 选择 | 理由 |
|---|---|---|---|
| 时间窗叠加 | 复用 `RowLevelFilter` 后再按报表窗口过滤 | 先 `RowLevelFilter.filter()` 再窗口过滤 | 行级权限先于聚合，管理员按 ABAC 自然全量 |
| `preset=week/month` | 自然周/月 / 滚动窗口 | 本周一至今天、本月 1 日至今天 | 与需求「本周/本月」一致 |
| `start`/`end` 与 `preset` 并存 | 忽略 preset / 以 start/end 为准 | 提供 `start` 或 `end` 即按自定义区间（需同时给出），否则用 preset | 前端自定义区间只传日期，行为确定 |
| 环比（明细行） | 仅概览 / 概览 + 分组逐行 | 概览 + 分组逐行：同组在紧邻等长前窗口的记录数比较 | 与需求「字段：...环比变化」一致，prev=0 → null |
| `page_size` 超限 | 400 / 截断到 200 | 截断到 200（`page_size` 回显实际值） | 上限保护且不因分页参数阻断查询 |
| 非法参数 | 400 / 静默忽略 | 400（`IllegalArgumentException` → `BAD_REQUEST`） | 需求明确非法 `preset`/`sort_by`/`page`/`start>end` → 400；参数用 String 接收避免 Spring 类型转换异常落 500 |
| CSV 模块名 | 代码 / 中文标签 | 中文标签（质量报告/嫌疑清单/价格异常/三流合一/最小化发布） | 报表面向汇报阅读；API 的 `module` 仍为代码，页面映射中文 |
| CSV 数值 | 纯数字 / 带单位 | 完成率、环比带 `%`；环比为 null 记 `—`；更新时间 `yyyy-MM-dd HH:mm:ss` | 表格软件直接可读 |
| 趋势分桶 | 仅非零桶 / 连续桶 | 连续桶（无数据补 0） | 折线平滑、横轴完整 |
| 日志 | 无 / 关键查询留痕 | `log.info` 记录用户、窗口、筛选与命中条数（不含敏感数据） | 项目约定「后端增加必要的跟踪日志」 |

## 4. 接口契约（snake_case，同 `Views.java` 约定）

```
GET /api/v1/reports/summary?preset&start&end&module&status&owner
→ { generated_at, range:{preset,start,end},
    metrics:{record_count,completed_count,in_progress_count,abnormal_count,completion_rate,period_over_period},
    trend:[{bucket,record_count,completed_count,abnormal_count}] }

GET /api/v1/reports/detail?同上 + page&page_size&sort_by&sort_dir
→ { total, page, page_size,
    rows:[{module,status,owner,record_count,completed_count,in_progress_count,abnormal_count,
           completion_rate,period_over_period,updated_at}] }

GET /api/v1/reports/export?同筛选
→ 200 text/csv; charset=utf-8, UTF-8 BOM, Content-Disposition: attachment; filename="report_<yyyyMMdd_HHmmss>.csv"
```

`status` 筛选同时接受原始状态（如「待核查」）与归类键（`completed` / `in_progress` / `abnormal`）。

## 5. 风险与验证点

| 风险 | 缓解 |
|---|---|
| 权限漂移（后端/前端/文档） | 三处同改 + `PermissionCatalog`/`menu.spec.ts` 断言 |
| 时间窗边界（今天含全天） | 窗口以 `LocalDate` 计算，过滤用 `[start 00:00, end+1d 00:00)` |
| 测试环境无 Maven/JDK17 | 本机使用 `/opt/jdk21` + `/opt/apache-maven-3.9.9`，结论如实记录 |
| 演示数据重启回种子 | 报表实时聚合，文档注明演示口径 |