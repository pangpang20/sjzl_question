"""跨模块共享的领域定义（字段契约、错误类型）。"""

from .errors import FieldError, RowError
from .fields import (
    CANONICAL_FIELDS,
    FIELD_INDEX,
    FIELD_SPECS,
    NATURAL_KEY_FIELDS,
    SOURCE_SYSTEMS,
    FieldSpec,
)

__all__ = [
    "CANONICAL_FIELDS",
    "FIELD_INDEX",
    "FIELD_SPECS",
    "NATURAL_KEY_FIELDS",
    "SOURCE_SYSTEMS",
    "FieldSpec",
    "FieldError",
    "RowError",
]