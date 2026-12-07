"""导入编排契约：全量/增量、错误行定位、失败重试、严格模式。"""

from __future__ import annotations

from datetime import datetime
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


def test_state_store_persists_watermark(tmp_path):
    store_path = str(tmp_path / "state.json")
    registry = MappingRegistry(str(CONFIG_DIR))
    service = IngestService(registry, state_store=IngestStateStore(store_path))
    service.run(IngestRequest(source_sys="customs_declaration", content=CUSTOMS_CSV))

    reopened = IngestStateStore(store_path)

    assert reopened.watermark("customs_declaration") == datetime(2024, 3, 3)
    assert Path(store_path).exists()