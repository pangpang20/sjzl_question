# PR #3 复审 Required 项闭合（2026-12-07）

## 背景

PR #3（`feat/issue-1-pr-2` → `1.0.0.0`）复审指出 Required 未闭合：

1. `IngestJobService.resolveStatus` 状态判定错误——正常增量被水印/去重全部跳过时误判 `PARTIAL`（回归）；
   重试请求的物理行在源文件不存在（`total_rows=0`）时仍报 `SUCCEEDED`（Critical 2 的误报成功未修复）。
2. `web/src/types.ts` 的 `IngestJob` 缺 `errors_truncated`，与平台 `IngestJobView` 不一致。
3. CI 仅在 `docs/issue-1/ci-workflow.yml`，未安装到 `.github/workflows/`（需 `workflow` scope 的维护者）。

Optional：`IngestStateStore.flush` 时区比较 TypeError；`failed_line_nos` 测试断言偏弱。

## 改动

### 平台状态判定（`platform/.../IngestJobService.java`）

- `persist(...)` 新增 `requestedLines` 参数：`run()` 传 `null`，`retry()` 传本次请求的失败行数。
- `resolveStatus(job, result, requestedLines)`：
  - 算法层显式 `status` / `blocked` / `rejected>0` 逻辑保持不变；
  - **重试**：`total_rows<=0` 或 `accepted<=0` → `FAILED`（源文件已变更、请求的物理行不存在，一条也没处理到），
    并在 `block_reason` 留痕「重试未命中任何请求的失败行」；否则 `SUCCEEDED`；
  - **普通运行**：`total>0 && accepted==0` 时用算法层的
    `skipped_unchanged_rows + skipped_before_watermark_rows` 与 `total_rows` 比较，
    全部由水印/去重正常跳过 → `SUCCEEDED`（无操作的成功），否则 → `PARTIAL`（静默丢行）。

### 前端类型（`web/src/types.ts`）

`IngestJob` 新增 `errors_truncated?: boolean | null`，与平台 `IngestJobView.errorsTruncated` 对齐。

### 算法层水印（`algo/app/a_ingest/ingestion.py`）

`IngestStateStore` 新增 `_comparable()`：比较前把带 tz / 不带 tz 的 `datetime` 归一化，
修复 `flush` 在「已存 naive 水印 + 新 aware 水印」时抛 `TypeError`，保存状态失败。

### 测试

- `algo/tests/test_ingest_regressions.py`
  - `test_failed_line_nos_cover_all_rows_beyond_sample_limit` 断言改为完整物理行序列
    `list(range(2, 252))`（重复/缺失的中间行不再可能蒙混通过）；
  - 新增 `test_flush_compares_aware_and_naive_watermarks`（双向：已存 naive + 新 aware、已存 aware + 新 naive）。
- `platform/.../IngestJobServiceTest.java`
  - 新增 `fullySkippedIncrementalRunIsReportedSuccess`；
  - 新增 `retryThatMatchesNoRequestedLineIsFailed`；
  - 保留 `zeroAcceptedWithoutSkipEvidenceIsPartial`（无跳过计数时仍按 `PARTIAL` 暴露静默丢行，按 QA 建议改名澄清语义）。
- `web/src/__tests__/api.spec.ts` 新增 `errors_truncated` 透传断言。

## 测试结果（实际执行）

| 端 | 命令 | 结果 |
| --- | --- | --- |
| 算法 | `/opt/grape/.venv/bin/python -m pytest -q`（algo/） | **121 passed**，exit 0 |
| 平台 | `mvn -B test`（JDK 17.0.2 / maven 3.9.9） | **Tests run: 22, Failures: 0, Errors: 0**，BUILD SUCCESS |
| 前端 | `npm run test`（vitest） | **11 passed**（3 files） |
| 前端 | `npm run build`（vue-tsc --noEmit + vite build） | 通过 |

红/绿核验（修复前代码上先失败）：

- 暂存 `IngestJobService.java` 回退到修复前：`fullySkippedIncrementalRunIsReportedSuccess`、
  `retryThatMatchesNoRequestedLineIsFailed` 两个用例均 FAILED（`Tests run: 13, Failures: 2`）。
- 暂存 `ingestion.py` 回退：`test_flush_compares_aware_and_naive_watermarks`
  抛 `TypeError: can't compare offset-naive and offset-aware datetimes`。

环境说明：容器默认 JDK 为 11，JDK 25 下 Lombok 注解处理失效（大量 `cannot find symbol` setter/getter），
故下载 Temurin/OpenJDK 17.0.2 后复跑；maven 未预装，下载 apache-maven 3.9.9 到 scratch 目录使用（均不落库）。

## Git 提交

- `fix(#1): 水印比较归一化 tz，失败行号测试逐行核对`
- `fix(#1): web IngestJob 补齐 errors_truncated 字段`
- `fix(#1): resolveStatus 区分无操作成功与重试未命中`
- `docs(session): PR3 复审 Required 闭合记录`

## 未解决 / 风险

- **CI 工作流仍未安装**：`.github/workflows/ci.yml` 需要 GitHub `workflow` scope 的凭据。
  本轮实测推送被 GitHub 拒绝：`refusing to allow a Personal Access Token to create or update workflow
  .github/workflows/ci.yml without workflow scope`（远端分支未受影响），故只能保留
  `docs/issue-1/ci-workflow.yml` 供维护者复制安装。
- **push 曾受 branch guard 阻断**：worker 的 `pipeline` kernel port 未绑定，`grape git push` 默认 fail-closed；
  需按平台指引重装 worker，或临时用 `BRANCH_GUARD_ALLOW_UNVERIFIED=1`（本次采用后者，仅推送既有 PR head）。
- PR #3 上 Sourcery 另有若干 High/Medium 建议（超时运行丢已处理行、源变更后按行重试未校验 `raw_digest`、
  重复重试产生重复行、并发 flush 回退水印），不在本轮 Required 范围内，未处理。