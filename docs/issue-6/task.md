# Issue #6 任务拆解

> 一竖切片一提交；先契约（测试）后实现。P0 优先，P1 不阻塞 P0。

## S1 设计文档

- [x] `docs/issue-6/spec.md`、`plan.md`、`task.md`
- [x] 权限矩阵（角色 × 资源 × 字段 × 辖区/分级/时间窗）

## S2 后端：认证与会话

- [x] `Role` / `UserPrincipal` / 演示账号 / `PasswordHasher`
- [x] `JwtTokenService`（HS256、exp、jti 黑名单）
- [x] `AuthController`（login/logout/me）+ 权限与菜单下发
- [x] 测试 `AuthControllerTest`（成功、口令错误、me 未登录 401、登出失效）

## S3 后端：四层权限中间件

- [x] `@RequiresPermission` + `PermissionInterceptor`（401/403）
- [x] `PermissionEvaluator`（RBAC + ABAC 分级/部门/时间窗）
- [x] `RowLevelFilter`（辖区 + 分级上限 + 时间窗）
- [x] `MaskingService`（字段掩码）
- [x] 测试 `PermissionInterceptorTest` / `RowLevelFilterTest` / `ColumnMaskingTest`

## S4 后端：演示业务 A–E

- [x] `DemoStore` 种子数据（企业/嫌疑/异常/三流/发布/批次/候选对/标签/质量/规则）
- [x] 模块 A：质量报告、分级规则 CRUD
- [x] 模块 B：PPRL 批次 CRUD + 运行
- [x] 模块 C：候选对、弱监督、基线指标、重跑
- [x] 模块 D：价格异常、三流、嫌疑 CRUD + 核查反馈闭环 + 检测运行 + 汇总
- [x] 模块 E：风险画像、审计检索增强、最小化发布 CRUD + 审批
- [x] 算法层 `demo.py`（价格分位/三流/候选对）+ 平台可降级调用
- [x] 测试 `SuspectReviewFlowTest`（核查回写 + 审计）

## S5 前端：骨架与登录

- [x] 依赖 Element Plus / vue-router / ECharts；构建与测试脚本
- [x] 会话 store、API 客户端扩展、类型
- [x] 登录页、AppLayout、路由守卫、403/404、菜单生成
- [x] 测试 `router.spec.ts` / `menu.spec.ts` / `permission.spec.ts`

## S6 前端：模块页面

- [x] 通用 `CrudPage` / 表格 / 表单抽屉 / 详情
- [x] P0：A（导入/映射/质量/分级）、D（价格/三流/嫌疑/检测）、E（画像/审计/发布）
- [x] P1：B（PPRL 批次）、C（候选对/弱监督/基线）
- [x] 工作台：角色化概览 + 风险分布图

## S7 收尾（进行中）

- [ ] 自审查（质量 5 轴 + 敏感信息增量扫描）
- [ ] 会话记录 `agent_doc/sessions/2026-12-08-issue-6-演示版四层权限与A-E页面.md`
- [ ] PR（base `1.0.0.0`）+ QA A2A