# PR #4 复审（head 2e93f86）收尾：Optional 4 项 + Nit 2 项

## 背景

QA 在 head `2e93f86` 给出复审结论：代码侧 Required 已闭环（algo 131 passed），唯一阻断项为 CI 门禁
（`.github/workflows/ci.yml` 未落库，会话凭据缺 `workflow` scope）。同一评论列出 4 项 Optional 与 2 项 Nit。
本次按该评论逐项处置。

## 已实现并验证

| 项 | 位置 | 处置 | 验证 |
|---|---|---|---|
| Optional：`state()` 读取未加锁，`known_keys` 快照可能与并发 `flush` 不一致 | `algo/app/a_ingest/ingestion.py` | 读侧与 `flush` 共用同一把 `RLock`，返回独立副本（`keys` 复制），`watermark()` 同样持锁读取 | 新增 `test_state_snapshot_is_isolated_from_concurrent_flush`（先红：快照被后续 flush 改写；后绿） |
| Optional：修复前落盘的 `+08:00` 键版本与归一后版本字符串不等 → 该行每次增量重复接受 | `algo/app/a_ingest/ingestion.py` | 新增 `_normalize_version()`，在载入、`state()` 读取、`flush()` 比较/写入三处归一；落盘统一为 UTC naive | 新增 `test_legacy_offset_key_versions_are_normalized_before_compare`（先红：`accepted=2`；后绿：`accepted=0 / skipped_unchanged=2`，落盘版本无偏移） |
| Optional：`pipeline.py` 重复实现 `masking` 的超等级判定 | `algo/app/a_governance/masking.py`、`algo/app/a_ingest/pipeline.py` | 新增唯一判定入口 `is_over_plaintext_level()`；`Desensitizer._effective_action` 与 pipeline 明文通道自检均消费它（pipeline 改为读 `MaskingApplied.forced`） | 新增 `test_over_plaintext_level_is_single_judgement_entry`（先红：`ImportError`）与 `test_plaintext_warning_driven_by_forced_masking_decisions`（`plaintext_max_level=L1` 时 `biz_no` 触发告警）；既有 `test_normally_masked_pipeline_has_no_plaintext_channel_warning` 保持通过 |
| Optional：重试路径 `catch (AlgoUnavailableException) { throw e; }` 空转，失败无落库/审计 | `platform/.../IngestJobService.java` | 抽出 `persistFailedJob()` + `failureDetail()`；`run()` 与 `retry()` 同路径落 `FAILED` 任务，retry 额外记 `INGEST_RETRY_FAILED` 审计（含 `retry_of_job_id`/`retried_line_nos`） | 新增 `retryRecordsFailedJobAndAuditWhenAlgoUnavailable`（先红：`jobMapper.insert` 未发生；后绿） |
| Nit：`algo/app/common/errors.py`、`V2__ingest_job_failed_lines.sql` 缺末行换行 | 两个文件 | 补 `\n` | 文件末尾字节校验 |
| Nit：`.gitignore` 整目录忽略 `.skills/` 会吃掉将来显式提交的项目技能目录 | `.gitignore` | 收窄为按物化产物类型忽略（`FALLBACK.md`/`references/`/`scripts/`/`templates/`）；`git check-ignore` 验证 `.skills/<name>/SKILL.md` 不再被忽略，`FALLBACK.md` 与 `references/` 仍忽略 | `git check-ignore -v --stdin` 实测 |

## 测试结果（本会话实测）

| 套件 | 命令 | 结果 |
|---|---|---|
| algo | `cd algo && python3 -m pytest` | `135 passed in 0.42s`（基线 131 + 4） |
| platform | `JAVA_HOME=<Temurin 17> mvn -B -ntp test` | `Tests run: 26, Failures: 0, Errors: 0`，`BUILD SUCCESS` |
| web | `cd web && npm ci && npm run test && npm run build` | `10 passed`；`vite build` 成功 |

环境说明：本机默认只有 JDK 11/25（JDK 25 下 Mockito/lombok 均不可用），本次临时下载 Temurin
17.0.21.1 至 `/tmp` 用于平台测试；未改动 `platform/pom.xml`（曾临时加 `-proc:full` 验证后已还原，工作区无差异）。

## 未实现 / 有风险

1. **CI 门禁仍未落库（环境级：凭据缺 `workflow` scope）**：`.github/workflows/ci.yml` 已编写并本地校验
   （三个 job 分别覆盖本次实跑的三条命令），但推送被远端拒绝：
   `refusing to allow a Personal Access Token to create or update workflow '.github/workflows/ci.yml' without 'workflow' scope`。
   按安全约束未更换/探测其它 token，也未反复重试。文件保留在工作区未跟踪状态，需具备 `workflow` scope
   的 classic PAT 或维护者手工添加后合入。本地提交已回退，PR head 与远端一致（`80de3f5`）。
2. **分支守卫 fail-open（环境级）**：`grape git push` 报 `kernel port 'pipeline' 未绑定`（fail-closed），
   按守卫恢复指引以 `BRANCH_GUARD_ALLOW_UNVERIFIED=1` 显式放行；该次推送未执行分支租约/漂移校验，
   已按技能要求在评论与会话记录中留痕并上报。
3. 平台层本轮逻辑改动仅在 JDK17 下实测；CI 落库后由 Actions 复跑确认。

## Git 提交

- `b8e0b18` test(#1)：复审 4 项 Optional 回归先行（state 快照隔离 / 存量偏移版本 / 超等级单入口 / 明文告警来源）
- `47df30a` fix(#1)：状态库读侧加锁返回副本，键版本归一后比较并回写
- `5f10660` fix(#1)：超等级判定收敛到 `masking.is_over_plaintext_level`，pipeline 只消费 `forced`
- `c8fede0` test(#1)：重试路径算法层不可用须落 FAILED 任务与 `INGEST_RETRY_FAILED` 审计（先红）
- `3a3bba3` fix(#1)：重试失败复用 `persistFailedJob` 留痕并补审计，删除空 catch
- `80de3f5` chore(#1)：补文件末换行并将技能物化忽略收窄为按类型忽略
- 文档：本文件

远端 head：`80de3f5`（`feat/issue-1-pr2-fix` → `1.0.0.0`）。