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


@dataclass(frozen=True)
class QualityThresholds:
    """质量阈值（可配置；默认值为首版建议，试点后调优）。"""

    required_null_rate_max: float = 0.0
    null_rate_max: float = 0.05
    format_error_rate_max: float = 0.01
    duplicate_rate_max: float = 0.0
    pk_conflict_max: int = 0
    min_rows: int = 1

    def validate(self) -> None:
        for name in ("required_null_rate_max", "null_rate_max", "format_error_rate_max", "duplicate_rate_max"):
            value = getattr(self, name)
            if not 0.0 <= value <= 1.0:
                raise ValueError(f"{name} 必须在 [0,1] 区间，实际 {value}")
        if self.pk_conflict_max < 0:
            raise ValueError("pk_conflict_max 不能为负")

    def as_dict(self) -> dict:
        return {
            "required_null_rate_max": self.required_null_rate_max,
            "null_rate_max": self.null_rate_max,
            "format_error_rate_max": self.format_error_rate_max,
            "duplicate_rate_max": self.duplicate_rate_max,
            "pk_conflict_max": self.pk_conflict_max,
            "min_rows": self.min_rows,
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

    def as_dict(self) -> dict:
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
            samples: list[dict] = []
            for index, record in enumerate(records, start=1):
                value = record.get(spec.name)
                problem = spec.check(value)
                if value is None or (isinstance(value, str) and value.strip() == ""):
                    null_count += 1
                    if problem is not None and spec.required:
                        format_errors += 1
                        self._add_sample(samples, index, spec.name, value, problem)
                    continue
                if problem is not None:
                    format_errors += 1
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
            failing_checks=failing,
        )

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


def report_digest(report: QualityReport) -> str:
    """质量报告摘要（写入导入任务记录，便于事后核查）。"""

    payload = f"{report.total_rows}|{report.passed}|{report.duplicate_count}|{report.pk_conflict_count}"
    payload += "|" + ",".join(report.failing_checks)
    return hashlib.sha256(payload.encode("utf-8")).hexdigest()[:16]