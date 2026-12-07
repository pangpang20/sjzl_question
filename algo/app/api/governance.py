"""治理接口：分类分级规则、脱敏、质量检查、明文通道投影（FR-A2 / FR-A3）。"""

from __future__ import annotations

from fastapi import APIRouter, Depends
from pydantic import BaseModel, Field

from ..a_governance.classification import UnauthorizedFieldError
from ..a_governance.masking import build_plaintext_projection
from ..a_governance.quality import QualityThresholds
from ..common.fields import CANONICAL_FIELDS, FIELD_INDEX
from ..deps import ServiceContainer
from ..schemas import ClassificationAuditResponse, PlaintextProjectionRequest, PlaintextProjectionResponse
from .deps import get_container

router = APIRouter(prefix="/api/v1", tags=["governance"])


class QualityFieldRequest(BaseModel):
    records: list[dict] = Field(default_factory=list)
    thresholds: dict | None = None


@router.get("/classify/ruleset")
def classify_ruleset(container: ServiceContainer = Depends(get_container)) -> dict:
    """分级规则集全貌（含版本与签名，用于审计核对）。"""

    return container.standardizer.describe_ruleset()


@router.post("/classify/audit", response_model=ClassificationAuditResponse)
def classify_audit(container: ServiceContainer = Depends(get_container)) -> ClassificationAuditResponse:
    """按当前规则集对全部标准字段分级，产出可审计轨迹。"""

    decisions = [container.classifier.classify(name, "") for name in CANONICAL_FIELDS]
    return ClassificationAuditResponse(
        ruleset=container.standardizer.describe_ruleset(),
        decision_count=len(decisions),
        sample_decisions=[decision.as_dict() for decision in decisions[:10]],
    )


@router.post("/quality/check")
def quality_check(payload: QualityFieldRequest, container: ServiceContainer = Depends(get_container)) -> dict:
    """对给定标准记录做质量检查（平台层导入后复核 / 前端预览）。"""

    thresholds = QualityThresholds(**payload.thresholds) if payload.thresholds else None
    report = container.quality_checker.check(payload.records, thresholds=thresholds)
    return {"report": report.as_dict()}


@router.post("/plaintext/projection", response_model=PlaintextProjectionResponse)
def plaintext_projection(
    payload: PlaintextProjectionRequest,
    container: ServiceContainer = Depends(get_container),
) -> PlaintextProjectionResponse:
    """生成明文通道投影；敏感字段未授权则拒绝（AC：不得进入明文通道）。"""

    try:
        projection = build_plaintext_projection(
            payload.record,
            container.classifier,
            source_sys=payload.source_sys,
            plaintext_max_level=container.settings.plaintext_max_level,
            authorized_fields=tuple(payload.authorized_fields),
        )
    except UnauthorizedFieldError as exc:
        return PlaintextProjectionResponse(
            allowed=False,
            blocked_fields=list(exc.fields),
            message=str(exc),
        )
    return PlaintextProjectionResponse(allowed=True, projection=projection)


@router.get("/quality/schema")
def quality_schema() -> dict:
    """质量检查覆盖的字段规格（前端展示阈值依据）。"""

    return {
        "fields": [
            {
                "field": spec.name,
                "label": spec.label,
                "required": spec.required,
                "pattern": spec.pattern,
                "max_length": spec.max_length,
                "kind": spec.kind,
            }
            for spec in FIELD_INDEX.values()
        ]
    }