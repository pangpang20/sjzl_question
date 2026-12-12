"""六维度门槛契约：维度失败必须进入批次结论，且字段级/维度级同一口径。

对应 PR #13 复审 Required 项：
1. 维度失败未并入 ``failing`` → ``passed=True`` 却维度不达标；
2. 可选字段空值被计入 ``required_violations``；
3. 字段级与维度级有效性/准确性各算一套（0.5 vs 0.0、错误数/行数可 >100%）；
4. ``max_staleness_days`` 无法通过 /pipeline/standardize 配置；
5. 时效性过期行无法定位、无法解析的时间戳被当作「不适用」放过。
"""

from __future__ import annotations

from datetime import datetime, timezone

import pytest

from app.a_governance.masking import Desensitizer
from app.a_governance.quality import QualityChecker, QualityThresholds
from tests.conftest import CUSTOMS_CSV


@pytest.fixture
def checker() -> QualityChecker:
    return QualityChecker(Desensitizer("quality-salt"), sample_limit=2)


def rows(count: int) -> list[dict]:
    return [
        {
            "source_sys": "customs_declaration",
            "source_record_key": f"CUS{index:04d}",
            "uscc": "91310000MA1K35Q123",
            "hs_code": "8471300000",
            "occurred_at": datetime(2025, 12, 20, tzinfo=timezone.utc),
        }
        for index in range(count)
    ]


def dimension(report, name: str):
    return next(item for item in report.dimensions if item.name == name)


def test_dimension_failure_is_reflected_in_report_verdict(checker):
    """维度不达标时报告不得判通过（Required 1：passed = 所有维度 passed）。"""

    records = rows(100)
    records[0]["hs_code"] = "ABC"
    records[1]["hs_code"] = "ABC"

    report = checker.check(records, as_of=datetime(2026, 1, 1, tzinfo=timezone.utc))

    validity = dimension(report, "validity")
    assert validity.passed is False
    assert report.passed is False
    assert report.blocking is True
    assert any("有效性" in item for item in report.failing_checks)


@pytest.mark.parametrize(
    "mutate",
    [
        lambda records: records[0].update({"hs_code": "ABC"}),
        lambda records: records[0].update({"amount": -1}),
        lambda records: records[0].update({"uscc": None}),
    ],
)
def test_passed_equals_all_dimensions_passed(checker, mutate):
    """不变量：passed 与六维度全通过始终一致（防维度失败被吞）。"""

    records = rows(10)
    mutate(records)

    report = checker.check(records)

    assert report.passed == all(item.passed for item in report.dimensions)
    assert report.blocking == (not report.passed)


def test_cross_field_errors_are_not_summed_into_one_rate(checker):
    """两个字段各 1% 错误不得被累加成 2% 维度失败（字段级/维度级同一口径）。"""

    records = rows(100)
    records[0]["hs_code"] = "ABC"  # 有效性 1%
    records[1]["uscc"] = "BAD-USCC"  # 有效性 1%

    report = checker.check(records)

    fields = {item.field: item for item in report.fields}
    assert fields["hs_code"].validity_error_rate == pytest.approx(0.01)
    assert fields["uscc"].validity_error_rate == pytest.approx(0.01)
    validity = dimension(report, "validity")
    assert validity.passed is True
    assert validity.metric["max_field_error_rate"] == pytest.approx(0.01)
    assert validity.metric["violation_fields"] == []
    assert report.passed is True


def test_field_and_dimension_error_rates_agree(checker):
    """字段级与维度级使用同一份计数：同一响应不会出现 0.5 vs 0.0。"""

    records = rows(2)
    records[0]["hs_code"] = "ABC"

    report = checker.check(records)

    fields = {item.field: item for item in report.fields}
    validity = dimension(report, "validity")
    assert fields["hs_code"].validity_error_rate == pytest.approx(0.5)
    assert validity.metric["max_field_error_rate"] == pytest.approx(0.5)
    assert validity.passed is False
    assert "hs_code" in validity.metric["violation_fields"]


def test_dimension_error_rate_never_exceeds_one(checker):
    """多字段全错时维度率不得超过 100%（不再把错误条数当错误行率）。"""

    records = rows(10)
    for record in records:
        record["hs_code"] = "ABC"
        record["uscc"] = "BAD-USCC"

    report = checker.check(records)

    validity = dimension(report, "validity")
    assert validity.passed is False
    assert validity.metric["max_field_error_rate"] <= 1.0
    assert validity.metric["format_error_count"] == 20  # 计数照实累加，率不随之膨胀
    assert set(validity.metric["violation_fields"]) == {"hs_code", "uscc"}


