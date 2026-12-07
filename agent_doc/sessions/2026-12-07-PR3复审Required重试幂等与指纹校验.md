# PR #3 复审 Required 收口：重试幂等 + 源行指纹校验 + 键版本不回退（2026-12-07）

## 背景

PR #3 复审（Sourcery 评论）在上一轮修复后仍剩 2 项 Required，均判定为「重试路径绕过一致性约束」：

1. **重复/重叠重试重复输出记录；源变更后按物理行号重试可导入无关行**
   `retry_lines` 以 `bypass_watermark=True` 跳过水印与已知键去重，且重试只下发物理行号、不校验 `raw_digest`。
   - 同一失败行成功后再重试 / 两路重试重叠 → 同一行被再次接受并输出（重复记录）；
   - 原文件在两次尝试之间被改写 → 该物理行已是另一条合法记录，算法照单接受，并把它的自然键写进增量状态（导入无关数据、污染后续去重）。
2. **重试把较旧键版本写入 new_keys，flush 无条件覆盖较新版本**
   较新版本同键记录已导入后，重试较旧失败行会把旧版本写进 `new_keys`，`flush` 的 `entry["keys"].update(keys)` 直接覆盖，
   后续增量把较新记录当「未见过」重新导入 → 重复数据。

## 改动

### 算法层 `algo/`

- `app/common/errors.py`：抽出 `raw_digest(raw_row)`（`RowError.build` 与重试校验共用同一口径）。
- `app/a_ingest/ingestion.py`
  - `IngestResult` 新增 `failed_line_digests`（全量失败行 `line_no -> raw_digest`，不受 errors 采样上限截断）与
    `skipped_stale_version_rows`；两者均进入 `as_dict()`。
  - `run(..., expected_digests=..., only_line_nos=..., bypass_watermark=...)`：
    - 重试行先按 `raw_digest(source_row.values)` 校验内容，不一致 → 新错误码 `RETRY_SOURCE_CHANGED`，
      该行拒绝导入、不写键、不推进水印；
    - 去重条件改为「重试 **或** 增量」，即重试只绕水印、不绕幂等：已成功导入的自然键按 `skipped_unchanged_rows` 跳过；
      已存储**更新**版本的键按 `skipped_stale_version_rows` 跳过，不再用旧版本覆盖；
    - 同一运行内 `new_keys` 也按版本取最大，避免后出现的旧版本覆盖先出现的新版本。
  - `IngestStateStore`
    - `flush` 的键合并不再 `update`，而是「仅当候选版本更新时写入」（`_version_is_newer`，按 UTC 瞬时比较，空版本视为最旧）；
    - 新增 `source_lock(source_sys)`：`run` 全程「读状态 → 处理 → 落状态」按数据源串行，重叠重试不会各自读到「键尚未写入」的快照；
    - 落盘改为写临时文件 + `fsync` + `os.replace`，并发刷新不会留下半个 JSON。
  - `retry_lines(request, line_nos, expected_digests=None)` 透传指纹并强制走重试语义。
- `app/schemas.py`：`RetryRequest.expected_digests: dict[int, str] | None`。
- `app/api/ingest.py`：`/ingest/retry` 透传 `expected_digests`。

### 平台层 `platform/`

- `IngestJob.failedLineDigestsJson` + Flyway `V3__ingest_job_failed_line_digests.sql` + `schema-h2.sql` 同步列。
- `IngestJobService`
  - `persist`：落 `failed_line_digests_json`（优先算法层全量字段，缺失时从采样 `errors[].raw_digest` 回退）；
  - `retry`：把本次请求行的指纹作为 `expected_digests` 下发算法层；
  - `resolveStatus`：重试分支改为「接受 + 幂等跳过（unchanged/stale）≥ 请求行数 → SUCCEEDED」，否则 PARTIAL
    （重复重试的无操作成功不再误判 PARTIAL）；普通零接受运行计入 stale 跳过证据。

### 文档

- `docs/issue-1/spec.md`：错误行 AC 补充 `raw_digest` 与「幂等 + 源行指纹校验」。

## 测试

### 算法层（实际执行）

新增 `algo/tests/test_retry_consistency.py`（6 项）与 `test_api.py::test_ingest_retry_rejects_row_when_digest_mismatch`：

| 用例 | 断言 |
| --- | --- |
| `test_repeated_retry_does_not_emit_duplicate_records` | 同一失败行重试两次：首次 accepted=1，第二次 accepted=0 / records 空 / skipped_unchanged=1 |
| `test_retry_rejects_row_whose_content_changed` | 摘要匹配时照常按原错误拒绝（`USCC_INVALID`）；行被改写 → `RETRY_SOURCE_CHANGED`、不写新键 |
| `test_retry_older_version_does_not_overwrite_newer_key` | 已存 03-05，重试 03-01 → `skipped_stale_version_rows=1`、状态仍 03-05 |
| `test_within_run_key_versions_keep_newest` | 同批 03-05、03-04 → 状态保留 03-05 |
| `test_flush_merges_key_versions_keeping_newest` | flush 旧版本不覆盖，新版本可推进 |
| `test_concurrent_flush_preserves_highest_watermark_and_valid_json` | 5 线程并发 flush → 最高水印 + 文件仍为合法 JSON |
| `test_overlapping_retries_accept_row_once` | 两线程同时重试同一行 → 合计 accepted=1、records=1 |
| `test_ingest_retry_rejects_row_when_digest_mismatch`（API） | 契约字段 `expected_digests` 生效 |

- 红：实现前 `pytest tests/test_retry_consistency.py tests/test_api.py` → 6 failed（`failed_line_digests` KeyError / `expected_digests` 参数不存在 / 重复输出）。
- 绿：实现后同命令全通过；全量 `python3 -m pytest` → **131 passed**（0.47s）。

### 平台层（未执行，环境限制）

容器仅有 JDK 11，无 `mvn`、无 JDK17 包；尝试 `dnf install java-17-openjdk-headless` 无匹配，
从 Adoptium 下载 JDK17 受网络限速（420s 仅 14MB/约 190MB），无法在本次会话完成构建。

新增/修改的 `IngestJobServiceTest` 用例（`runScrubsPlaintextFromErrorsAndPersistsAllFailedLines` 增加指纹断言、
`retrySendsExpectedDigestsForRequestedFailedLines`、`repeatedRetryOfAlreadyImportedLineIsSuccessNotPartial`）
**未执行**，需在 JDK17/CI 环境复跑。

## 已知边界

- 平台若对「把源文件改好后再对原任务重试」的用法，会因 `raw_digest` 不匹配而拒绝该行（这正是复审要求：源变更不得按行号导入）；
  修复数据的正确路径是重新导入源文件（增量会按自然键+版本正常处理），不是对旧任务重试。
- 历史任务（`failed_line_digests_json` 为空）退回采样错误清单中的 `raw_digest`，超出采样上限的行无指纹可校验——只能专项重导。
- 指纹为 16 位截断 sha256，与既有 `RowError.raw_digest` 同口径；不含字段明文，可直接落平台库。
- `.github/workflows/ci.yml` 仍需维护者安装（本 token 缺 `workflow` scope），配置仍在 `docs/issue-1/ci-workflow.yml`。

## Git 提交

- `test(#1): 重试幂等与源行指纹校验回归测试（红）`
- `fix(#1): 重试按幂等去重并校验 raw_digest，键版本只进不退`
- `feat(#1): 平台层落/下发失败行指纹并修正重试状态（V3）`
- `docs(#1): 补 PR3 复审 Required 会话记录与 AC`