"""字段映射契约：可配置、可校验、可追溯。"""

from __future__ import annotations

import json
from pathlib import Path

import pytest

from app.a_ingest.mapping import MappingConfig, MappingConfigError, MappingRegistry
from tests.conftest import CONFIG_DIR


def load_json(name: str) -> dict:
    return json.loads((Path(CONFIG_DIR) / name).read_text(encoding="utf-8"))


def minimal_mapping(**overrides) -> dict:
    payload = {
        "source_sys": "customs_declaration",
        "version": "1",
        "natural_key": ["source_sys", "source_record_key"],
        "defaults": {"source_sys": "customs_declaration"},
        "rules": [
            {"target": "source_record_key", "sources": ["报关单号"], "required": True},
            {"target": "uscc", "sources": ["代码"], "required": True, "transforms": ["normalize"]},
        ],
    }
    payload.update(overrides)
    return payload


def test_shipped_customs_mapping_is_valid_and_stable():
    config = MappingConfig.from_dict(load_json("mapping.customs_declaration.json"))

    assert config.source_sys == "customs_declaration"
    assert config.signature() == config.signature()
    assert config.watermark_field == "occurred_at"
    assert "source_record_key" in config.required_targets()


def test_apply_uses_first_non_empty_candidate_source():
    payload = minimal_mapping(
        rules=[
            {"target": "source_record_key", "sources": ["报关单号", "declaration_no"], "required": True},
            {"target": "uscc", "sources": ["统一社会信用代码", "代码"], "transforms": ["normalize"]},
        ]
    )
    config = MappingConfig.from_dict(payload)

    record, used, errors = config.apply({"declaration_no": "cus-1", "代码": "91310000ma1k35q123"})

    assert errors == []
    assert record["source_record_key"] == "cus-1"
    assert record["uscc"] == "91310000MA1K35Q123"
    assert used["uscc"] == "代码"


def test_missing_required_source_produces_located_error():
    config = MappingConfig.from_dict(minimal_mapping())

    record, used, errors = config.apply({"无关列": "x"})

    assert used == {}
    assert {err.code for err in errors} == {"SOURCE_FIELD_MISSING"}
    error = next(err for err in errors if err.field == "source_record_key")
    assert error.source_field == "报关单号"
    assert "报关单号" in error.message


def test_invalid_value_is_reported_as_field_error_not_exception():
    config = MappingConfig.from_dict(minimal_mapping())

    record, _, errors = config.apply({"报关单号": "C1", "代码": "123"})

    assert record["source_record_key"] == "C1"
    assert any(err.code == "USCC_INVALID" and err.field == "uscc" for err in errors)


def test_transforms_constant_split_and_regex():
    config = MappingConfig.from_dict(
        {
            "source_sys": "logistics",
            "version": "1",
            "natural_key": ["source_sys", "source_record_key"],
            "defaults": {"source_sys": "logistics"},
            "rules": [
                {"target": "source_record_key", "sources": ["提单号"], "required": True},
                {
                    "target": "container_no",
                    "sources": ["箱信息"],
                    "transforms": [{"name": "split_index", "sep": "/", "index": 1}],
                },
                {
                    "target": "voyage_no",
                    "sources": ["船名航次"],
                    "transforms": [{"name": "regex_extract", "pattern": "(V\\.\\d+)", "group": 1}],
                },
            ],
        }
    )

    record, _, errors = config.apply({"提单号": "BL-1", "箱信息": "CSLU1234567/40HQ", "船名航次": "EVER GIVEN V.2403"})

    assert errors == []
    assert record["container_no"] == "40HQ"
    assert record["voyage_no"] == "V.2403"


def test_default_value_fills_absent_column():
    config = MappingConfig.from_dict(
        minimal_mapping(
            rules=[
                {"target": "source_record_key", "sources": ["报关单号"], "required": True},
                {"target": "currency", "sources": ["币制"], "default": "CNY"},
            ]
        )
    )

    record, _, errors = config.apply({"报关单号": "C1"})

    assert errors == []
    assert record["currency"] == "CNY"


@pytest.mark.parametrize(
    "payload,expected_fragment",
    [
        (minimal_mapping(source_sys="unknown_sys"), "source_sys 不在支持的数据源清单内"),
        (
            minimal_mapping(
                rules=[{"target": "not_a_field", "sources": ["x"], "required": True}],
            ),
            "未知目标字段",
        ),
        (
            minimal_mapping(
                rules=[
                    {"target": "uscc", "sources": ["a"]},
                    {"target": "uscc", "sources": ["b"]},
                ]
            ),
            "目标字段重复映射",
        ),
        (
            minimal_mapping(rules=[{"target": "uscc", "sources": ["a"], "transforms": ["magic"]}]),
            "未知变换",
        ),
        (minimal_mapping(natural_key=[]), "natural_key 不能为空"),
        (minimal_mapping(rules=[{"target": "uscc"}]), "既无源字段也无默认值"),
        (minimal_mapping(watermark_field="occurred_at"), "未被映射填充"),
    ],
)
def test_invalid_configurations_are_rejected_with_actionable_problems(payload, expected_fragment):
    with pytest.raises(MappingConfigError) as exc:
        MappingConfig.from_dict(payload)

    assert any(expected_fragment in problem for problem in exc.value.problems), exc.value.problems


def test_unmapped_columns_are_reported_not_silently_dropped():
    config = MappingConfig.from_dict(minimal_mapping())

    unmapped = config.unmapped_columns({"报关单号": "C1", "代码": "91310000MA1K35Q123", "野列": "x"})

    assert unmapped == ["野列"]


def test_registry_loads_all_shipped_sources_and_reports_problems(tmp_path):
    registry = MappingRegistry(str(CONFIG_DIR))

    assert registry.problems() == []
    assert set(registry.available()) == {"customs_declaration", "tax_declaration", "business_registration"}
    assert registry.get("customs_declaration").version == "1"

    broken = tmp_path / "mapping.customs_declaration.json"
    broken.write_text("{not json", encoding="utf-8")
    broken_registry = MappingRegistry(str(tmp_path))
    assert broken_registry.problems()


def test_registry_register_overrides_runtime_mapping():
    registry = MappingRegistry(str(CONFIG_DIR))
    override = MappingConfig.from_dict(minimal_mapping(version="2"))

    registry.register(override)

    assert registry.get("customs_declaration").version == "2"
    assert registry.get("customs_declaration", "1").version == "1"