"""算法层运行配置。

所有配置均可用环境变量覆盖（前缀 ``SJZL_ALGO_``），便于容器化部署。
"""

from __future__ import annotations

import os
from dataclasses import dataclass, field

DEFAULT_FIELD_MAPPING_DIR = os.path.join(os.path.dirname(__file__), "..", "config")
DEFAULT_CLASSIFICATION_RULES = os.path.join(
    os.path.dirname(__file__), "..", "config", "classification_rules.json"
)


def _env_int(name: str, default: int) -> int:
    raw = os.environ.get(name)
    if raw is None or raw.strip() == "":
        return default
    return int(raw)


@dataclass(frozen=True)
class Settings:
    """算法层进程级配置。"""

    app_name: str = "sjzl-algo"
    version: str = "0.1.0"
    field_mapping_dir: str = DEFAULT_FIELD_MAPPING_DIR
    classification_rules_path: str = DEFAULT_CLASSIFICATION_RULES
    max_error_samples: int = field(default_factory=lambda: _env_int("SJZL_ALGO_MAX_ERROR_SAMPLES", 200))
    max_quality_samples: int = field(default_factory=lambda: _env_int("SJZL_ALGO_MAX_QUALITY_SAMPLES", 3))
    masking_salt: str = field(
        default_factory=lambda: os.environ.get("SJZL_ALGO_MASKING_SALT", "sjzl-dev-salt-change-in-production")
    )
    #: 允许进入明文通道的最高分级（L1/L2 可明文，L3 及以上必须脱敏）
    plaintext_max_level: str = field(
        default_factory=lambda: os.environ.get("SJZL_ALGO_PLAINTEXT_MAX_LEVEL", "L2")
    )


def get_settings() -> Settings:
    """返回当前进程配置（每次读取环境变量，便于测试注入）。"""

    return Settings()