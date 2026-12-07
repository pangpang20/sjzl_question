# PR #3 复审 Required「重试回退键版本」端到端复核（2026-12-07）

## 触发

A2A 复审意见（PR #3，head `43bad542`）指出 Required 未闭合：
`algo/app/a_ingest/ingestion.py` 的 `IngestStateStore.flush` 以 `entry["keys"].update(keys)`
无条件覆盖，重试较旧失败行会把已存储的较新键版本回退，后续增量重复导入较新记录
（复审实测：键版本 `2024-03-05` 被回退为 `2024-03-01`，再次增量 `accepted=1 / skipped_unchanged=0`）。

## 复核结论

1. **该缺陷在当前 PR head `43bad542` 已被 `e7d058f` 修复**：
   - `flush` 按键做「只进不退」合并（`_version_is_newer` 比较归一化后的瞬时）；
   - `run()` 在重试路径（`only_line_nos` / 增量）仍按已知键去重，较旧版本计入
     `skipped_stale_version_rows` 并跳过，不写入 `new_keys`；
   - 同一次运行内同键多版本时 `new_keys` 也只保留最新。
2. **端到端复现（真实执行，head 代码）**：
   增量 accepted 较新记录（2024-03-05） → 重试同自然键的较旧失败行（2024-03-01，修正为合法值）
   → 再次增量导入较新记录，结果 `accepted=0 / skipped_unchanged=1`，状态键版本保持
   `2024-03-05T00:00:00`，无重复导入。
3. **反向验证（缺陷语义可被用例捕获）**：把 `_version_is_newer` 还原为「恒真」并让 `flush`
   退回 `keys.update(keys)` 后，同一复现路径得到 `step2 accepted=1`、
   `step3 accepted=1 / skipped_unchanged=0`，与复审实测症状一致，断言失败。
   说明新增用例确实能拦截该回归，而非同义反复。

## 本轮改动

- `algo/tests/test_retry_consistency.py` 新增
  `test_retry_older_row_then_incremental_does_not_reimport_newer`：
  完整覆盖「较新记录已导入 → 重试较旧失败行 → 再次增量」三步，断言
  `accepted_rows=0`、`skipped_stale_version_rows=1`、`skipped_unchanged_rows=1`
  以及状态键版本不被回退。

## 测试结果（实际执行）

| 端 | 命令 | 结果 |
| --- | --- | --- |
| 算法 | `python3 -m pytest -o addopts="" -q`（algo/） | **132 passed**，exit 0 |
| 算法 | `python3 -m pytest tests/test_retry_consistency.py -q` | 8 passed |

本轮仅改动算法层测试，未改平台 / 前端代码，未重跑 Maven / npm（上一轮记录 22 / 11 通过）。

## 工作分支说明

平台为本轮准备的 worktree 位于 `feat/issue-1-pr-3`（基线 `1.0.0.0`@`f5ef54b`），
而 PR #3 的 head 是 `feat/issue-1-pr-2`@`43bad542`（已含前几轮修复）。为避免向基线分支
提交、并让修复真正落到 PR #3，本轮在 PR head 分支上追加提交并推送。

## 未解决 / 风险

- **CI 工作流仍未安装**：`.github/workflows/ci.yml` 需要具备 `workflow` scope 的凭据，
  当前 token 推送被 GitHub 拒绝（详见上一轮会话记录），只能保留 `docs/issue-1/ci-workflow.yml`
  供维护者安装。
- `IngestService.retry()`（基于内存 `rejected` 重放，不经文件）仍未接线到 API，也不写状态；
  当前 API 重试走 `retry_lines`，故不构成本次 Required 缺陷，但该方法为潜在重复入口，后续可考虑废弃/收敛。
- Sourcery 另有「平台超时导致算法已推进水印而平台记失败」的 High 建议，属跨端幂等/对账设计，
  不在本轮范围。