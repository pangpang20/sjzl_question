"""质量检查契约：逐字段空值率、异常样例、重复/主键冲突、阻断。"""

from __future__ import annotations

import pytest

from app.a_governance.masking import Desensitizer
from app.a_governance.quality import QualityChecker, QualityThresholds, report_digest


@pytest.fixture
def checker() -> QualityChecker:
    return QualityChecker(Desensitizer("quality-salt"), sample_limit=2)


def good_records() -> list[dict]:
    return [
        {
            "source_sys": "customs_declaration",
            "source_record_key": "CUS1",
            "uscc": "91310000MA1K35Q123",
            "ent_name": "甲公司",
            "hs_code": "8471300000",
            "amount": 100.0,
        },
        {
            "source_sys": "customs_declaration",
            "source_record_key": "CUS2",
            "uscc": "91440300MA5FT3XK2B",
            "ent_name": "乙公司",
            "hs_code": "8528720000",
            "amount": 200.0,
        },
    ]


def test_good_batch_passes_and_is_not_blocking(checker):
    report = checker.check(good_records())

    assert report.passed is True
    assert report.blocking is False
    assert report.failing_checks == []
    fields = {item.field: item for item in report.fields}
    assert fields["uscc"].null_rate == 0.0
    assert fields["uscc"].passed is True


def test_null_rate_over_threshold_blocks_and_is_located(checker):
    records = good_records()
    records[0]["uscc"] = None
    records[0]["source_record_key"] = "CUS1"

    report = checker.check(records)

    assert report.passed is False
    assert report.blocking is True
    fields = {item.field: item for item in report.fields}
    assert fields["uscc"].null_count == 1
    assert fields["uscc"].passed is False
    assert "空值率" in fields["uscc"].failure_reason
    assert any("uscc" in item for item in report.failing_checks)


def test_required_field_missing_is_stricter_than_optional(checker):
    records = [{**row, "source_record_key": None} for row in good_records()]

    report = checker.check(records)

    fields = {item.field: item for item in report.fields}
    assert fields["source_record_key"].required is True
    assert fields["source_record_key"].passed is False


def test_format_anomaly_samples_are_masked_and_limited(checker):
    records = good_records()
    for record in records:
        record["uscc"] = "MEDIUM-SECRET-VALUE"

    report = checker.check(records)

    uscc = next(item for item in report.fields if item.field == "uscc")
    assert uscc.format_error_count == 2
    assert len(uscc.samples) == 2
    assert all("*" in sample["sample_masked"] for sample in uscc.samples)
    assert all("MEDIUM-SECRET" not in sample["sample_masked"] for sample in uscc.samples)
    assert uscc.samples[0]["value_digest"]


def test_duplicate_natural_key_is_detected(checker):
    records = good_records()
    records[1]["source_record_key"] = records[0]["source_record_key"]

    report = checker.check(records)

    assert report.duplicate_count == 1
    assert report.passed is False


def test_primary_key_conflict_detected(checker):
    records = good_records()
    records[1]["source_record_key"] = records[0]["source_record_key"]
    records[1]["uscc"] = "91440300MA5FT3XK2B"

    report = checker.check(records)

    assert report.pk_conflict_count == 1


def test_custom_thresholds_change_verdict(checker):
    records = good_records()
    records[0]["address"] = "广东省深圳市南山区1号"
    records[1]["address"] = None

    strict = checker.check(records, thresholds=QualityThresholds(null_rate_max=0.0, duplicate_rate_max=1.0))
    lenient = checker.check(records, thresholds=QualityThresholds(null_rate_max=0.9, duplicate_rate_max=1.0))

    assert strict.passed is False
    assert lenient.passed is True


def test_min_rows_threshold_blocks_empty_batch(checker):
    report = checker.check([], thresholds=QualityThresholds(min_rows=1))

    assert report.passed is False
    assert report.blocking is True


@pytest.mark.parametrize("bad", [-0.1, 1.5])
def test_threshold_validation_rejects_out_of_range(bad):
    with pytest.raises(ValueError):
        QualityThresholds(null_rate_max=bad).validate()


def test_report_is_serializable_and_digest_stable(checker):
    report = checker.check(good_records())

    payload = report.as_dict()

    assert payload["total_rows"] == 2
    assert payload["thresholds"]["null_rate_max"] == 0.05
    assert report_digest(report) == report_digest(checker.check(good_records()))