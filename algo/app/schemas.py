"""算法层 REST 契约（Pydantic 模型）。

平台层以此为准生成 gRPC/REST 适配；字段命名保持 snake_case，与数据库列一致。
"""

from __future__ import annotations

from datetime import datetime
from typing import Any, Literal

from pydantic import BaseModel, Field, field_validator

Mode = Literal["full", "incremental"]


class HealthCheck(BaseModel):
    name: str
    status: Literal["up", "down", "degraded"]
    detail: str = ""


class HealthResponse(BaseModel):
    status: Literal["ok", "degraded"]
    service: str
    version: str
    checks: list[HealthCheck] = Field(default_factory=list)


class IngestRunRequest(BaseModel):
    source_sys: str
    mode: Mode = "full"
    path: str | None = None
    content: str | None = None
    fmt: Literal["csv", "jsonl", "json"] | None = None
    encoding: str = "utf-8-sig"
    delimiter: str | None = None
    mapping_version: str | None = None
    since: datetime | None = None
    strict: bool = False
    max_error_samples: int | None = None

    @field_validator("source_sys")
    @classmethod
    def _non_empty(cls, value: str) -> str:
        if not value.strip():
            raise ValueError("source_sys 不能为空")
        return value.strip()

    def to_ingest_request(self):
        from .a_ingest.ingestion import IngestRequest

        return IngestRequest(
            source_sys=self.source_sys,
            mode=self.mode,
            path=self.path,
            content=self.content,
            fmt=self.fmt,
            encoding=self.encoding,
            delimiter=self.delimiter,
            mapping_version=self.mapping_version,
            since=self.since,
            strict=self.strict,
            max_error_samples=self.max_error_samples,
        )


class IngestResultResponse(BaseModel):
    result: dict[str, Any]


class RetryRequest(IngestRunRequest):
    """失败行重试：复用原导入请求（同一源文件），只重跑指定物理行。"""

    line_nos: list[int]
    #: 原始失败行指纹（``line_no -> raw_digest``）：源行已被改写时拒绝导入，避免导入无关数据
    expected_digests: dict[int, str] | None = None

    @field_validator("line_nos")
    @classmethod
    def _non_empty(cls, value: list[int]) -> list[int]:
        if not value:
            raise ValueError("line_nos 不能为空")
        return value


class QualityThresholdsModel(BaseModel):
    required_null_rate_max: float = 0.0
    null_rate_max: float = 0.05
    format_error_rate_max: float = 0.01
    duplicate_rate_max: float = 0.0
    pk_conflict_max: int = 0
    min_rows: int = 1


class StandardizeRequest(IngestRunRequest):
    enable_mask: bool = True
    thresholds: QualityThresholdsModel | None = None


class PipelineResponse(BaseModel):
    report: dict[str, Any]


class MappingValidationRequest(BaseModel):
    mapping: dict[str, Any]


class MappingValidationResponse(BaseModel):
    valid: bool
    source_sys: str
    version: str
    signature: str = ""
    problems: list[str] = Field(default_factory=list)
    rules_count: int = 0


class ClassificationAuditResponse(BaseModel):
    ruleset: dict[str, Any]
    decision_count: int
    sample_decisions: list[dict[str, Any]] = Field(default_factory=list)


class PlaintextProjectionRequest(BaseModel):
    source_sys: str
    record: dict[str, Any]
    authorized_fields: list[str] = Field(default_factory=list)


class PlaintextProjectionResponse(BaseModel):
    allowed: bool
    projection: dict[str, Any] = Field(default_factory=dict)
    blocked_fields: list[str] = Field(default_factory=list)
    message: str = ""