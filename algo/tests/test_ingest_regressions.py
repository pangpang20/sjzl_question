"""PR #2 审查缺陷回归测试（Critical 1~2 / Required 3~5）。

覆盖：
- 平台库错误清单不得携带业务明文字段值（Critical 1）；
- 增量模式失败行重试不得被水印静默跳过（Critical 2）；
- 重试较旧失败行不得让增量水印回退（Required 3）；
- 超过错误采样上限的失败行仍可被全量重试覆盖（Required 4）；
- 正常脱敏不得触发明文通道自检误报，规则误配 keep 才告警（Required 5）。
"""

from __future__ import annotations

import json
from datetime import datetime, timedelta, timezone

import pytest

from app.a_governance.masking import MaskingApplied, find_plaintext_rule_leaks
from app.a_ingest.ingestion import IngestRequest, IngestService, IngestStateStore
from app.a_ingest.mapping import MappingRegistry
from tests.conftest import CONFIG_DIR, CUSTOMS_CSV

HEADER = (
    "报关单号,境内收发货人代码,境内收发货人名称,商品编号,数量,成交总价,币制,申报日期\n"
)
BAD_USCC_CSV = HEADER + "".join(
    f"CUS{i},BADVALUE{i},甲公司,8471300000,1,1.0,USD,2024-03-01\n" for i in range(1, 251)
)


def _service(tmp_path, **kwargs) -> IngestService:
    registry = MappingRegistry(str(CONFIG_DIR))
    return IngestService(registry, state_store=IngestStateStore(str(tmp_path / "state.json")), **kwargs)


def test_error_payload_does_not_leak_raw_field_values(tmp_path):
    service = _service(tmp_path)

    result = service.run(IngestRequest(source_sys="customs_declaration", content=CUSTOMS_CSV))
    serialized = json.dumps(result.as_dict(include_records=False), ensure_ascii=False)
    rejected = json.dumps([item.as_dict() for item in result.rejected], ensure_ascii=False)

    # 原始非法 USCC「12345」不得出现在任何对外错误载荷中（platform 据此落 errors_json）
    assert "12345" not in serialized
    assert "12345" not in rejected
    assert result.errors[0]["errors"][0]["code"] == "USCC_INVALID"
    assert result.errors[0]["errors"][0]["field"] == "uscc"


def test_incremental_retry_imports_fixed_row_despite_advanced_watermark(tmp_path):
    service = _service(tmp_path)
    # 全量首跑把水印推进到 2024-03-03
    first = service.run(IngestRequest(source_sys="customs_declaration", content=CUSTOMS_CSV))
    assert service.state_store.watermark("customs_declaration") == datetime(2024, 3, 3)
    failed_line = first.errors[0]["line_no"]  # 第 3 行，申报日期 2024-03-02
    assert failed_line == 3

    fixed = CUSTOMS_CSV.replace("CUS2024002,12345", "CUS2024002,91310000MA1K35Q123")
    retried = service.retry_lines(
        IngestRequest(source_sys="customs_declaration", content=fixed, mode="incremental"),
        [failed_line],
    )

    # 修复行早于水印，也必须在重试中被真正导入，不得静默跳过
    assert retried.accepted_rows == 1
    assert retried.rejected_rows == 0
    assert retried.skipped_before_watermark_rows == 0


def test_retry_older_line_does_not_regress_watermark(tmp_path):
    service = _service(tmp_path)
    service.run(IngestRequest(source_sys="customs_declaration", content=CUSTOMS_CSV))
    assert service.state_store.watermark("customs_declaration") == datetime(2024, 3, 3)

    fixed = CUSTOMS_CSV.replace("CUS2024002,12345", "CUS2024002,91310000MA1K35Q123")
    retained = service.run(
        IngestRequest(source_sys="customs_declaration", content=fixed, mode="incremental")
    )
    # 修复行日期 2024-03-02 早于当前水印；整批增量会跳过它，水印不得回退
    assert retained.watermark_out is None
    assert service.state_store.watermark("customs_declaration") == datetime(2024, 3, 3)

    # 直接重试较旧失败行，水印仍不得回退
    service.retry_lines(
        IngestRequest(source_sys="customs_declaration", content=fixed, mode="incremental"), [3]
    )
    assert service.state_store.watermark("customs_declaration") == datetime(2024, 3, 3)


