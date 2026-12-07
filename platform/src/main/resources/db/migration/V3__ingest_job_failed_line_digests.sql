-- PR #3 复审 Required：失败行重试必须校验源行未被改写。
-- 保存全部失败行的内容指纹（line_no -> raw_digest），重试时随 expected_digests 下发；
-- 源文件在两次尝试之间变更（同一物理行已不是原始失败行）时拒绝导入，避免导入无关数据。
ALTER TABLE ingest_job ADD COLUMN IF NOT EXISTS failed_line_digests_json TEXT;