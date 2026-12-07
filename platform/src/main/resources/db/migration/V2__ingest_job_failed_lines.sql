-- 审查修复（PR #2 Critical/Required）：
-- 1) errors_truncated 标记错误清单是否被采样上限截断；
-- 2) failed_line_nos_json 保存全部失败行物理行号，保证按行重试可覆盖全量失败行（不受采样上限限制）。
ALTER TABLE ingest_job ADD COLUMN IF NOT EXISTS errors_truncated BOOLEAN DEFAULT FALSE;
ALTER TABLE ingest_job ADD COLUMN IF NOT EXISTS failed_line_nos_json TEXT;
-- 3) 回填存量：历史 errors_json 可能早于写时脱敏，遗留业务明文（message / 字段值）。
--    按「行号/字段/错误码/摘要指纹」白名单重建；无法解析的历史 JSON 一律清空为 []，避免明文在库留存。
--    （生产为 PostgreSQL；本地 H2 测试以 schema-h2.sql 建表，不执行本迁移。）
DO $$
DECLARE
    rec RECORD;
BEGIN
    FOR rec IN SELECT id, errors_json FROM ingest_job
                WHERE errors_json IS NOT NULL AND btrim(errors_json) <> ''
    LOOP
        BEGIN
            UPDATE ingest_job
               SET errors_json = COALESCE(
                     (SELECT jsonb_agg(jsonb_strip_nulls(jsonb_build_object(
                                 'source_sys', elem->'source_sys',
                                 'row_no', elem->'row_no',
                                 'line_no', elem->'line_no',
                                 'raw_digest', elem->'raw_digest',
                                 'errors', COALESCE(
                                     (SELECT jsonb_agg(jsonb_strip_nulls(jsonb_build_object(
                                                 'code', field_elem->'code',
                                                 'field', field_elem->'field',
                                                 'source_field', field_elem->'source_field')))
                                        FROM jsonb_array_elements(COALESCE(elem->'errors', '[]'::jsonb)) AS field_elem),
                                     '[]'::jsonb))))
                        FROM jsonb_array_elements(rec.errors_json::jsonb) AS elem),
                     '[]'::jsonb)::text
             WHERE id = rec.id;
        EXCEPTION WHEN others THEN
            UPDATE ingest_job SET errors_json = '[]' WHERE id = rec.id;
        END;
    END LOOP;
END $$;
