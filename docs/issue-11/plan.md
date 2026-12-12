# Issue #11 · Phase A 技术方案：模块 A 六维度质量与坏批次阻断

## 1. 总体思路

按 A→E 依赖顺序，本轮只收敛 Phase A。基线已具备接入、分级、质量检查与阻断判定，本轮补齐 DoD 明确要求但缺失的两项可验收能力：

- **A3 六维度报告**：在 `algo` 质量报告上增加维度汇总层，不改动既有逐字段明细与 `blocking` 语义。
- **A3 一键阻断 + 原因可查**：在 `platform` 质量报告上增加显式阻断/解除动作、阻断元数据与审计，前端展示并操作。

## 2. 算法层（`algo`）

### 2.1 六维度模型

新增 `QualityDimension`（`name / label / passed / metric / failure_reason`），`QualityReport` 增加 `dimensions` 字段。维度映射：

| 维度 | 判定依据 | 指标 |
|---|---|---|
| 完整性 completeness | 必需/可选字段空值率 | `max_null_rate`、`required_violations` |
| 有效性 validity | 格式/长度/枚举类错误（`PATTERN_MISMATCH`/`TOO_LONG`/`NOT_IN_ENUM`） | `format_error_rate` |
| 准确性 accuracy | 类型/值域错误（`NOT_DECIMAL`/`NEGATIVE_VALUE`/`NOT_DATETIME`） | `accuracy_error_rate` |
| 唯一性 uniqueness | 自然键重复 | `duplicate_rate` |
| 一致性 consistency | 主键冲突（同一源主键指向不同主体） | `pk_conflict_count` |
| 时效性 timeliness | 业务发生时间距今超过阈值 | `stale_count`/`max_age_days` |

- 新增阈值 `max_staleness_days`（默认 1825 天即 5 年，适配历史报关数据，可配）。
- 无 `occurred_at` 字段时，时效性维度标记为 `passed=true` 并在 `metric` 说明「无时间字段」。
- `passed = 所有维度 passed`；既有 `failing_checks`、`blocking`、`report_digest` 语义不变。

### 2.2 接口

`POST /api/v1/quality/check` 保持入参不变，响应 `report.dimensions` 新增；`GET /api/v1/quality/schema` 增加阈值说明。`pipeline/standardize` 复用同一报告。

## 3. 平台层（`platform`）

### 3.1 模型

- `Models.QualityReport` 增加 `List<QualityDimension> dimensions`、`String blockReason`、`String blockedBy`、`LocalDateTime blockedAt`。
- `Models.QualityDimension`（`name/label/passed/metric/failureReason`）。
- `Views.QualityReportView` 同步新增 `dimensions/block_reason/blocked_by/blocked_at`（snake_case）。

### 3.2 服务与接口

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| GET | `/api/v1/a/quality-reports/{id}` | `a:read` | 查询单条（含阻断原因），越权按 `requireAccess` |
| POST | `/api/v1/a/quality-reports/{id}/block` | `a:update` | 一键阻断，body `{reason}` 必填；状态置「阻断」，记录阻断人/时间/原因，审计 `QUALITY_BLOCK` |
| POST | `/api/v1/a/quality-reports/{id}/unblock` | `a:update` | 解除阻断，body `{reason}` 可选；状态置「通过」，清空阻断元数据，审计 `QUALITY_UNBLOCK` |

- 阻断原因必填（空白 → 400 结构化错误码 `VALIDATION_FAILED`）。
- 演示数据种子为每条报告补 6 维度，阻断样例携带阻断原因，保证前端与链路样例可展示。

## 4. 前端（`web`）

- `types.ts`：`QualityReport` 增加 `dimensions/block_reason/blocked_by/blocked_at`。
- `api/client.ts`：新增 `getQualityReport / blockQualityReport / unblockQualityReport`。
- `views/a/QualityView.vue`：新增「六维度」列（`n/6 通过`）+ 维度详情弹层；「阻断」按钮（原因输入）/「解除阻断」按钮；阻断时展示原因。

## 5. 测试 seam

- 算法：`QualityChecker.check` 为公开 seam，构造记录断言六维度与时效性；API 用 `TestClient` 断言响应含 `dimensions`。
- 平台：HTTP seam（`ModuleAApiIntegrationTest`，无鉴权 profile）断言阻断/解除/查询与审计；权限沿用既有 `@RequiresPermission`。
- 前端：API client seam（注入假 `fetch`）断言新接口 URL/方法；页面行为由既有组件测试模式覆盖。

## 6. FR → 入口 → 验收用例

| FR | 页面入口 | API | 验收用例 |
|---|---|---|---|
| A1 多源接入 | 数据接入 / 导入任务 | `POST /api/v1/ingest/jobs`、`/retry` | 6 类源导入、失败行 `line_no` 可定位（回归） |
| A2 分类分级 | 分级规则 | `GET/POST/PUT/DELETE /api/v1/a/classification-rules`、`/classify/*`、`/plaintext/projection` | 敏感字段拒绝进入明文通道（回归） |
| A3 质量报告 | 质量报告页 | `GET /api/v1/a/quality-reports`、`POST /api/v1/quality/check` | 六维度齐全、脏数据定位字段/行 |
| A3 坏批次阻断 | 质量报告页「阻断」 | `POST .../{id}/block`、`POST .../{id}/unblock`、`GET .../{id}` | 一键阻断、原因可查、审计留痕 |

## 7. 风险

| 风险 | 处置 |
|---|---|
| 报告模型扩展影响既有构造点 | 同步更新 `DemoStore` 种子、`ViewBuilder`、`ModuleAService` 创建/更新与前端类型 |
| 时效性依赖时间字段 | 缺失时维度标记「不适用（无时间字段）」并判通过，不误报 |
| 阻断被普通编辑绕过 | 阻断/解除走专用接口并审计；普通更新保持既有状态，不静默解除 |