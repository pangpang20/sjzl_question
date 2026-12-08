-- 失败行重试需覆盖 errors_json 截断之外的失败行：单独持久化全量失败物理行号。
-- 注意：历史行只能从可能被 max_error_samples 截断的 errors_json 推导，无法完整回填；
--       平台层 IngestJobService.failedLineNumbers 对 rejected_rows > 样本数的历史任务拒绝重试（提示重新导入）。
ALTER TABLE ingest_job ADD COLUMN IF NOT EXISTS failed_line_nos_json TEXT;
