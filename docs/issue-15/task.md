# Tasks: Issue #15 — 业务报表

- [ ] T1 权限与菜单
  - Acceptance: `PermissionCatalog` 6 类角色含 `report:read`，菜单新增「数据报表」`/report`；`docs/权限矩阵.md`、`web/src/auth/session.ts`、`web/src/router/index.ts` 同步
  - Verify: `mvn test`（PermissionInterceptorTest/AuthControllerTest 仍绿）+ 前端 menu/router 测试
  - Files: `platform/.../security/PermissionCatalog.java`, `docs/权限矩阵.md`, `web/src/auth/session.ts`, `web/src/router/index.ts`

- [ ] T2 报表服务核心（归一化 + 过滤 + 聚合 + 环比 + 趋势 + 排序分页）
  - Acceptance: 5 类记录归一化、状态三类归类、RowLevelFilter 过滤、环比 prev=0→null、趋势日/月分桶、排序分页与 page_size 上限均有测试覆盖
  - Verify: `cd platform && mvn test -Dtest=ReportServiceTest`
  - Files: `platform/.../report/ReportService.java`, `ReportQuery.java`, `ReportViews.java`, `platform/src/test/java/.../report/ReportServiceTest.java`

- [ ] T3 报表接口与 CSV 导出
  - Acceptance: summary/detail/export 三端点 `@RequiresPermission("report:read")`；401/403/400 语义正确；CSV 带 BOM、中文表头、列序、RFC 4180 转义
  - Verify: `cd platform && mvn test -Dtest=ReportControllerTest`
  - Files: `platform/.../report/ReportController.java`, `platform/src/test/java/.../report/ReportControllerTest.java`

- [ ] T4 前端报表页面
  - Acceptance: `/report` 筛选（时间范围/预设/模块/状态/负责人）、指标卡片、ECharts 折线/柱状切换、明细分页排序、导出 CSV、loading/空态/错误重试
  - Verify: `cd web && npm run test && npm run build`（`ReportView.spec.ts`、`api.spec.ts`）
  - Files: `web/src/views/ReportView.vue`, `web/src/api/client.ts`, `web/src/types.ts`, `web/src/__tests__/ReportView.spec.ts`, `web/src/__tests__/api.spec.ts`

- [ ] T5 回归与文档
  - Acceptance: `mvn test`、`npm run test && npm run build`、`cd algo && .venv/bin/python -m pytest` 全绿；会话总结写入 `agent_doc/sessions/`
  - Verify: 上述命令实际执行输出
  - Files: `agent_doc/sessions/2026-12-25-issue-15-业务报表.md`