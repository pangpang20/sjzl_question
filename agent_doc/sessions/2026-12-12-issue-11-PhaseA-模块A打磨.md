# Issue #11 · Phase A 会话记录：模块 A 六维度质量与坏批次阻断

> 日期：2026-12-12 · 分支 `feat/issue-11` · 目标基线 `1.0.0.0` · 角色：Coding Agent
> 范围：Issue #11「A→B→C→D→E 分阶段交付」中的 **Phase A（模块 A：A1–A3）**，B–E 留待后续 PR。

## 一、本次实现功能

基线 `1.0.0.0` 已有 6 类源接入、字段映射、分类分级与明文通道拒绝、质量检查与 `blocking` 判定。本轮按 DoD 补齐两项可验收缺口：

### 1. 算法层：质量报告六维度（`algo/app/a_governance/quality.py`）

- 新增 `QualityDimension`（`name/label/passed/metric/failure_reason`）与 `QualityReport.dimensions`。
- 六维度：完整性（空值率）、有效性（格式/长度/枚举）、准确性（类型/值域）、唯一性（自然键重复）、一致性（主键冲突）、时效性（业务发生时间超阈值）。
- 新增阈值 `max_staleness_days`（默认 1825 天，适配历史报关数据）与 `check(as_of=...)` 便于确定性测试；无时间字段时时效性标记「不适用」并判通过。
- 既有 `failing_checks/blocking/report_digest` 语义保持；时效性超阈会追加失败项并阻断。
- `POST /api/v1/quality/check`、`/pipeline/standardize` 响应新增 `dimensions`。

### 2. 平台层：坏批次一键阻断 / 解除 / 原因可查（`platform/.../demo`）

- `Models.QualityReport` 增加 `dimensions/blockReason/blockedBy/blockedAt`，新增 `Models.QualityDimension`；`Views`/`ViewBuilder`/`DemoStore` 种子同步六维度。
- 新接口：
  - `GET /api/v1/a/quality-reports/{id}`（`a:read`，含阻断原因）；
  - `POST /api/v1/a/quality-reports/{id}/block`（`a:update`，原因必填，状态置「阻断」，审计 `QUALITY_BLOCK`）；
  - `POST /api/v1/a/quality-reports/{id}/unblock`（`a:update`，清空阻断元数据置「通过」，审计 `QUALITY_UNBLOCK`）。
- 已阻断报告不能被普通 `PUT` 静默改回「通过」，需显式解除。
- 未提供维度时按空值率/重复率生成默认六维度，保证新建报告可用。

### 3. 前端：质量报告六维度与阻断入口（`web/src`）

- `types.ts` 增加 `QualityDimension` 与阻断字段；`api/client.ts` 增加 `getQualityReport/blockQualityReport/unblockQualityReport`。
- `views/a/QualityView.vue`：新增「六维度」列（`n/6`）+ 维度详情弹层、「阻断原因」列、阻断（原因输入）/解除阻断按钮。

### 4. 文档

`docs/issue-11/spec.md`、`plan.md`、`task.md`、`phase-a-acceptance.md`（含 FR→入口→用例对照、Pass/Fail 清单、变更与回滚）。

## 二、测试结果（实跑）

| 命令 | 结果 |
|---|---|
| `cd algo && python3 -m pytest` | `144 passed in 0.48s` |
| `cd platform && mvn -B test`（JDK21 运行，release 17） | `Tests run: 93, Failures: 0, Errors: 0, Skipped: 0` → BUILD SUCCESS |
| `cd web && npm ci && npm test` | `Test Files 11 passed · Tests 43 passed` |
| `cd web && npm run build` | `✓ built in 10.94s` |
| `cd deploy && docker compose config` | 通过 |

新增用例：
- 算法 `test_quality.py`：六维度顺序与齐全、过期时效阻断、新鲜时效通过、准确性/有效性拆分、无时间字段不适用；`test_api.py` 断言 `quality/check` 返回六维度。
- 平台 `QualityReportBlockApiTest`（4 例）：阻断状态/原因/人/时间 + 审计、解除 + 审计、原因必填 400、越权 403；`ModuleAApiIntegrationTest` 增加六维度 GET 用例。
- 前端 `qualityClient.spec.ts`（3 例）：查询/阻断/解除接口 URL 与请求方法、原因透传。

## 三、Git 提交

| 提交 | 内容 |
|---|---|
| `897a2a8` | docs(#11): Phase A 规格、方案与验收清单 |
| `5473a78` | test(#11): 先写六维度质量、阻断/解除、前端客户端失败用例（红） |
| `16ef0aa` | feat(#11): 六维度质量报告与质量批次一键阻断/解除及前端入口（绿） |
| （本次） | docs(#11): 本会话记录 |

## 四、未解决事项与风险

1. **性能基线未实测**：1 万条端到端 ≤5 分钟未执行，列为待验证/已知限制。
2. **OpenAPI 示例未逐条调用**：`/docs` 示例可执行性未在本阶段逐条验证。
3. **端到端实跑未执行**：仅单测/集成/构建；浏览器实跑与服务起停按约定由 SRE 以命令方式执行。
4. **演示存储无持久化**：质量报告为进程内演示模型，重启恢复种子；生产化需落库并保留阻断审计。
5. **B–E 未开始**：按 A→E 顺序，后续阶段各自独立 PR 与验收。
6. 平台质量报告六维度为演示同构数据，真实接入时需由算法层 `pipeline/standardize` 报告回填，避免两套口径漂移。