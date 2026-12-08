"""导入编排契约：全量/增量、错误行定位、失败重试、严格模式。"""

from __future__ import annotations

import json
import threading
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timedelta, timezone
from pathlib import Path

import pytest

from app.a_ingest.ingestion import IngestError, IngestRequest, IngestService, IngestStateStore
from app.a_ingest.mapping import MappingRegistry
from tests.conftest import CONFIG_DIR, CUSTOMS_CSV


@pytest.fixture
def service(tmp_path) -> IngestService:
    registry = MappingRegistry(str(CONFIG_DIR))
    return IngestService(registry, state_store=IngestStateStore(str(tmp_path / "state.json")))


def test_full_import_reports_accepted_and_located_errors(service):
    result = service.run(IngestRequest(source_sys="customs_declaration", content=CUSTOMS_CSV))

    assert result.total_rows == 3
    assert result.accepted_rows == 2
    assert result.rejected_rows == 1
    assert result.mapping_version == "1"
    assert result.mapping_signature

    error = result.errors[0]
    assert error["row_no"] == 2
    assert error["line_no"] == 3  # 表头占第 1 行
    assert error["errors"][0]["field"] == "uscc"
    assert error["errors"][0]["code"] == "USCC_INVALID"


def test_accepted_record_is_standardized_and_traceable(service):
    result = service.run(IngestRequest(source_sys="customs_declaration", content=CUSTOMS_CSV))

    record = result.records[0]

    assert record["uscc"] == "91310000MA1K35Q123"
    assert record["ent_name"] == "深圳市远航进出口有限公司"
    assert str(record["amount"]) == "125000.500000"
    assert record["currency"] == "USD"
    assert record["_source_row_no"] == 1
    assert record["_source_fields"]["uscc"] == "境内收发货人代码"
    assert record["_mapping_signature"] == result.mapping_signature


def test_unmapped_columns_become_warning(service):
    content = "报关单号,境内收发货人代码,境内收发货人名称,未知列\nC1,91310000MA1K35Q123,甲公司,x\n"

    result = service.run(IngestRequest(source_sys="customs_declaration", content=content))

    assert result.unmapped_columns == ["未知列"]
    assert any("未配置映射" in item for item in result.warnings)


def test_incremental_import_filters_by_watermark(service):
    request = IngestRequest(
        source_sys="customs_declaration",
        content=CUSTOMS_CSV,
        mode="incremental",
        since=datetime(2024, 3, 2),
    )

    result = service.run(request)

    assert result.skipped_before_watermark_rows == 1
    assert result.accepted_rows == 1
    assert result.records[0]["source_record_key"] == "CUS2024003"
    assert result.watermark_out == datetime(2024, 3, 3)


def test_incremental_import_filters_by_aware_since(service):
    request = IngestRequest(
        source_sys="customs_declaration",
        content=CUSTOMS_CSV,
        mode="incremental",
        since=datetime(2024, 3, 2, 8, tzinfo=timezone(timedelta(hours=8))),
    )

    result = service.run(request)

    assert result.skipped_before_watermark_rows == 1
    assert result.accepted_rows == 1
    assert result.records[0]["source_record_key"] == "CUS2024003"
    assert result.watermark_out == datetime(2024, 3, 3)


def test_incremental_second_run_skips_unchanged_rows(service):
    service.run(IngestRequest(source_sys="customs_declaration", content=CUSTOMS_CSV))

    second = service.run(IngestRequest(source_sys="customs_declaration", content=CUSTOMS_CSV, mode="incremental"))

    assert second.accepted_rows == 0
    assert second.skipped_before_watermark_rows == 1
    assert second.skipped_unchanged_rows == 1


def test_strict_mode_blocks_whole_batch(service):
    result = service.run(IngestRequest(source_sys="customs_declaration", content=CUSTOMS_CSV, strict=True))

    assert result.blocked is True
    assert "严格模式" in result.block_reason
    assert result.records == []
    assert result.accepted_rows == 0


def test_retry_reprocesses_only_failed_lines(tmp_path):
    registry = MappingRegistry(str(CONFIG_DIR))
    service = IngestService(registry, state_store=IngestStateStore(str(tmp_path / "state.json")))
    path = tmp_path / "customs.csv"
    path.write_text(CUSTOMS_CSV, encoding="utf-8")

    first = service.run(IngestRequest(source_sys="customs_declaration", path=str(path)))
    failed_line = first.errors[0]["line_no"]
    assert first.rejected_rows == 1

    # 修复源文件后按物理行重试
    fixed = CUSTOMS_CSV.replace("CUS2024002,12345", "CUS2024002,91310000MA1K35Q123")
    path.write_text(fixed, encoding="utf-8")
    retried = service.retry_lines(IngestRequest(source_sys="customs_declaration", path=str(path)), [failed_line])

    assert retried.rejected_rows == 0
    assert retried.accepted_rows == 1
    assert retried.skipped_not_retried_rows == 2
    assert retried.job_ref.startswith("retry-")