def test_failed_line_nos_cover_all_rows_beyond_sample_limit(tmp_path):
    service = _service(tmp_path, max_error_samples=200)

    result = service.run(IngestRequest(source_sys="customs_declaration", content=BAD_USCC_CSV))

    assert result.rejected_rows == 250
    assert result.errors_truncated is True
    assert len(result.errors) == 200
    # 采样被截断，但全量失败行号仍完整保留：逐行核对每个物理行恰好出现一次（表头占第 1 行）
    assert result.failed_line_nos == list(range(2, 252))


def test_pipeline_does_not_warn_plaintext_on_normal_masking(container):
    report = container.standardizer.run(
        IngestRequest(source_sys="customs_declaration", content=CUSTOMS_CSV)
    )

    assert not any("明文通道自检告警" in warning for warning in report.warnings)


def test_plaintext_rule_leak_detected_only_for_keep_above_level():
    applied = [
        MaskingApplied("uscc", "L4", "mask", "mask", "R-1"),
        MaskingApplied("ent_name", "L3", "keep", "mask", "R-2", forced=True),
        MaskingApplied("qty", "L2", "keep", "keep", "R-3"),
    ]

    assert find_plaintext_rule_leaks(applied, "L2") == ["ent_name"]


def test_flush_compares_aware_and_naive_watermarks(tmp_path):
    """存储的水印可能不带时区、新水印带时区；直接比较会 TypeError，导入在保存状态时崩溃。"""

    path = tmp_path / "state.json"
    path.write_text(
        json.dumps({"customs_declaration": {"watermark": "2024-03-01T00:00:00", "keys": {}}}),
        encoding="utf-8",
    )
    store = IngestStateStore(str(path))

    store.flush(
        "customs_declaration",
        watermark=datetime(2024, 3, 2, 8, 0, tzinfo=timezone(timedelta(hours=8))),
        keys={"k": "v"},
    )
    stored = store.watermark("customs_declaration")
    assert stored is not None
    assert stored.replace(tzinfo=None) == datetime(2024, 3, 2, 8, 0)

    # 方向相反：已存水印带时区、本次不带时区且更旧，同样不得回退
    store.flush(
        "customs_declaration",
        watermark=datetime(2024, 2, 1, 0, 0),
        keys={},
    )
    retained = store.watermark("customs_declaration")
    assert retained is not None
    assert retained.replace(tzinfo=None) == datetime(2024, 3, 2, 8, 0)
    assert store.state("customs_declaration")["keys"] == {"k": "v"}

def test_flush_advances_on_later_instant_even_if_wall_clock_smaller(tmp_path):
    """水印按绝对瞬时比较：墙钟更小但瞬时更晚，水印必须推进（不得停滞）。"""

    store = IngestStateStore(str(tmp_path / "state.json"))
    # 先落 +08:00 水印：墙钟 2024-03-01 08:00，瞬时 2024-03-01 00:00Z
    store.flush(
        "customs_declaration",
        watermark=datetime(2024, 3, 1, 8, 0, tzinfo=timezone(timedelta(hours=8))),
        keys={},
    )
    # 再来 +00:00：墙钟 01:00（更小）但瞬时 01:00Z（更晚）→ 必须推进到该瞬时
    store.flush(
        "customs_declaration",
        watermark=datetime(2024, 3, 1, 1, 0, tzinfo=timezone.utc),
        keys={},
    )
    stored = store.watermark("customs_declaration")
    assert stored is not None
    assert IngestStateStore._comparable(stored) == datetime(2024, 3, 1, 1, 0)


def test_flush_rejects_earlier_instant_even_if_wall_clock_larger(tmp_path):
    """水印按绝对瞬时比较：墙钟更大但瞬时早 7h，水印不得回退。"""

    store = IngestStateStore(str(tmp_path / "state.json"))
    # 先落 +00:00 水印：瞬时 2024-03-01 00:00Z
    store.flush(
        "customs_declaration",
        watermark=datetime(2024, 3, 1, 0, 0, tzinfo=timezone.utc),
        keys={},
    )
    # +08:00 墙钟 01:00（更大），但瞬时 2024-02-29 17:00Z（早 7h）→ 不得回退
    store.flush(
        "customs_declaration",
        watermark=datetime(2024, 3, 1, 1, 0, tzinfo=timezone(timedelta(hours=8))),
        keys={},
    )
    stored = store.watermark("customs_declaration")
    assert stored is not None
    assert IngestStateStore._comparable(stored) == datetime(2024, 3, 1, 0, 0)
