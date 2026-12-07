-- 失败行重试需覆盖 errors_json 截断之外的失败行：单独持久化全量失败物理行号。
ALTER TABLE ingest_job ADD COLUMN IF NOT EXISTS failed_line_nos_json TEXT;