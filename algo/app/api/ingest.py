"""导入与标准化接口（FR-A1 / FR-A3）。"""

from __future__ import annotations

from fastapi import APIRouter, Depends

from ..a_governance.quality import QualityThresholds
from ..a_ingest.ingestion import IngestError
from ..a_ingest.mapping import MappingConfigError
from ..a_ingest.reader import ReaderError
from ..deps import ServiceContainer
from ..schemas import (
    IngestResultResponse,
    IngestRunRequest,
    PipelineResponse,
    RetryRequest,
    StandardizeRequest,
)
from .deps import get_container

router = APIRouter(prefix="/api/v1", tags=["ingest"])


def _thresholds(model) -> QualityThresholds | None:
    if model is None:
        return None
    return QualityThresholds(**model.model_dump())


@router.post("/ingest/run", response_model=IngestResultResponse)
def run_ingest(payload: IngestRunRequest, container: ServiceContainer = Depends(get_container)) -> IngestResultResponse:
    """全量/增量导入，返回可定位错误行清单。"""

    request = payload.to_ingest_request()
    try:
        result = container.ingestor.run(request)
    except (IngestError, ReaderError, MappingConfigError, OSError) as exc:
        return IngestResultResponse(
            result={"blocked": True, "block_reason": str(exc), "errors": [], "records": []}
        )
    return IngestResultResponse(result=result.as_dict())


@router.post("/ingest/retry", response_model=IngestResultResponse)
def retry_ingest(payload: RetryRequest, container: ServiceContainer = Depends(get_container)) -> IngestResultResponse:
    """按物理行号重试失败行（不传回原始明文，避免敏感数据二次外传）。"""

    request = payload.to_ingest_request()
    try:
        result = container.ingestor.retry_lines(
            request, payload.line_nos, payload.expected_digests
        )
    except (IngestError, ReaderError, MappingConfigError, OSError) as exc:
        return IngestResultResponse(
            result={"blocked": True, "block_reason": str(exc), "errors": [], "records": []}
        )
    return IngestResultResponse(result=result.as_dict())


@router.post("/pipeline/standardize", response_model=PipelineResponse)
def standardize(payload: StandardizeRequest, container: ServiceContainer = Depends(get_container)) -> PipelineResponse:
    """模块 A 全链路：导入 -> 质量 -> 分级 -> 脱敏 -> 闸门。"""

    request = payload.to_ingest_request()
    try:
        report = container.standardizer.run(
            request,
            thresholds=_thresholds(payload.thresholds),
            enable_mask=payload.enable_mask,
        )
    except (IngestError, ReaderError, MappingConfigError, OSError) as exc:
        return PipelineResponse(report={"blocked": True, "block_reasons": [str(exc)]})
    return PipelineResponse(report=report.as_dict())