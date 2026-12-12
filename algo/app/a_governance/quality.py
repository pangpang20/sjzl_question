"""数据质量检查与阻断闸门（FR-A3）。

输出逐字段空值率、格式异常率与异常样例（样例已脱敏，不落明文），并检查重复与
主键冲突。批次未达阈值时 ``blocking=True``，调用方（流水线）据此阻断进入对齐。
"""

from __future__ import annotations

import hashlib
from dataclasses import dataclass, field
from datetime import datetime, timezone

from ..common.fields import FIELD_INDEX, FIELD_SPECS, NATURAL_KEY_FIELDS
from .masking import Desensitizer


#: 六维度定义（DAMA-DMBOK / 英国政府数据质量框架）；顺序即前端展示顺序
DIMENSION_LABELS: tuple[tuple[str, str], ...] = (
    ("completeness", "完整性"),
    ("validity", "有效性"),
    ("accuracy", "准确性"),
    ("uniqueness", "唯一性"),
    ("consistency", "一致性"),
    ("timeliness", "时效性"),
)

#: 归入「准确性」的问题码（类型 / 值域）；其余非空问题归入「有效性」
ACCURACY_CODES = frozenset({"NOT_DECIMAL", "NEGATIVE_VALUE", "NOT_DATETIME"})


@dataclass(frozen=True)
class QualityThresholds:
    """质量阈值（可配置；默认值为首版建议，试点后调优）。"""

    required_null_rate_max: float = 0.0
    null_rate_max: float = 0.05
    format_error_rate_max: float = 0.01
    duplicate_rate_max: float = 0.0
    pk_conflict_max: int = 0
    min_rows: int = 1
    max_staleness_days: float = 1825.0

    def validate(self) -> None:
        for name in ("required_null_rate_max", "null_rate_max", "format_error_rate_max", "duplicate_rate_max"):
            value = getattr(self, name)
            if not 0.0 <= value <= 1.0:
                raise ValueError(f"{name} 必须在 [0,1] 区间，实际 {value}")
        if self.pk_conflict_max < 0:
            raise ValueError("pk_conflict_max 不能为负")
        if self.max_staleness_days < 0:
            raise ValueError("max_staleness_days 不能为负")

    def as_dict(self) -> dict:
        return {
            "required_null_rate_max": self.required_null_rate_max,
            "null_rate_max": self.null_rate_max,
            "format_error_rate_max": self.format_error_rate_max,
            "duplicate_rate_max": self.duplicate_rate_max,
            "pk_conflict_max": self.pk_conflict_max,
            "min_rows": self.min_rows,
            "max_staleness_days": self.max_staleness_days,
        }


@dataclass
class QualityDimension:
    """六维度汇总中的单个维度结论。"""

    name: str
    label: str
    passed: bool
    metric: dict = field(default_factory=dict)
    failure_reason: str = ""

    def as_dict(self) -> dict:
        return {
            "name": self.name,
            "label": self.label,
            "passed": self.passed,
            "metric": self.metric,
            "failure_reason": self.failure_reason,
        }


@dataclass
class FieldQuality:
    field: str
    label: str
    required: bool
    total: int
    non_null: int
    null_count: int
    null_rate: float
    format_error_count: int
    format_error_rate: float
    samples: list[dict] = field(default_factory=list)
    passed: bool = True
    failure_reason: str = ""
    validity_error_count: int = 0
    validity_error_rate: float = 0.0
    accuracy_error_count: int = 0
    accuracy_error_rate: float = 0.0

    def as_dict(self) -> dict:
        """``format_error_*`` 是本字段全部问题码合计；``validity/accuracy`` 为六维度口径拆分，
        三者同源计数（同一响应里字段级与维度级不会各算一套）。"""

        return {
            "field": self.field,
            "label": self.label,
            "required": self.required,
            "total": self.total,
            "non_null": self.non_null,
            "null_count": self.null_count,
            "null_rate": round(self.null_rate, 6),
            "format_error_count": self.format_error_count,
            "format_error_rate": round(self.format_error_rate, 6),
            "validity_error_count": self.validity_error_count,
            "validity_error_rate": round(self.validity_error_rate, 6),
            "accuracy_error_count": self.accuracy_error_count,
            "accuracy_error_rate": round(self.accuracy_error_rate, 6),
            "samples": self.samples,
            "passed": self.passed,
            "failure_reason": self.failure_reason,
        }