def test_retry_rejects_empty_line_list(service):
    with pytest.raises(IngestError):
        service.retry_lines(IngestRequest(source_sys="customs_declaration", content=CUSTOMS_CSV), [])


def test_reader_failure_blocks_batch_with_line_number(service):
    result = service.run(IngestRequest(source_sys="customs_declaration", content="a,b\n1,2,3\n"))

    assert result.blocked is True
    assert "第 2 行" in result.block_reason


def test_invalid_mode_is_rejected(service):
    with pytest.raises(IngestError):
        service.run(IngestRequest(source_sys="customs_declaration", content=CUSTOMS_CSV, mode="delta"))


OFFSET_ROW_HEADER = CUSTOMS_CSV.splitlines()[0]


def test_incremental_offset_record_compares_with_naive_since(service):
    """记录日期带 +08:00、请求 since 无偏移时，增量过滤不应抛 TypeError。"""

    content = (
        OFFSET_ROW_HEADER
        + "\n"
        + "CUS2024101,91310000MA1K35Q123,深圳市远航进出口有限公司,8471300000,100,125000.50,USD,"
        + "2024-03-05T08:00:00+08:00,CSLU1234567,V.2403,C39\n"
    )
    request = IngestRequest(
        source_sys="customs_declaration",
        content=content,
        mode="incremental",
        since=datetime(2024, 3, 1),
    )

    result = service.run(request)

    assert result.accepted_rows == 1
    assert result.skipped_before_watermark_rows == 0
    # +08:00 的 08:00 归一到 UTC 后为 2024-03-05 00:00（naive），水位不得保留偏移
    assert result.watermark_out == datetime(2024, 3, 5)
    assert result.watermark_out.tzinfo is None


def test_mixed_offset_watermarks_in_single_file(service):
    """单文件内混用无偏移与 +08:00 日期时，水位比较不应抛 TypeError。"""

    content = (
        OFFSET_ROW_HEADER
        + "\n"
        + "CUS2024102,91310000MA1K35Q123,深圳市远航进出口有限公司,8471300000,100,125000.50,USD,"
        + "2024-03-01,CSLU1234567,V.2403,C39\n"
        + "CUS2024103,91440300MA5FT3XK2B,东莞市宏图贸易有限公司,8528720000,20,88000,CNY,"
        + "2024-03-08T08:00:00+08:00,CSLU1234568,V.2404,C39\n"
    )

    result = service.run(IngestRequest(source_sys="customs_declaration", content=content))

    assert result.accepted_rows == 2
    assert result.watermark_out == datetime(2024, 3, 8)
    assert result.watermark_out.tzinfo is None


def test_state_store_persists_watermark(tmp_path):
    store_path = str(tmp_path / "state.json")
    registry = MappingRegistry(str(CONFIG_DIR))
    service = IngestService(registry, state_store=IngestStateStore(store_path))
    service.run(IngestRequest(source_sys="customs_declaration", content=CUSTOMS_CSV))

    reopened = IngestStateStore(store_path)

    assert reopened.watermark("customs_declaration") == datetime(2024, 3, 3)
    assert Path(store_path).exists()

def test_error_payload_does_not_embed_field_values(service):
    result = service.run(IngestRequest(source_sys="customs_declaration", content=CUSTOMS_CSV))

    payload = json.dumps(result.as_dict(include_records=False), ensure_ascii=False)

    assert result.rejected_rows == 1
    assert result.errors[0]["errors"][0]["code"] == "USCC_INVALID"
    assert "12345" not in payload
    assert "非法: 12345" not in payload


def test_retry_lines_in_incremental_mode_bypasses_watermark(tmp_path):
    registry = MappingRegistry(str(CONFIG_DIR))
    service = IngestService(registry, state_store=IngestStateStore(str(tmp_path / "state.json")))
    path = tmp_path / "customs.csv"
    path.write_text(CUSTOMS_CSV, encoding="utf-8")

    first = service.run(IngestRequest(source_sys="customs_declaration", path=str(path)))
    failed_line = first.errors[0]["line_no"]

    fixed = CUSTOMS_CSV.replace("CUS2024002,12345", "CUS2024002,91310000MA1K35Q123")
    path.write_text(fixed, encoding="utf-8")
    retried = service.retry_lines(
        IngestRequest(source_sys="customs_declaration", path=str(path), mode="incremental"),
        [failed_line],
    )

    assert retried.accepted_rows == 1
    assert retried.skipped_before_watermark_rows == 0


