# Issue #11 · Phase A 验收清单与变更回滚说明

> 日期：2026-12-12 · 分支 `feat/issue-11` · 基线 `1.0.0.0` · 范围：模块 A（A1–A3）

## 一、验收清单（逐条 Pass/Fail）

| # | 验收项 | 操作路径 / 命令 | 预期 | 实际 | 结论 |
|---|---|---|---|---|---|
| A-1 | 六维度报告齐全 | `POST /api/v1/quality/check`；`GET /api/v1/a/quality-reports/{id}` | 返回 completeness/validity/accuracy/uniqueness/consistency/timeliness | `algo pytest` 六维度用例通过；平台接口返回 6 维度 | Pass |
| A-2 | 逐字段定位脏数据 | `QualityChecker.check` 异常样例 | 字段 + 行号 + 脱敏样例 + 摘要 | 既有 `test_quality.py` 用例通过（空值/格式/重复/主键） | Pass |
| A-3 | 坏批次一键阻断 + 原因可查 | `POST /api/v1/a/quality-reports/{id}/block`；`GET .../{id}` | 状态阻断、阻断原因/人/时间可查 | `QualityReportBlockApiTest` 通过 | Pass |
| A-4 | 解除阻断留痕 | `POST .../{id}/unblock` | 状态恢复「通过」，审计 `QUALITY_UNBLOCK` | 通过 | Pass |
| A-5 | 阻断不可被普通编辑静默绕过 | `PUT /api/v1/a/quality-reports/{id}` | 返回 400 并提示用解除接口 | 通过 | Pass |
| A-6 | 越权阻断被拒 | 角色 `analyst01` 调阻断接口 | 403 | 通过 | Pass |
| A-7 | 前端六维度与阻断入口 | `web/src/views/a/QualityView.vue` | 展示 `n/6`、维度详情、阻断原因与操作 | `npm run build` 通过；客户端用例通过 | Pass（UI 渲染未做浏览器实跑） |
| A-8 | 6 类源接入 / 字段映射 / 失败行重试（回归） | `ModuleAApiIntegrationTest`、`IngestJobServiceTest` | 6 类源可导入、失败行 `line_no` | 既有用例全绿 | Pass（回归） |
| A-9 | 敏感字段不进明文通道（回归） | `POST /api/v1/plaintext/projection`、`test_masking/test_api` | 未授权字段被拒 | 既有用例全绿 | Pass（回归） |
| A-10 | 1 万条端到端 ≤5 分钟 | 性能基准 | ≤5 分钟 | 本阶段未执行性能基准 | 待验证（已知限制） |
| A-11 | `/docs` 示例可直接调用 | OpenAPI 示例 | 无手改参数可调用 | 本阶段未逐条跑 OpenAPI 示例 | 待验证（已知限制） |

## 二、测试结果（实跑）

| 命令 | 结果 |
|---|---|
| `cd algo && python3 -m pytest` | `144 passed in 0.48s` |
| `cd platform && mvn -B test`（JDK21 运行，release 17） | `Tests run: 93, Failures: 0, Errors: 0, Skipped: 0` → BUILD SUCCESS |
| `cd web && npm ci && npm test` | `Test Files 11 passed · Tests 43 passed` |
| `cd web && npm run build` | `✓ built in 10.94s`（仅 chunk 体积提示） |
| `cd deploy && docker compose config` | 通过 |

## 三、已知限制（本阶段）

1. 性能基线（1 万条 ≤5 分钟）与 OpenAPI 示例逐条调用未在本阶段执行，标记待验证。
2. 前端仅做类型检查 + 单测 + 构建，未做浏览器端到端实跑；运行验证由 SRE 以命令方式执行。
3. 平台质量报告为演示数据模型，六维度汇总与算法层 `QualityChecker` 同构；真实接入时由 `pipeline/standardize` 的报告回填。

## 四、变更范围

- `algo/app/a_governance/quality.py`：六维度汇总、`max_staleness_days`、`as_of`、时间解析。
- `algo/tests/test_quality.py`、`algo/tests/test_api.py`：六维度与时效性用例。
- `platform/.../demo/Models.java`、`Views.java`、`ViewBuilder.java`、`DemoRequests.java`、`DemoStore.java`、`ModuleAService.java`、`ModuleAController.java`：阻断模型、接口、审计。
- `platform/src/test/java/.../QualityReportBlockApiTest.java`、`ModuleAApiIntegrationTest.java`：阻断/审计/越权用例。
- `web/src/types.ts`、`web/src/api/client.ts`、`web/src/views/a/QualityView.vue`、`web/src/__tests__/qualityClient.spec.ts`。
- `docs/issue-11/*`、`agent_doc/sessions/2026-12-12-issue-11-PhaseA-模块A打磨.md`。

## 五、配置项与回滚

- 新增可配阈值：`QualityThresholds.max_staleness_days`（默认 1825 天）。回滚时删除该字段与 `dimensions` 输出即可，不影响既有 `failing_checks/blocking`。
- 数据库/存储：未新增表结构；质量报告为进程内演示存储，重启恢复种子。
- 回滚步骤（可写会话）：
  1. `git revert <Phase A 合并提交>` 或按提交逆序 revert `feat/test/docs` 三个提交；
  2. 重新执行 `cd algo && pytest`、`cd platform && mvn -B test`、`cd web && npm test && npm run build` 确认基线恢复。
- 阻断功能回滚后，已阻断演示记录随进程重启恢复种子状态（无持久化副作用）。