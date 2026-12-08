"""模块 A 流水线契约：闸门与「域内/出域」双产物。"""

from __future__ import annotations

import pytest

from app.a_governance.quality import QualityThresholds
from app.a_ingest.ingestion import IngestRequest
from tests.conftest import CUSTOMS_CSV

STRICT_THRESHOLDS = QualityThresholds(
    required_null_rate_max=0.0,
    null_rate_max=0.0,
    format_error_rate_max=0.0,
    duplicate_rate_max=0.0,
    pk_conflict_max=0,
    min_rows=5,
)


def test_standardize_produces_internal_and_release_records(container):
    report = container.standardizer.run(
        IngestRequest(source_sys="customs_declaration", content=CUSTOMS_CSV)
    )

    assert report.blocked is False
    assert report.block_reasons == []
    assert len(report.records) == 2
    assert len(report.release_records) == 2

    internal = report.records[0]
    released = report.release_records[0]
    assert internal["uscc"] == "91310000MA1K35Q123"
    assert released["uscc"].startswith("tk_")
    assert released["ent_name"] == internal["ent_name"]
    assert released["_source_row_no"] == internal["_source_row_no"]


def test_quality_gate_empties_records_when_batch_fails(container):
    report = container.standardizer.run(
        IngestRequest(source_sys="customs_declaration", content=CUSTOMS_CSV),
        thresholds=STRICT_THRESHOLDS,
    )

    assert report.quality.passed is False
    assert report.blocked is True
    assert report.records == []
    assert report.release_records == []
    assert any("质量未达标" in reason for reason in report.block_reasons)


def test_report_serialization_excludes_record_payload_by_default(container):
    report = container.standardizer.run(
        IngestRequest(source_sys="customs_declaration", content=CUSTOMS_CSV)
    )

    payload = report.as_dict(include_records=False)

    assert "records" not in payload
    assert payload["ingest"]["accepted_rows"] == 2
    assert payload["quality"]["total_rows"] == 2
    assert payload["classification"]["decisions"]
    assert payload["masking"]["applied"]


def test_ruleset_descriptor_is_auditable(container):
    described = container.standardizer.describe_ruleset()

    assert described["ruleset_version"] == "1.0.0"
    assert described["ruleset_signature"]
    assert described["plaintext_max_level"] == "L2"
    assert any(rule["id"] == "R-CUS-DETAIL" for rule in described["rules"])


def test_masking_disabled_yields_no_release_records(container):
    report = container.standardizer.run(
        IngestRequest(source_sys="customs_declaration", content=CUSTOMS_CSV),
        enable_mask=False,
    )

    assert report.release_records == []
    assert any("未启用脱敏" in warning for warning in report.warnings)


@pytest.mark.parametrize("source_sys", ["customs_declaration", "tax_declaration", "business_registration"])
def test_every_configured_source_can_run_pipeline(container, source_sys):
    content = "x\n"  # 空数据不阻断（min_rows 默认 1 时按空批次处理，此处只验证不抛异常）

    report = container.standardizer.run(IngestRequest(source_sys=source_sys, content=content))

    assert report.ingest.total_rows == 0

def test_normally_masked_pipeline_has_no_plaintext_channel_warning(container):
    report = container.standardizer.run(
        IngestRequest(source_sys="customs_declaration", content=CUSTOMS_CSV)
    )

    assert not any("明文通道自检告警" in warning for warning in report.warnings)


def test_misconfigured_keep_rule_still_triggers_plaintext_warning(container):
    from app.a_governance.classification import (
        ClassificationRule,
        ClassificationRuleset,
        Classifier,
    )
    from app.a_ingest.pipeline import StandardizeService

    ruleset = ClassificationRuleset(
        version="leak-test",
        default_level="L2",
        default_action="mask",
        rules=(
            ClassificationRule(id="LEAK-USCC", level="L3", action="keep", fields=("uscc",)),
        ),
    )
    service = StandardizeService(
        container.ingestor,
        Classifier(ruleset),
        container.desensitizer,
        container.quality_checker,
    )

    report = service.run(IngestRequest(source_sys="customs_declaration", content=CUSTOMS_CSV))

    assert any("明文通道自检告警" in warning for warning in report.warnings)
    assert report.release_records[0]["uscc"] != "91310000MA1K35Q123"


def test_plaintext_warning_driven_by_forced_masking_decisions(container):
    """明文通道告警只来源于 masking 的 forced 判定（超等级 + 请求 keep），pipeline 不另算一遍。"""

    from app.a_governance.masking import Desensitizer
    from app.a_ingest.pipeline import StandardizeService

    service = StandardizeService(
        container.ingestor,
        container.classifier,
        Desensitizer("test-salt", plaintext_max_level="L1"),
        container.quality_checker,
        plaintext_max_level="L1",
    )

    report = service.run(IngestRequest(source_sys="customs_declaration", content=CUSTOMS_CSV))

    assert report.masking.forced_count >= 1
    assert any("明文通道自检告警" in warning and "biz_no" in warning for warning in report.warnings)
