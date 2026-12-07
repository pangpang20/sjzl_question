"""元数据接口：字段契约、数据源、映射配置校验与下发。"""

from __future__ import annotations

from fastapi import APIRouter, Depends

from ..a_ingest.mapping import MappingConfig, MappingConfigError
from ..common.fields import AUDIT_EXCLUDED_PREFIX, CANONICAL_FIELDS, FIELD_SPECS, SOURCE_SYSTEMS
from ..deps import ServiceContainer
from ..schemas import MappingValidationRequest, MappingValidationResponse
from .deps import get_container

router = APIRouter(prefix="/api/v1/meta", tags=["meta"])


@router.get("/fields")
def list_fields() -> dict:
    """标准实体字段契约（前端表格列、平台层校验共用）。"""

    return {
        "count": len(FIELD_SPECS),
        "internal_prefix": AUDIT_EXCLUDED_PREFIX,
        "fields": [
            {
                "name": spec.name,
                "label": spec.label,
                "kind": spec.kind,
                "required": spec.required,
                "max_length": spec.max_length,
                "pattern": spec.pattern,
            }
            for spec in FIELD_SPECS
        ],
        "canonical": list(CANONICAL_FIELDS),
    }


@router.get("/sources")
def list_sources(container: ServiceContainer = Depends(get_container)) -> dict:
    """支持的数据源及其映射版本。"""

    available = container.mapping_registry.available()
    return {
        "sources": [
            {"source_sys": name, "mapping_version": available.get(name), "configured": name in available}
            for name in SOURCE_SYSTEMS
        ]
    }


@router.get("/mappings")
def list_mappings(container: ServiceContainer = Depends(get_container)) -> dict:
    return {
        "available": container.mapping_registry.available(),
        "problems": container.mapping_registry.problems(),
    }


@router.post("/mappings/validate", response_model=MappingValidationResponse)
def validate_mapping(payload: MappingValidationRequest) -> MappingValidationResponse:
    """校验一份映射配置（平台层配置中心保存前调用）。"""

    try:
        config = MappingConfig.from_dict(payload.mapping)
    except MappingConfigError as exc:
        return MappingValidationResponse(
            valid=False,
            source_sys=exc.source_sys,
            version=str(payload.mapping.get("version", "1")),
            problems=exc.problems,
        )
    return MappingValidationResponse(
        valid=True,
        source_sys=config.source_sys,
        version=config.version,
        signature=config.signature(),
        rules_count=len(config.rules),
    )