def test_retry_does_not_regress_stored_watermark(tmp_path):
    state_path = str(tmp_path / "state.json")
    registry = MappingRegistry(str(CONFIG_DIR))
    service = IngestService(registry, state_store=IngestStateStore(state_path))
    path = tmp_path / "customs.csv"
    path.write_text(CUSTOMS_CSV, encoding="utf-8")

    first = service.run(IngestRequest(source_sys="customs_declaration", path=str(path)))
    failed_line = first.errors[0]["line_no"]

    # 被重试的失败行水位（2024-03-02）早于已记录水位（2024-03-03）
    fixed = CUSTOMS_CSV.replace("CUS2024002,12345", "CUS2024002,91310000MA1K35Q123")
    path.write_text(fixed, encoding="utf-8")
    service.retry_lines(IngestRequest(source_sys="customs_declaration", path=str(path)), [failed_line])

    assert IngestStateStore(state_path).watermark("customs_declaration") == datetime(2024, 3, 3)


def test_retry_lines_reprocesses_explicit_rows_even_if_key_unchanged(tmp_path):
    """显式选中的重试行必须被处理：即使自然键+版本已存，也不得按未变更静默跳过。"""

    registry = MappingRegistry(str(CONFIG_DIR))
    service = IngestService(registry, state_store=IngestStateStore(str(tmp_path / "state.json")))
    path = tmp_path / "customs.csv"
    path.write_text(CUSTOMS_CSV, encoding="utf-8")

    service.run(IngestRequest(source_sys="customs_declaration", path=str(path)))

    retried = service.retry_lines(
        IngestRequest(source_sys="customs_declaration", path=str(path), mode="incremental"), [2]
    )

    assert retried.skipped_unchanged_rows == 0
    assert retried.accepted_rows == 1
    assert retried.records[0]["_source_line_no"] == 2


def test_state_store_keeps_newer_key_version_when_older_retry_flushes(tmp_path):
    """旧重试不得把已存的新版本键回写为旧版本，否则后续增量会重放已处理的新行。"""

    state_path = str(tmp_path / "state.json")
    store = IngestStateStore(state_path)
    store.flush(
        "customs_declaration",
        watermark=datetime(2024, 3, 3),
        keys={"CUS2024003": "2024-03-03T00:00:00"},
    )
    store.flush(
        "customs_declaration",
        watermark=datetime(2024, 3, 1),
        keys={"CUS2024003": "2024-03-01T00:00:00"},
    )

    reopened = IngestStateStore(state_path)
    assert reopened.state("customs_declaration")["keys"]["CUS2024003"] == "2024-03-03T00:00:00"


def test_state_store_accepts_mixed_timezone_watermarks(tmp_path):
    """带时区偏移与不带偏移的水位混用不得抛 TypeError，且水位不回退。"""

    store = IngestStateStore(str(tmp_path / "state.json"))
    store.flush("customs_declaration", watermark=datetime(2024, 3, 1), keys={})
    store.flush(
        "customs_declaration",
        watermark=datetime(2024, 3, 2, 8, tzinfo=timezone(timedelta(hours=8))),
        keys={},
    )

    stored = store.watermark("customs_declaration")
    assert stored.replace(tzinfo=None) == datetime(2024, 3, 2)
    assert stored.tzinfo is None


def test_failed_line_nos_lists_all_rejected_rows_beyond_sample_limit():
    registry = MappingRegistry(str(CONFIG_DIR))
    service = IngestService(registry)
    header = CUSTOMS_CSV.splitlines()[0]
    rows = [
        f"CUSX{i},12345,甲公司,8471300000,10,100,USD,2024-03-0{i},CSLU123456{i},V.1,C39"
        for i in range(1, 6)
    ]
    content = header + "\n" + "\n".join(rows) + "\n"

    result = service.run(
        IngestRequest(source_sys="customs_declaration", content=content, max_error_samples=2)
    )

    assert result.rejected_rows == 5
    assert len(result.errors) == 2
    assert result.errors_truncated is True
    payload = result.as_dict(include_records=False)
    assert payload["failed_line_nos"] == [2, 3, 4, 5, 6]