@dataclass
class QualityReport:
    total_rows: int
    fields: list[FieldQuality]
    duplicate_count: int
    duplicate_rate: float
    pk_conflict_count: int
    natural_key: tuple[str, ...]
    thresholds: QualityThresholds
    passed: bool
    blocking: bool
    dimensions: list[QualityDimension] = field(default_factory=list)
    failing_checks: list[str] = field(default_factory=list)
    generated_at: datetime = field(default_factory=lambda: datetime.now(timezone.utc))

    def as_dict(self) -> dict:
        return {
            "total_rows": self.total_rows,
            "passed": self.passed,
            "blocking": self.blocking,
            "failing_checks": self.failing_checks,
            "duplicate_count": self.duplicate_count,
            "duplicate_rate": round(self.duplicate_rate, 6),
            "pk_conflict_count": self.pk_conflict_count,
            "natural_key": list(self.natural_key),
            "thresholds": self.thresholds.as_dict(),
            "dimensions": [item.as_dict() for item in self.dimensions],
            "fields": [item.as_dict() for item in self.fields],
            "generated_at": self.generated_at.isoformat(),
        }


class QualityChecker:
    """按字段规格与阈值检查一批标准记录。"""

    def __init__(self, desensitizer: Desensitizer, *, sample_limit: int = 3):
        self.desensitizer = desensitizer
        self.sample_limit = sample_limit

    def check(
        self,
        records: list[dict],
        *,
        natural_key: tuple[str, ...] | None = None,
        thresholds: QualityThresholds | None = None,
        as_of: datetime | None = None,
    ) -> QualityReport:
        thresholds = thresholds or QualityThresholds()
        thresholds.validate()
        natural_key = natural_key or NATURAL_KEY_FIELDS
        total = len(records)
        failing: list[str] = []

        # 只检查本批次实际出现的字段 + 契约必需字段：未接入的字段不应拉低质量分
        present = {name for record in records for name in record if not name.startswith("_")}
        specs = [spec for spec in FIELD_SPECS if spec.name in present or spec.required]

        field_reports: list[FieldQuality] = []
        for spec in specs:
            null_count = 0
            format_errors = 0
            validity_errors = 0
            accuracy_errors = 0
            samples: list[dict] = []

            def _count_problem(problem: str) -> None:
                nonlocal format_errors, validity_errors, accuracy_errors
                format_errors += 1
                if problem in ACCURACY_CODES:
                    accuracy_errors += 1
                else:
                    validity_errors += 1

            for index, record in enumerate(records, start=1):
                value = record.get(spec.name)
                problem = spec.check(value)
                if value is None or (isinstance(value, str) and value.strip() == ""):
                    null_count += 1
                    if problem is not None and spec.required:
                        _count_problem(problem)
                        self._add_sample(samples, index, spec.name, value, problem)
                    continue
                if problem is not None:
                    _count_problem(problem)
                    self._add_sample(samples, index, spec.name, value, problem)

            non_null = total - null_count
            null_rate = null_count / total if total else 1.0
            format_rate = format_errors / total if total else 1.0
            report = FieldQuality(
                field=spec.name,
                label=spec.label,
                required=spec.required,
                total=total,
                non_null=non_null,
                null_count=null_count,
                null_rate=null_rate,
                format_error_count=format_errors,
                format_error_rate=format_rate,
                validity_error_count=validity_errors,
                validity_error_rate=validity_errors / total if total else 0.0,
                accuracy_error_count=accuracy_errors,
                accuracy_error_rate=accuracy_errors / total if total else 0.0,
                samples=samples,
            )
            if spec.required and null_rate > thresholds.required_null_rate_max:
                report.passed = False
                report.failure_reason = f"必需字段空值率 {null_rate:.2%} > {thresholds.required_null_rate_max:.2%}"
                failing.append(report.failure_reason + f"（{spec.name}）")
            elif null_rate > thresholds.null_rate_max:
                report.passed = False
                report.failure_reason = f"空值率 {null_rate:.2%} > {thresholds.null_rate_max:.2%}"
                failing.append(report.failure_reason + f"（{spec.name}）")
            elif format_rate > thresholds.format_error_rate_max:
                report.passed = False
                report.failure_reason = f"格式异常率 {format_rate:.2%} > {thresholds.format_error_rate_max:.2%}"
                failing.append(report.failure_reason + f"（{spec.name}）")
            field_reports.append(report)

        duplicate_count = self._duplicate_count(records, natural_key)
        duplicate_rate = duplicate_count / total if total else 1.0
        if duplicate_rate > thresholds.duplicate_rate_max:
            failing.append(f"自然键重复率 {duplicate_rate:.2%} > {thresholds.duplicate_rate_max:.2%}")

        pk_conflicts = self._pk_conflict_count(records)
        if pk_conflicts > thresholds.pk_conflict_max:
            failing.append(f"主键冲突 {pk_conflicts} 条 > {thresholds.pk_conflict_max}")

        if total < thresholds.min_rows:
            failing.append(f"有效行数 {total} < 最小批次行数 {thresholds.min_rows}")

        dimensions = self._dimensions(
            records,
            field_reports,
            duplicate_rate=duplicate_rate,
            pk_conflicts=pk_conflicts,
            total=total,
            thresholds=thresholds,
            as_of=as_of,
        )

        # 维度失败必须进入批次结论：passed = 所有维度 passed + 无其它批次级失败（plan §2.1）
        for dimension in dimensions:
            if dimension.passed:
                continue
            entry = f"{dimension.label}：{dimension.failure_reason}" if dimension.failure_reason else dimension.label
            if entry not in failing:
                failing.append(entry)

        passed = not failing
        return QualityReport(
            total_rows=total,
            fields=field_reports,
            duplicate_count=duplicate_count,
            duplicate_rate=duplicate_rate,
            pk_conflict_count=pk_conflicts,
            natural_key=tuple(natural_key),
            thresholds=thresholds,
            passed=passed,
            blocking=not passed,
            dimensions=dimensions,
            failing_checks=failing,
        )

    # ------------------------------------------------------------------ #
    def _dimensions(
        self,
        records: list[dict],
        field_reports: list[FieldQuality],
        *,
        duplicate_rate: float,
        pk_conflicts: int,
        total: int,
        thresholds: QualityThresholds,
        as_of: datetime | None,
    ) -> list[QualityDimension]:
        """六维度汇总：完整性 / 有效性 / 准确性 / 唯一性 / 一致性 / 时效性。

        有效性/准确性一律复用字段级同一份计数（``FieldQuality.validity_*`` /
        ``accuracy_*``），按字段各自取率、再取字段间最大值作为维度率：
        多字段各有一点错误不会被累加成「>100% 的错误率」，也不会出现
        「字段级 1% 通过、维度级 2% 失败」两套口径。
        """

        required_reports = [report for report in field_reports if report.required]
        optional_reports = [report for report in field_reports if not report.required]
        required_violations = [
            report.field for report in required_reports if report.null_rate > thresholds.required_null_rate_max
        ]
        optional_violations = [
            report.field for report in optional_reports if report.null_rate > thresholds.null_rate_max
        ]
        max_required_null_rate = max((report.null_rate for report in required_reports), default=0.0)
        max_optional_null_rate = max((report.null_rate for report in optional_reports), default=0.0)
        min_rows_ok = total >= thresholds.min_rows
        missing_rows = 0 if min_rows_ok else thresholds.min_rows - total

        results: dict[str, QualityDimension] = {}
        completeness_reasons: list[str] = []
        if required_violations:
            completeness_reasons.append(
                f"必需字段空值率超阈值 {thresholds.required_null_rate_max:.2%}（{', '.join(required_violations)}）"
            )
        if optional_violations:
            completeness_reasons.append(
                f"可选字段空值率超阈值 {thresholds.null_rate_max:.2%}（{', '.join(optional_violations)}）"
            )
        if not min_rows_ok:
            completeness_reasons.append(f"有效行数 {total} < 最小批次行数 {thresholds.min_rows}")
        results["completeness"] = QualityDimension(
            name="completeness",
            label="完整性",
            passed=not completeness_reasons,
            metric={
                "required_violations": len(required_violations),
                "optional_violations": len(optional_violations),
                "violation_fields": required_violations + optional_violations,
                "max_required_null_rate": round(max_required_null_rate, 6),
                "max_optional_null_rate": round(max_optional_null_rate, 6),
                "required_null_rate_max": thresholds.required_null_rate_max,
                "null_rate_max": thresholds.null_rate_max,
                "total_rows": total,
                "min_rows": thresholds.min_rows,
                "missing_rows": missing_rows,
            },
            failure_reason="；".join(completeness_reasons),
        )

        def _error_dimension(name: str, label: str, *, count_attr: str, rate_attr: str,
                             count_key: str, rate_key: str) -> QualityDimension:
            violated = [
                report for report in field_reports
                if getattr(report, count_attr) and getattr(report, rate_attr) > thresholds.format_error_rate_max
            ]
            max_rate = max((getattr(report, rate_attr) for report in field_reports), default=0.0)
            error_count = sum(getattr(report, count_attr) for report in field_reports)
            return QualityDimension(
                name=name,
                label=label,
                passed=not violated,
                metric={
                    count_key: error_count,
                    rate_key: round(max_rate, 6),
                    "max_field_error_rate": round(max_rate, 6),
                    "violation_fields": [report.field for report in violated],
                    "threshold": thresholds.format_error_rate_max,
                },
                failure_reason=""
                if not violated
                else (
                    f"{', '.join(report.field for report in violated)} 异常率 {max_rate:.2%} > "
                    f"{thresholds.format_error_rate_max:.2%}"
                ),
            )

        results["validity"] = _error_dimension(
            "validity", "有效性", count_attr="validity_error_count", rate_attr="validity_error_rate",
            count_key="format_error_count", rate_key="format_error_rate",
        )
        results["accuracy"] = _error_dimension(
            "accuracy", "准确性", count_attr="accuracy_error_count", rate_attr="accuracy_error_rate",
            count_key="value_error_count", rate_key="value_error_rate",
        )
        results["uniqueness"] = QualityDimension(
            name="uniqueness",
            label="唯一性",
            passed=duplicate_rate <= thresholds.duplicate_rate_max,
            metric={"duplicate_rate": round(duplicate_rate, 6), "threshold": thresholds.duplicate_rate_max},
            failure_reason=""
            if duplicate_rate <= thresholds.duplicate_rate_max
            else f"自然键重复率 {duplicate_rate:.2%} > {thresholds.duplicate_rate_max:.2%}",
        )
        results["consistency"] = QualityDimension(
            name="consistency",
            label="一致性",
            passed=pk_conflicts <= thresholds.pk_conflict_max,
            metric={"pk_conflict_count": pk_conflicts, "threshold": thresholds.pk_conflict_max},
            failure_reason=""
            if pk_conflicts <= thresholds.pk_conflict_max
            else f"主键冲突 {pk_conflicts} 条 > {thresholds.pk_conflict_max}",
        )

        now = _parse_datetime(as_of) if as_of is not None else None
        if now is None:  # 未给 as_of 或无法解析：以当前 UTC 时间为基准（naive as_of 也在此归一为 UTC）
            now = datetime.now(timezone.utc)
        timestamp_rows = 0
        unparseable = 0
        stale_count = 0
        max_age_days = 0.0
        stale_samples: list[dict] = []
        for index, record in enumerate(records, start=1):
            raw = record.get("occurred_at")
            if raw is None or (isinstance(raw, str) and not raw.strip()):
                continue
            occurred = _parse_datetime(raw)
            if occurred is None:
                unparseable += 1  # 有值但无法解析：不能当作「无时间字段」放过
                continue
            timestamp_rows += 1
            age_days = (now - occurred).total_seconds() / 86400
            if age_days > max_age_days:
                max_age_days = age_days
            if age_days > thresholds.max_staleness_days:
                stale_count += 1
                if len(stale_samples) < self.sample_limit:
                    stale_samples.append(
                        {
                            "row_no": index,
                            "field": "occurred_at",
                            "code": "STALE_TIMESTAMP",
                            "age_days": round(age_days, 2),
                            "sample_masked": self.desensitizer.mask(raw),
                            "value_digest": self.desensitizer.digest(raw),
                        }
                    )

        if timestamp_rows == 0 and unparseable == 0:
            results["timeliness"] = QualityDimension(
                name="timeliness",
                label="时效性",
                passed=True,
                metric={"timestamp_rows": 0, "note": "无业务发生时间字段，时效性不适用"},
            )
        else:
            reasons: list[str] = []
            if stale_count > 0:
                reasons.append(f"{stale_count} 行业务发生时间超过 {thresholds.max_staleness_days} 天")
            if unparseable > 0:
                reasons.append(f"{unparseable} 行业务发生时间无法解析，时效性不可评估")
            results["timeliness"] = QualityDimension(
                name="timeliness",
                label="时效性",
                passed=not reasons,
                metric={
                    "timestamp_rows": timestamp_rows,
                    "stale_count": stale_count,
                    "unparseable_count": unparseable,
                    "max_age_days": round(max_age_days, 2),
                    "max_staleness_days": thresholds.max_staleness_days,
                    "stale_samples": stale_samples,
                },
                failure_reason="；".join(reasons),
            )

        return [results[name] for name, _ in DIMENSION_LABELS]

    # ------------------------------------------------------------------ #
    def _add_sample(self, samples: list[dict], row_no: int, field_name: str, value, problem: str) -> None:
        if len(samples) >= self.sample_limit:
            return
        masked = self.desensitizer.mask(value) if value is not None else ""
        samples.append(
            {
                "row_no": row_no,
                "field": field_name,
                "code": problem,
                "sample_masked": masked,
                "value_digest": self.desensitizer.digest(value),
            }
        )

    @staticmethod
    def _duplicate_count(records: list[dict], natural_key: tuple[str, ...]) -> int:
        seen: set[tuple] = set()
        duplicates = 0
        for record in records:
            key = tuple(str(record.get(name)) for name in natural_key)
            if key in seen:
                duplicates += 1
            else:
                seen.add(key)
        return duplicates

    @staticmethod
    def _pk_conflict_count(records: list[dict]) -> int:
        """同一 ``source_record_key`` 指向不同 ``uscc`` 视为主键冲突（跨源合并风险）。"""

        owners: dict[str, set[str]] = {}
        for record in records:
            key = record.get("source_record_key")
            if not key:
                continue
            owners.setdefault(str(key), set()).add(str(record.get("uscc")))
        return sum(1 for values in owners.values() if len(values) > 1)


def _parse_datetime(value) -> datetime | None:
    """把 datetime / ISO 字符串（含 ``Z``）解析为带时区的 UTC 时间。"""

    if value is None or value == "":
        return None
    if isinstance(value, datetime):
        parsed = value
    else:
        text = str(value).strip()
        if not text:
            return None
        try:
            parsed = datetime.fromisoformat(text.replace("Z", "+00:00"))
        except ValueError:
            return None
    if parsed.tzinfo is None:
        parsed = parsed.replace(tzinfo=timezone.utc)
    return parsed.astimezone(timezone.utc)


def report_digest(report: QualityReport) -> str:
    """质量报告摘要（写入导入任务记录，便于事后核查）。"""

    payload = f"{report.total_rows}|{report.passed}|{report.duplicate_count}|{report.pk_conflict_count}"
    payload += "|" + ",".join(report.failing_checks)
    return hashlib.sha256(payload.encode("utf-8")).hexdigest()[:16]