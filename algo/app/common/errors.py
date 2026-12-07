"""字段级 / 行级错误类型。

错误必须能定位到「源文件行号 + 目标字段 + 错误码」，供模块 A 的错误行定位与重试使用。
"""

from __future__ import annotations

import hashlib
from dataclasses import dataclass, field


def raw_digest(raw_row: dict) -> str:
    """源行内容指纹（不含明文字段值的可对外摘要，用于重试时校验源行未变更）。

    算法层与平台层共用同一口径：``RowError`` 落库的 ``raw_digest`` 与重试校验
    时重算的摘要必须一致。
    """

    if not raw_row:
        return hashlib.sha256(b"").hexdigest()[:16]
    return hashlib.sha256(repr(sorted(raw_row.items())).encode("utf-8")).hexdigest()[:16]


@dataclass
class FieldError(Exception):
    """单个字段的标准化/映射错误（可抛可收集，便于两级使用）。"""

    code: str
    message: str
    field: str | None = None
    source_field: str | None = None

    def __post_init__(self) -> None:
        super().__init__(f"[{self.code}] {self.message}")

    def as_dict(self) -> dict:
        payload = {"code": self.code, "message": self.message}
        if self.field:
            payload["field"] = self.field
        if self.source_field:
            payload["source_field"] = self.source_field
        return payload


@dataclass
class RowError:
    """一行数据的错误集合，带可定位的物理行号与数据行号。"""

    source_sys: str
    row_no: int
    line_no: int
    raw_digest: str
    errors: list[FieldError] = field(default_factory=list)
    raw_row: dict = field(default_factory=dict, repr=False)

    @classmethod
    def build(
        cls,
        source_sys: str,
        row_no: int,
        line_no: int,
        raw_row: dict,
        errors: list[FieldError],
    ) -> "RowError":
        return cls(
            source_sys=source_sys,
            row_no=row_no,
            line_no=line_no,
            raw_digest=raw_digest(raw_row),
            errors=list(errors),
            raw_row=dict(raw_row),
        )

    def as_dict(self) -> dict:
        return {
            "source_sys": self.source_sys,
            "row_no": self.row_no,
            "line_no": self.line_no,
            "raw_digest": self.raw_digest,
            "errors": [err.as_dict() for err in self.errors],
        }