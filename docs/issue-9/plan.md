# Issue #9 技术方案：模块 A–E 样例使用

## 1. 总体结构

```
web (Vue3 + TS + Element Plus)
  SampleGuide.vue（入口 + 步骤条 + 说明 + 一键填入）
  SampleStepPanel.vue（示例输入 / 预期输出 / 实际输出对照）
        │  GET  /api/v1/samples               模块清单（按权限过滤）
        │  GET  /api/v1/samples/{module}      步骤 + 示例输入 + 预期快照
        │  POST /api/v1/samples/{module}/steps/{step}/run?chain_id=...
        ▼
platform (Spring Boot 3)
  SampleController → SampleService → SampleCatalog（固定只读样例目录）
                        │            └→ ModuleA–E Service（真实执行 / 真实权限）
                        └→ SampleChainStore（chain_id → 链路上下文，进程内）
```

## 2. 后端

### 2.1 组件

| 类 | 职责 |
|---|---|
| `SampleCatalog` | A–E 模块与步骤的唯一事实来源：步骤 key、标题、说明、示例输入（`input`）、预期快照（`expected`）、所需模块读权限、链路 handoff 说明。 |
| `SampleService` | 编排：模块清单/详情、模块读权限判定、`chain_id` 链路上下文累积、`expected/actual` 对照与下一步推导；写审计留痕 `SAMPLE_STEP_RUN`。 |
| `SampleStepHandlers` | 步骤执行：每步调用哪个 `ModuleA–E Service` 查询、写入哪些链路 handoff（含跨辖区/分级不可见时的回退与 `chain_fallback` 标注）。 |
| `SampleController` | `/api/v1/samples`、`/api/v1/samples/{module}`、`/api/v1/samples/{module}/steps/{step}/run`。 |
| `SampleViews` | 样例接口 DTO（snake_case）。 |
| `SampleChainStore` | `ConcurrentHashMap<String, Map<String,Object>>`，保存每次链路的 handoff 值（按 `chain_id`）。 |

