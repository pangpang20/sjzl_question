-- 审查修复（PR #2 Critical/Required）：
-- 1) errors_truncated 标记错误清单是否被采样上限截断；
-- 2) failed_line_nos_json 保存全部失败行物理行号，保证按行重试可覆盖全量失败行（不受采样上限限制）。
ALTER TABLE ingest_job ADD COLUMN IF NOT EXISTS errors_truncated BOOLEAN DEFAULT FALSE;
ALTER TABLE ingest_job ADD COLUMN IF NOT EXISTS failed_line_nos_json TEXT;