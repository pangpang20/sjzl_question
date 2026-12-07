# Issue #1 · 开发规格（S1/M1 首次交付）

| 项目 | 内容 |
|---|---|
| 来源 | Issue #1 需求整理 + Issue Agent Spec（comment 7469930840） |
| 开发基分支 | `1.0.0.0`（服务端注入基线） |
| 开发分支 | `feat/issue-1` |
| 本次范围 | S1：三端骨架 + 模块 A（数据接入 / 分类分级与脱敏 / 质量检查） |
| 状态 | 已交付，测试与跨层联调结果见 `agent_doc/sessions/2026-12-07-S1三端骨架与模块A.md` |

## 1. 目标

按 `docs/PRD-政务数据治理与出口套退税识别系统.md` 与 `docs/技术方案-政务数据治理与出口套退税识别系统.md`，
初始化「平台层 + 算法层 + 前端」三端工程，并落地模块 A；为后续 PPRL（S2）→ ER/GNN（S3）→ 闭环反骗税（S4）→ 工作台/MDM（S5）提供可运行基座。

## 2. 交付物

| 目录 | 内容 |
|---|---|
| `platform/` | Spring Boot 3 + MyBatis-Plus：导入编排、映射配置版本化、审计日志、健康检查 |
| `algo/` | FastAPI：模块 A 引擎（读取/映射/标准化/分类分级/脱敏/质量/闸门） |
| `web/` | Vue 3 + TS + Vite 工作台首页（健康状态、导入任务、里程碑） |
| `contracts/` | `alignment.proto` 跨层契约（A/B/C/D 全部服务与消息） |
| `deploy/` | compose（PostgreSQL 一键起、可选三端全栈）、`.env.example` |

## 3. 验收对照（Spec AC → 实现位置 → 验证方式）

| AC | 实现 | 验证 |
|---|---|---|
| 三端骨架可构建、可启动 | 三端目录 + Dockerfile + README | `mvn test`、`pytest`、`npm run build` 全通过；三端实机启动见会话总结 |
| 平台层健康检查 | `GET /api/v1/health`（平台 + 算法降级语义） | `HealthServiceTest` + 集成测试 + 实机 curl |
| 算法层 `/health` | `GET /health`、`/ready` | `test_health.py` + 实机 curl |
| 增量/全量导入 | `IngestService.run`（mode=full/incremental + 水印状态库） | `test_ingestion.py` 5 项 |
| 字段映射可配置 | `MappingConfig` + `config/mapping.*.json` + 平台层版本化保存 | `test_mapping.py`、映射校验/保存集成测试 |
| 错误行可定位、可重试 | `RowError`（row_no/line_no/field/code）+ `retry_lines` | `test_ingestion.py`、`POST /ingest/jobs/{id}/retry` 集成测试 |
| 分类分级可配置可审计 | `classification_rules.json`（版本 + 签名）+ `ClassificationAudit` | `test_classification.py`、`GET /classify/ruleset` |
| 敏感字段脱敏/加密出域 | `Desensitizer`（mask/hash/tokenize/drop，安全默认强制降级） | `test_masking.py` |
| 未授权字段不得进入明文通道 | `build_plaintext_projection` / `assert_pprl_input` | `test_masking.py`、`POST /plaintext/projection` |
| 质量报告含逐字段空值率与异常样例 | `QualityChecker`（字段级 null_rate/format_error_rate + 脱敏样例） | `test_quality.py` |
| 不达标可阻断对齐 | `QualityReport.blocking` + 流水线闸门清空 `records` | `test_pipeline.py`、`test_quality.py` |
| 每功能配测试并单独提交 | 测试与实现分离提交（数量以 `git log` 为准） | `git log` |
| 会话总结 | `agent_doc/sessions/2026-12-07-S1三端骨架与模块A.md` | — |

## 4. 范围内的设计约束

1. **敏感数据不落平台库**：平台层只存计数、行号、字段名、映射签名与脱敏摘要，不存业务记录值。
2. **域内/出域分离**：算法层产出「域内标准记录」（供 PPRL/ER 使用）与「可出域脱敏记录」两份产物，闸门未通过时两者都置空。
3. **规则可追溯**：分级规则集带 version + SHA-256 签名，映射配置带 version + 签名，每次导入/映射变更写入审计。
4. **算法层不可用即降级**：平台健康检查返回 `degraded` 而非 5xx；导入任务落 FAILED 记录并审计留痕。
5. **任务状态可解释**：`SUCCEEDED` 只授予「确实处理完成」的运行——增量空跑（行被水位/已存键正确跳过）为 `SUCCEEDED`；重试必须覆盖全部请求物理行，覆盖不足或算法层跳过未命中行判 `PARTIAL`。
6. **错误清单不含可关联标识**：平台库 `errors_json` 只保留 `row_no/line_no/code/field/source_field`；行级无盐哈希 `raw_digest` 不作为持久化字段（可跨任务关联、可离线猜测）。历史任务错误样本被截断时，重试拒绝静默按样本执行。

## 5. 不在本 Issue 范围

- 模块 B/C/D/E 的算法实现（S2~S5）
- 真实政务数据接入（进口/物流/外汇数据可得性待确认）
- RBAC 授权（S5 前以 `X-Operator` 留痕过渡）
- 生产级密码学（Paillier/PSI 原型在 S2，生产外采）