def test_state_store_keeps_newer_key_version_with_mixed_timezone_versions(tmp_path):
    """带偏移与不带偏移的键版本混用比较不得抛 TypeError，且归一后仍只进不退。"""

    state_path = str(tmp_path / 'state.json')
    store = IngestStateStore(state_path)
    store.flush(
        'customs_declaration',
        watermark=datetime(2024, 3, 3),
        keys={'CUS2024003': '2024-03-03T00:00:00'},
    )
    # 归一为 UTC naive = 2024-03-02T08:00:00，早于已存版本 2024-03-03T00:00:00，不得覆盖
    store.flush(
        'customs_declaration',
        watermark=datetime(2024, 3, 1),
        keys={'CUS2024003': '2024-03-02T16:00:00+08:00'},
    )

    reopened = IngestStateStore(state_path)
    assert reopened.state('customs_declaration')['keys']['CUS2024003'] == '2024-03-03T00:00:00'

    # 归一为 UTC naive = 2024-03-04T00:00:00，晚于已存版本，应覆盖；落盘保留归一后的 naive 版本
    reopened.flush(
        'customs_declaration',
        watermark=None,
        keys={'CUS2024003': '2024-03-04T08:00:00+08:00'},
    )
    assert (
        reopened.state('customs_declaration')['keys']['CUS2024003'] == '2024-03-04T00:00:00'
    )


def test_row_error_dict_omits_raw_digest_from_response_payload(service):
    """算法层错误响应不得外泄 raw_digest（无盐行哈希可跨任务关联、离线猜低熵行值）。"""

    result = service.run(IngestRequest(source_sys='customs_declaration', content=CUSTOMS_CSV))

    assert result.rejected_rows == 1
    payload = result.as_dict(include_records=False)
    assert all('raw_digest' not in item for item in payload['errors'])


def test_state_store_concurrent_flushes_keep_max_watermark(tmp_path):
    """并发 flush 的读改写必须串行化：水位取最大值且不回退、键合并不丢。"""

    store = IngestStateStore(str(tmp_path / 'state.json'))
    count = 8
    barrier = threading.Barrier(count)

    def flush(i):
        barrier.wait()
        store.flush(
            'customs_declaration',
            watermark=datetime(2024, 3, i + 1),
            keys={f'K{i}': f'2024-03-{i + 1:02d}T00:00:00'},
        )


    with ThreadPoolExecutor(max_workers=count) as pool:
        for i in range(count):
            pool.submit(flush, i)

    assert store.watermark('customs_declaration') == datetime(2024, 3, count)
    assert len(store.state('customs_declaration')['keys']) == count
    reopened = IngestStateStore(str(tmp_path / 'state.json'))
    assert reopened.watermark('customs_declaration') == datetime(2024, 3, count)


def test_state_snapshot_is_isolated_from_concurrent_flush(tmp_path):
    """state() 读取必须加锁并返回独立副本：并发 flush 不得改写调用方已取到的 known_keys 快照。"""

    store = IngestStateStore(str(tmp_path / "state.json"))
    store.flush(
        "customs_declaration",
        watermark=datetime(2024, 3, 1),
        keys={"customs_declaration|CUS2024001": "2024-03-01T00:00:00"},
    )

    snapshot = store.state("customs_declaration")
    store.flush(
        "customs_declaration",
        watermark=datetime(2024, 3, 5),
        keys={"customs_declaration|CUS2024002": "2024-03-05T00:00:00"},
    )

    assert snapshot["keys"] == {"customs_declaration|CUS2024001": "2024-03-01T00:00:00"}
    assert snapshot["watermark"] == "2024-03-01T00:00:00"


def test_legacy_offset_key_versions_are_normalized_before_compare(tmp_path):
    """修复前落盘的 +08:00 键版本必须先归一再比较并回写，否则同一行每次增量都被重复接受。"""

    state_path = str(tmp_path / "state.json")
    Path(state_path).write_text(
        json.dumps(
            {
                "customs_declaration": {
                    "watermark": "2024-03-01T08:00:00+08:00",
                    "keys": {
                        "customs_declaration|CUS2024001": "2024-03-01T08:00:00+08:00",
                        "customs_declaration|CUS2024002": "2024-03-02T08:00:00+08:00",
                        "customs_declaration|CUS2024003": "2024-03-03T08:00:00+08:00",
                    },
                }
            }
        ),
        encoding="utf-8",
    )
    registry = MappingRegistry(str(CONFIG_DIR))
    service = IngestService(registry, state_store=IngestStateStore(state_path))

    first = service.run(
        IngestRequest(source_sys="customs_declaration", content=CUSTOMS_CSV, mode="incremental")
    )
    second = service.run(
        IngestRequest(source_sys="customs_declaration", content=CUSTOMS_CSV, mode="incremental")
    )

    assert first.accepted_rows == 0
    assert first.skipped_unchanged_rows == 2  # CUS2024002 为校验失败行，不计入未变更跳过
    assert first.rejected_rows == 1
    assert second.accepted_rows == 0
    assert second.skipped_unchanged_rows == 2
    stored_keys = IngestStateStore(state_path).state("customs_declaration")["keys"]
    assert all("+" not in version for version in stored_keys.values())
