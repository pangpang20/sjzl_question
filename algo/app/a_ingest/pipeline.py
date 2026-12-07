"""模块 A 流水线：接入 -> 质量 -> 分级 -> 脱敏 -> 闸门。

产物分两份，明确「域内 / 出域」边界：

- ``records``：**算法域内**的标准记录（名称、地址等仍需用于 PPRL 编码与 ER 比较），
  闸门未通过时置空，避免低质量批次污染对齐；
- ``release_records``：**可出域**的脱敏记录（mask/hash/tokenize/drop），
  供平台层落库、工作台展示与审计。

「未授权字段不得进入 PPRL 明文通道」的断言在 :mod:`app.a_governance.masking`
中实现（``build_plaintext_projection`` / ``assert_pprl_input``），流水线每次运行都会
对明文投影做一次自检并写入告警，避免规则配错而不自知。
"""

from __future__ import annotations

from dataclasses import dataclass, field

from ..a_governance.classification import LEVEL_ORDER, ClassificationAudit, Classifier
from ..a_governance.masking import Desensitizer, MaskingReport
from ..a_governance.quality import QualityChecker, QualityReport, QualityThresholds
from ..a_ingest.ingestion import IngestRequest, IngestResult, IngestService
from ..common.fields import CANONICAL_FIELDS


@dataclass
class PipelineReport:
    """模块 A 一次标准化的完整报告。"""

    ingest: IngestResult
    quality: QualityReport
    classification: ClassificationAudit
    masking: MaskingReport
    records: list[dict] = field(default_factory=list, repr=False)
    release_records: list[dict] = field(default_factory=list, repr=False)
    blocked: bool = False
    block_reasons: list[str] = field(default_factory=list)
    warnings: list[str] = field(default_factory=list)

    def as_dict(self, *, include_records: bool = True) -> dict:
        payload = {
            "ingest": self.ingest.as_dict(include_records=False),
            "quality": self.quality.as_dict(),
            "classification": self.classification.as_dict(),
            "masking": self.masking.as_dict(),
            "blocked": self.blocked,
            "block_reasons": self.block_reasons,
            "warnings": self.warnings,
        }
        if include_records:
            payload["records"] = self.records
            payload["release_records"] = self.release_records
        return payload


class StandardizeService:
    """组合模块 A 各环节，产出「域内标准记录」与「可出域脱敏记录」。"""

    def __init__(
        self,
        ingestor: IngestService,
        classifier: Classifier,
        desensitizer: Desensitizer,
        quality_checker: QualityChecker,
        *,
        plaintext_max_level: str = "L2",
    ):
        self.ingestor = ingestor
        self.classifier = classifier
        self.desensitizer = desensitizer
        self.quality_checker = quality_checker
        self.plaintext_max_level = plaintext_max_level

    # ------------------------------------------------------------------ #
    def describe_ruleset(self) -> dict:
        """分级规则集全貌（前端「规则可配置、可审计」页面数据源）。"""

        ruleset = self.classifier.ruleset
        return {
            "ruleset_version": ruleset.version,
            "ruleset_signature": ruleset.signature(),
            "default_level": ruleset.default_level,
            "default_action": ruleset.default_action,
            "plaintext_max_level": self.plaintext_max_level,
            "rules": ruleset.to_dict()["rules"],
        }

    def run(
        self,
        request: IngestRequest,
        *,
        thresholds: QualityThresholds | None = None,
        enable_mask: bool = True,
    ) -> PipelineReport:
        ingest = self.ingestor.run(request)
        block_reasons: list[str] = []
        warnings: list[str] = list(ingest.warnings)
        if ingest.blocked:
            block_reasons.append(ingest.block_reason or "导入阶段已阻断")

        decisions = {name: self.classifier.classify(name, request.source_sys) for name in CANONICAL_FIELDS}
        audit = ClassificationAudit.build(self.classifier, list(decisions.values()))

        # 质量检查针对域内标准记录（脱敏后值已不可比较，不能用于质量判定）
        quality = self.quality_checker.check(ingest.records, thresholds=thresholds)
        if quality.blocking:
            block_reasons.append("质量未达标，已阻断进入对齐：" + "；".join(quality.failing_checks[:5]))

        release_records: list[dict] = []
        applied_all: list[dict] = []
        forced = 0
        plaintext_leaks: set[str] = set()
        for record in ingest.records:
            masked, applied = self.desensitizer.apply(record, decisions, source_sys=request.source_sys)
            applied_all.extend(item.as_dict() for item in applied)
            forced += sum(1 for item in applied if item.forced)
            release_records.append(masked)
            # 明文通道自检：只对「脱敏后仍要求 keep」的超等级字段告警。
            # 正常 mask/hash/tokenize/drop 不告警，规则误配 keep 才告警，避免告警疲劳。
            for item in applied:
                if (
                    LEVEL_ORDER[item.level] > LEVEL_ORDER[self.plaintext_max_level]
                    and item.requested_action == "keep"
                ):
                    plaintext_leaks.add(
                        f"{item.field}({item.level})"
                    )
        if plaintext_leaks:
            warnings.append(
                f"明文通道自检告警: 字段超出明文通道许可等级 {self.plaintext_max_level} 却要求 keep"
                f"（已强制脱敏）: {', '.join(sorted(plaintext_leaks))}"
            )

        if not enable_mask:
            release_records = []
            warnings.append("本次运行未启用脱敏，release_records 为空（仅域内使用）")

        report = PipelineReport(
            ingest=ingest,
            quality=quality,
            classification=audit,
            masking=MaskingReport(
                source_sys=request.source_sys,
                applied=applied_all,
                forced_count=forced,
            ),
            blocked=bool(block_reasons),
            block_reasons=block_reasons,
            warnings=warnings,
        )
        # 闸门：未阻断才出具可对齐记录
        report.records = [] if report.blocked else ingest.records
        report.release_records = [] if report.blocked else release_records
        return report