### 2.2 接口

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/api/v1/samples` | 返回当前登录主体**有读权限**的模块清单（`module`、`title`、`steps`、`permission`）。 |
| GET | `/api/v1/samples/{module}` | 返回模块详情：链路位置、前置模块、步骤列表（含 `input` 示例与 `expected` 快照）。 |
| POST | `/api/v1/samples/{module}/steps/{step}/run?chain_id=...` | 执行一步：`actual`（真实结果）、`expected`（固定快照）、`matched`（快照键值比对）、`chain`（链路上下文）、`next_step` / `next_module`。`chain_id` 缺省由服务端生成。 |

### 2.3 权限与数据裁剪

- 不新增权限项、不改权限矩阵：模块访问沿用既有 `PermissionEvaluator.require(user, "<module>:read")`。
- 未登录由 `PermissionInterceptor` 统一 401；无模块读权限由 `PermissionEvaluator` 抛 `ForbiddenException` → 403。
- 未知模块 / 未知步骤 → `NotFoundException` → 404。
- 真实结果由 `ModuleA–E Service` 以**当前登录主体**执行，行级（辖区/分级/时间窗）与列级脱敏照常生效——样例不绕过数据级权限。

### 2.4 步骤与链路（只读，权限要求仅 `a/b/c/d/e:read`）

| 模块 | 步骤 | 真实调用 | 链路 handoff |
|---|---|---|---|
| A 数据接入 | `quality-report` 质检结论 | `ModuleAService.qualityReports(user, null, "customs_declaration")` | `ingest_batch_ref`、`masked_fields`（来自分级规则步） |
| A | `classification` 分级与脱敏口径 | `ModuleAService.rules(user)` | `masked_fields`（供 B 选分块键） |
| B PPRL | `batch-params` 批次参数与分块键 | `ModuleBService.batches()` | `pprl_batch_id`、`block_keys`、`matched_pairs` |
| B | `batch-result` 运行结果与匹配率 | 同上批次结果 | `pprl_matched_pairs` |
| C 实体解析 | `candidate-pairs` 候选对判定 | `ModuleCService.pairs("MATCH", null)` | `candidate_pair_id`、`candidate_left_entity_id` |
| C | `weak-labels` 弱监督标签函数 | `ModuleCService.weakLabels()` | `weak_label_coverage` |
| D 套退税识别 | `price-anomalies` 价格异常（上游实体） | `ModuleDService.priceAnomalies(user, null, null, keyword=上游实体名)` | `price_anomaly_id` |
| D | `suspects` 嫌疑清单（上游实体） | `ModuleDService.suspects(user, null, null, keyword=上游实体名)` | `suspect_id`、`suspect_entity_id` |
| E 风险治理 | `risk-profile` 风险画像 | `ModuleEService.profile(chain.suspect_entity_id, user)` | `risk_score`、`risk_level` |
| E | `timeline` 画像时间线与关联图 | 同一画像的 `timeline` / `graph` | — |

- 链路衔接是**真实取值**：C 取 B 产生的候选对首条 MATCH；D 用 C 的 `candidate_left_entity_id` 定位异常与嫌疑；E 用 D 的 `suspect_entity_id` 打开画像（无上游上下文时回退到样例固定 ID，并在 `actual.chain_fallback=true` 标注）。
- 所有步骤**只读**：不改 `DemoStore` 业务数据，重复执行结果稳定；链路上下文按 `chain_id` 累积，不同会话互不影响。
- 预期快照按 `analyst01`（全国辖区、分级上限 3、730 天时间窗）视角撰写，实际值随登录主体的行级裁剪变化，`matched` 仅做键值对照提示，不作为失败判据。

## 3. 前端

| 文件 | 职责 |
|---|---|
| `web/src/samples/chain.ts` | 会话级 `chain_id`（`sessionStorage`，A→E 共用），提供重置。 |
| `web/src/components/SampleStepPanel.vue` | 单步面板（纯展示）：标题、说明、示例输入、预期输出、实际输出、运行按钮（emit）。 |
| `web/src/components/SampleGuide.vue` | 入口按钮 + 抽屉：加载模块步骤、步骤条推进、一键填入（emit `fill`）、运行本步、失败提示。 |
| `web/src/types.ts` / `web/src/api/client.ts` | 样例类型与三个接口。 |
| A–E 视图 | 插入 `<SampleGuide module="x" @fill @navigate />`，落点：A `IngestView`、B `PprlView`、C `CandidatePairsView`、D `SuspectsView`、E `ProfileView`；`fill` 仅回填既有表单/筛选，不改原操作路径。 |

## 4. 测试

- 后端 `SampleApiTest`（MockMvc，`sjzl.security.enabled=true`）：
  未登录 401；无 `b:read` 的 `customs01` 访问样例 B → 403；未知模块 404；
  A→E 全链路同 `chain_id` 依次执行全部步骤，断言 `actual` 非空、`expected` 存在、E 的画像实体等于 D 的嫌疑实体；同一步骤重复执行结果稳定。
- 前端 `SampleGuide.spec.ts`：入口渲染、打开面板加载步骤、步骤推进、一键填入 emit、`expected/actual` 渲染（数据来自接口 mock）、接口失败提示。
- 既有用例回归：`cd platform && mvn test`（72 例基线）、`cd web && npm test`（22 例基线）。

## 5. 风险

| 风险 | 影响 | 处置 |
|---|---|---|
| 样例步骤写业务存储导致链路不可重放 | 中 | 全部步骤只读，链路上下文独立存储，不改 `DemoStore`。 |
| 样例绕过数据级权限 | 高 | 用当前登录主体调用真实 Service；行级/列级裁剪与既有接口一致。 |
| 登录主体无某模块读权限导致链中断 | 中 | 模块清单按权限过滤；缺失模块在模块详情中标注 `requires_permission`，页面提示所需权限。 |
| 前端硬编码结果 | 中 | 结果仅来自 `/api/v1/samples/**`；测试用 mock 断言渲染值来自接口。 |