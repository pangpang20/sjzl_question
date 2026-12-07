# Issue #1 · S1 实施计划

## 1. 分层职责划分（本阶段决策）

| 能力 | 落点 | 理由 |
|---|---|---|
| 模块 A 清洗/标准化/分级/脱敏/质量 | 算法层（Python） | 清洗逻辑与后续 PPRL 编码、ER 特征共享同一份字段契约与标准化函数，避免 Java/Python 双实现漂移 |
| 模块 A 编排、任务状态、映射配置版本化、审计 | 平台层（Java） | 事务、审计、权限是平台职责；平台只处理元数据，不接触业务明文 |
| 工作台呈现 | 前端（Vue3） | 健康状态与导入任务列表先行，S5 扩展嫌疑清单/画像 |

> 与技术方案 §2.2「A 数据接入与标准化：平台层 + Spark」的差异：本阶段以「平台层编排 + 算法层清洗引擎」落地，
> Spark 留待百万级批量场景引入（同一接口可平滑替换为 Spark 作业）。该差异已在此记录，供方案评审确认。

## 2. 目录与调用链

```
web (5173) --/api--> platform (8081) --REST--> algo (8080) --> PostgreSQL / 文件系统
```

- 跨层契约：`contracts/alignment.proto`（gRPC 主通道，S2 起启用；S1 用 REST 实现同一语义）。
- 算法层对外契约统一 snake_case；平台层 DTO 使用 `@JsonNaming(SnakeCaseStrategy)` 保持同构。

## 3. 实施步骤（实际执行顺序）

1. 盘点现状（仓库仅 `docs/`）与基线分支 `1.0.0.0`，确认分支 `feat/issue-1`。
2. 建立目录骨架与跨层契约（`contracts/`、`deploy/`）。
3. 模块 A 契约测试先行 → 实现 → 全绿（`algo/`，114 项）。
4. 平台层契约测试先行 → 实现 → 全绿（`platform/`，17 项，含 H2 集成测试）。
5. 前端契约测试先行 → 实现 → 全绿（`web/`，10 项 + `npm run build`）。
6. 三端实机联调：算法层 → 平台层（H2 test profile）→ 前端静态预览。
7. 文档（本目录 + 根 README）与会话总结，按功能分次提交。

## 4. 数据库设计（S1 范围）

| 表 | 关键列 | 说明 |
|---|---|---|
| `ingest_job` | job_ref / source_sys / mode / status / counts / errors_json / mapping_signature / source_ref | 导入任务留痕，不含业务明文 |
| `field_mapping` | source_sys + version（唯一）/ signature / config_json / enabled | 映射版本化，可回溯某批次使用的映射 |
| `audit_log` | op / operator_id / target / dp_epsilon / detail | 只追加；`dp_epsilon` 预留模块 B 的 DP 参数留痕 |

迁移：`platform/src/main/resources/db/migration/V1__module_a_init.sql`（Flyway，启动自动执行）。
JSON 明细统一 `TEXT` 承载以兼容测试用 H2；生产 PostgreSQL 可按需增加 `::jsonb` 表达式索引（非必需，S4 视查询压力再定）。

## 5. 风险与缓解

| 风险 | 现状 | 缓解 |
|---|---|---|
| 环境无 Docker/PostgreSQL | 已发生（沙箱无 docker、无 psql） | 集成测试用 H2 PostgreSQL 兼容模式验证 MyBatis-Plus 与 SQL；Postgres 实库验证列入待办 |
| 环境无 JDK17/Maven | 已发生（系统仅 JDK11） | 在仓库外 `.toolchain/` 下载 OpenJDK 17.0.2 + Maven 3.9.9（gitignore），已实测编译/测试 |
| 映射配置与代码漂移 | — | 映射合法性由算法层统一校验，平台保存前强制走 `/meta/mappings/validate` |
| 分级规则误配导致明文出域 | — | 脱敏「安全默认」：高于明文等级的 `keep` 强制降级为 `mask`，并记录 `forced=true` |
| 质量阈值过严误阻断 | — | 阈值可配置（`QualityThresholds`），默认值仅首版建议，试点后调优 |

## 6. 后续里程碑衔接

- S2：在 `algo/app/` 增加 `pprl/`（分块 HMAC、q-gram 布隆、PSI-CA、Paillier、Fellegi-Sunter、DP），并启用 gRPC 主通道（契约已在 `contracts/alignment.proto` 定义）。
- S3：`er/`（LSH 候选对、LF/Snorkel、Ditto 基线、GAT、ILP、冲突消解、MDM 全局 ID）。
- S4：`fraud/`（回流环、价格分位、三流比对、团伙评分、嫌疑清单），数据不可得时用合成数据实现逻辑、只替换接入层。
- S5：工作台页面 + MDM 落库 + RBAC/审计检索 + 试点核查闭环。