def test_optional_field_null_is_not_counted_as_required_violation(checker):
    """可选字段空值超阈值只计入 optional_violations（必填口径不得被污染）。"""

    records = rows(100)
    for record in records[:20]:
        record["uscc"] = None

    report = checker.check(records)

    completeness = dimension(report, "completeness")
    assert completeness.passed is False
    assert completeness.metric["required_violations"] == 0
    assert completeness.metric["optional_violations"] == 1
    assert completeness.metric["violation_fields"] == ["uscc"]
    assert completeness.metric["max_required_null_rate"] == pytest.approx(0.0)
    assert completeness.metric["required_null_rate_max"] == 0.0
    assert completeness.metric["null_rate_max"] == pytest.approx(0.05)


def test_required_field_null_counts_as_required_violation(checker):
    records = rows(10)
    records[0]["source_record_key"] = None

    report = checker.check(records)

    completeness = dimension(report, "completeness")
    assert completeness.passed is False
    assert completeness.metric["required_violations"] == 1
    assert completeness.metric["optional_violations"] == 0
    assert completeness.metric["violation_fields"] == ["source_record_key"]
    assert completeness.metric["max_required_null_rate"] == pytest.approx(0.1)


def test_naive_as_of_is_normalized_to_utc(checker):
    """不带时区的 as_of 不得让时间相减抛 TypeError。"""

    records = rows(2)

    report = checker.check(records, as_of=datetime(2026, 1, 1))

    timeliness = dimension(report, "timeliness")
    assert timeliness.passed is True
    assert timeliness.metric["timestamp_rows"] == 2
    assert timeliness.metric["max_age_days"] > 0


def test_unparseable_occurred_at_fails_timeliness(checker):
    """有值但无法解析的业务发生时间不得被当作「无时间字段」判通过。"""

    records = rows(2)
    for record in records:
        record["occurred_at"] = "not-a-timestamp"

    report = checker.check(records, as_of=datetime(2026, 1, 1, tzinfo=timezone.utc))

    timeliness = dimension(report, "timeliness")
    assert timeliness.passed is False
    assert timeliness.metric["unparseable_count"] == 2
    assert timeliness.metric["timestamp_rows"] == 0
    assert report.passed is False


def test_stale_rows_are_located_with_masked_samples(checker):
    """过期行要能定位：返回受限行号 + 脱敏样例。"""

    records = rows(5)
    stale = datetime(2020, 1, 1, tzinfo=timezone.utc)
    for record in records:
        record["occurred_at"] = stale

    report = checker.check(records, as_of=datetime(2026, 1, 1, tzinfo=timezone.utc))

    timeliness = dimension(report, "timeliness")
    assert timeliness.passed is False
    assert timeliness.metric["stale_count"] == 5
    samples = timeliness.metric["stale_samples"]
    assert len(samples) == 2  # sample_limit
    assert [item["row_no"] for item in samples] == [1, 2]
    assert all(item["field"] == "occurred_at" for item in samples)
    assert all("2020" not in item["sample_masked"] for item in samples)
    assert all(item["value_digest"] for item in samples)


def test_min_rows_violation_shows_up_in_completeness_dimension(checker):
    """行数不足属批次级失败，也必须在完整性维度可见（保持 passed == 所有维度）。"""

    report = checker.check(rows(2), thresholds=QualityThresholds(min_rows=5))
    empties = checker.check([], thresholds=QualityThresholds(min_rows=1))

    completeness = dimension(report, "completeness")
    assert completeness.passed is False
    assert completeness.metric["missing_rows"] == 3
    assert report.passed is False
    assert empties.passed == all(item.passed for item in empties.dimensions)


def test_standardize_honors_custom_max_staleness_days(client):
    """Required 4：/pipeline/standardize 可配置时效阈值，非默认值必须生效。"""

    lenient = client.post(
        "/api/v1/pipeline/standardize",
        json={"source_sys": "customs_declaration", "content": CUSTOMS_CSV},
    )
    assert lenient.status_code == 200
    lenient_dims = {item["name"]: item for item in lenient.json()["report"]["quality"]["dimensions"]}
    assert lenient_dims["timeliness"]["metric"]["max_staleness_days"] == pytest.approx(1825.0)

    strict = client.post(
        "/api/v1/pipeline/standardize",
        json={
            "source_sys": "customs_declaration",
            "content": CUSTOMS_CSV,
            "thresholds": {"max_staleness_days": 1},
        },
    )
    assert strict.status_code == 200
    strict_report = strict.json()["report"]["quality"]
    timeliness = next(item for item in strict_report["dimensions"] if item["name"] == "timeliness")
    assert timeliness["metric"]["max_staleness_days"] == pytest.approx(1.0)
    assert timeliness["passed"] is False
    assert strict_report["blocking"] is True