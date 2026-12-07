"""可配置字段映射（源字段 -> 标准实体字段）。

映射配置以 JSON 文件维护，平台层通过接口下发/校验，算法层执行。设计要点：
1. 每个目标字段可声明多个候选源字段，按顺序取第一个非空值——应对各系统列名不一致；
2. 支持默认值与变换链（去空白/大写/标准化/正则抽取/常量）；
3. 配置带版本号与签名，写入审计，保证「映射可追溯」；
4. 未匹配到的必需字段产生可定位行错误，不静默丢弃。
"""

from __future__ import annotations

import hashlib
import json
import os
import re
from dataclasses import dataclass, field
from typing import Any, Callable

from ..common.errors import FieldError
from ..common.fields import CANONICAL_FIELDS, FIELD_INDEX, NATURAL_KEY_FIELDS, SOURCE_SYSTEMS
from .normalize import normalize_field

# --------------------------------------------------------------------------- #
# 变换函数
# --------------------------------------------------------------------------- #


def _t_trim(value, params):
    return str(value).strip()


def _t_upper(value, params):
    return str(value).upper()


def _t_lower(value, params):
    return str(value).lower()


def _t_normalize(value, params):
    """按目标字段语义标准化（由 apply 调用时注入 target 字段名）。"""

    return value


def _t_constant(value, params):
    return params.get("value", value)


def _t_default(value, params):
    return value if str(value).strip() else params.get("value")


def _t_split_index(value, params):
    sep = params.get("sep", "|")
    index = int(params.get("index", 0))
    parts = str(value).split(sep)
    if index >= len(parts):
        raise ValueError(f"分割索引越界: {index}/{len(parts)}")
    return parts[index]


def _t_regex_extract(value, params):
    match = re.search(params.get("pattern", ""), str(value))
    if not match:
        raise ValueError(f"正则未命中: {params.get('pattern')}")
    group = params.get("group", 0)
    return match.group(group if isinstance(group, int) else int(group))


def _t_strip_prefix(value, params):
    prefix = params.get("prefix", "")
    text = str(value)
    return text[len(prefix):] if prefix and text.startswith(prefix) else text


def _t_upper_no_space(value, params):
    return re.sub(r"\s+", "", str(value)).upper()


#: 变换名 -> 实现（``normalize`` 由映射应用器特殊处理，按目标字段选标准化器）
TRANSFORMS: dict[str, Callable[[Any, dict], Any]] = {
    "trim": _t_trim,
    "upper": _t_upper,
    "lower": _t_lower,
    "constant": _t_constant,
    "default": _t_default,
    "split_index": _t_split_index,
    "regex_extract": _t_regex_extract,
    "strip_prefix": _t_strip_prefix,
    "upper_no_space": _t_upper_no_space,
}

NORMALIZE_TRANSFORM = "normalize"


class MappingConfigError(ValueError):
    """映射配置非法（带可读的问题清单）。"""

    def __init__(self, problems: list[str], source_sys: str = ""):
        self.problems = problems
        self.source_sys = source_sys
        super().__init__("; ".join(problems))


@dataclass(frozen=True)
class TransformSpec:
    name: str
    params: dict = field(default_factory=dict)

    @classmethod
    def parse(cls, raw) -> "TransformSpec":
        if isinstance(raw, str):
            return cls(name=raw)
        if isinstance(raw, dict) and "name" in raw:
            params = {k: v for k, v in raw.items() if k != "name"}
            return cls(name=str(raw["name"]), params=params)
        raise MappingConfigError([f"变换定义非法: {raw!r}"])


@dataclass(frozen=True)
class FieldRule:
    """一个目标字段的映射规则。"""

    target: str
    sources: tuple[str, ...] = ()
    required: bool = False
    transforms: tuple[TransformSpec, ...] = ()
    default: Any = None
    has_default: bool = False

    def as_dict(self) -> dict:
        payload: dict[str, Any] = {"target": self.target}
        if self.sources:
            payload["sources"] = list(self.sources)
        if self.required:
            payload["required"] = True
        if self.transforms:
            payload["transforms"] = [
                t.name if not t.params else {"name": t.name, **t.params} for t in self.transforms
            ]
        if self.has_default:
            payload["default"] = self.default
        return payload


@dataclass(frozen=True)
class MappingConfig:
    """一个数据源的完整字段映射配置。"""

    source_sys: str
    version: str = "1"
    rules: tuple[FieldRule, ...] = ()
    defaults: dict = field(default_factory=dict)
    natural_key: tuple[str, ...] = ()
    watermark_field: str | None = None
    description: str = ""

    # ------------------------------------------------------------------ #
    # 构建与校验
    # ------------------------------------------------------------------ #
    @classmethod
    def from_dict(cls, payload: dict) -> "MappingConfig":
        if not isinstance(payload, dict):
            raise MappingConfigError(["映射配置必须是 JSON 对象"])
        source_sys = str(payload.get("source_sys", "")).strip()
        rules = []
        for raw in payload.get("rules", []) or []:
            if not isinstance(raw, dict) or "target" not in raw:
                raise MappingConfigError(["rules 中缺少 target 字段"], source_sys)
            sources = raw.get("sources") or []
            if isinstance(sources, str):
                sources = [sources]
            rules.append(
                FieldRule(
                    target=str(raw["target"]).strip(),
                    sources=tuple(str(s).strip() for s in sources if str(s).strip()),
                    required=bool(raw.get("required", False)),
                    transforms=tuple(TransformSpec.parse(t) for t in raw.get("transforms", []) or []),
                    default=raw.get("default"),
                    has_default="default" in raw,
                )
            )
        config = cls(
            source_sys=source_sys,
            version=str(payload.get("version", "1")),
            rules=tuple(rules),
            defaults=dict(payload.get("defaults") or {}),
            natural_key=tuple(payload.get("natural_key") or ()),
            watermark_field=payload.get("watermark_field"),
            description=str(payload.get("description", "")),
        )
        problems = config.validate()
        if problems:
            raise MappingConfigError(problems, source_sys)
        return config

    def validate(self) -> list[str]:
        """返回配置问题清单；空列表表示可用。"""

        problems: list[str] = []
        if not self.source_sys:
            problems.append("缺少 source_sys")
        elif self.source_sys not in SOURCE_SYSTEMS:
            problems.append(f"source_sys 不在支持的数据源清单内: {self.source_sys}")

        seen_targets: set[str] = set()
        for rule in self.rules:
            if rule.target not in CANONICAL_FIELDS:
                problems.append(f"未知目标字段: {rule.target}")
            if rule.target in seen_targets:
                problems.append(f"目标字段重复映射: {rule.target}")
            seen_targets.add(rule.target)
            if not rule.sources and not rule.has_default:
                problems.append(f"目标字段 {rule.target} 既无源字段也无默认值")
            for transform in rule.transforms:
                if transform.name != NORMALIZE_TRANSFORM and transform.name not in TRANSFORMS:
                    problems.append(f"未知变换: {transform.name}（字段 {rule.target}）")

        for key_field in self.natural_key:
            if key_field not in CANONICAL_FIELDS:
                problems.append(f"natural_key 含未知字段: {key_field}")
            elif key_field not in seen_targets and key_field not in self.defaults:
                problems.append(f"natural_key 字段 {key_field} 未被映射填充")
        if not self.natural_key:
            problems.append("natural_key 不能为空（增量去重与重复检查依赖它）")
        for name, default in self.defaults.items():
            if name not in CANONICAL_FIELDS:
                problems.append(f"默认值字段未知: {name}")
        if self.watermark_field is not None:
            if self.watermark_field not in CANONICAL_FIELDS:
                problems.append(f"watermark_field 未知: {self.watermark_field}")
            elif self.watermark_field not in seen_targets:
                problems.append(f"watermark_field {self.watermark_field} 未被映射填充")
        return problems

    # ------------------------------------------------------------------ #
    # 元数据
    # ------------------------------------------------------------------ #
    def to_dict(self) -> dict:
        return {
            "source_sys": self.source_sys,
            "version": self.version,
            "description": self.description,
            "natural_key": list(self.natural_key),
            "watermark_field": self.watermark_field,
            "defaults": dict(self.defaults),
            "rules": [rule.as_dict() for rule in self.rules],
        }

    def signature(self) -> str:
        """配置签名（审计用：证明本批次用的是哪一版映射）。"""

        canonical = json.dumps(self.to_dict(), sort_keys=True, ensure_ascii=False)
        return hashlib.sha256(canonical.encode("utf-8")).hexdigest()[:16]

    def required_targets(self) -> tuple[str, ...]:
        return tuple(rule.target for rule in self.rules if rule.required)

    def target_of(self, source_field: str) -> str | None:
        for rule in self.rules:
            if source_field in rule.sources:
                return rule.target
        return None

    # ------------------------------------------------------------------ #
    # 应用
    # ------------------------------------------------------------------ #
    def apply(self, raw_row: dict) -> tuple[dict, dict, list[FieldError]]:
        """把一行源数据映射为标准字段。

        返回 ``(record, used_sources, errors)``；``used_sources`` 记录「目标字段 -> 命中的源列」，
        用于溯源与错误定位。
        """

        record: dict[str, Any] = {}
        used: dict[str, str] = {}
        errors: list[FieldError] = []

        for name, default in self.defaults.items():
            record[name] = default

        for rule in self.rules:
            value, source_used = self._pick(raw_row, rule)
            if value is None:
                if rule.has_default:
                    value = rule.default
                elif rule.required:
                    tried = "/".join(rule.sources) or "(无候选源列)"
                    errors.append(
                        FieldError(
                            code="SOURCE_FIELD_MISSING",
                            message=f"必需字段 {rule.target} 缺少源值，已尝试: {tried}",
                            field=rule.target,
                            source_field=rule.sources[0] if rule.sources else None,
                        )
                    )
                    continue
                elif any(source in raw_row for source in rule.sources):
                    # 列存在但值为空：保留 None，让质量报告能统计该字段空值率
                    record[rule.target] = None
                    continue
                else:
                    # 该列在本数据源中不存在：不产出该键，避免虚高空值率
                    continue

            try:
                value = self._transform(rule, value)
            except FieldError as err:
                errors.append(
                    FieldError(
                        code=err.code,
                        message=err.message,
                        field=rule.target,
                        source_field=source_used,
                    )
                )
                continue
            except ValueError as err:
                errors.append(
                    FieldError(
                        code="TRANSFORM_FAILED",
                        message=f"变换失败: {err}",
                        field=rule.target,
                        source_field=source_used,
                    )
                )
                continue

            record[rule.target] = value
            if source_used:
                used[rule.target] = source_used

        return record, used, errors

    def _pick(self, raw_row: dict, rule: FieldRule) -> tuple[Any, str | None]:
        for source in rule.sources:
            if source in raw_row:
                value = raw_row[source]
                if value is None:
                    continue
                if isinstance(value, str) and value.strip() == "":
                    continue
                return value, source
        return None, None

    def _transform(self, rule: FieldRule, value):
        current = value
        for transform in rule.transforms:
            if transform.name == NORMALIZE_TRANSFORM:
                current = normalize_field(rule.target, current)
                continue
            func = TRANSFORMS[transform.name]
            current = func(current, transform.params)
        if not any(t.name == NORMALIZE_TRANSFORM for t in rule.transforms):
            # 未显式声明 normalize 时，对已知字段仍做一次标准化，避免各接入点行为不一致
            if rule.target in FIELD_INDEX and FIELD_INDEX[rule.target].kind in ("decimal", "datetime"):
                current = normalize_field(rule.target, current)
        return current

    def unmapped_columns(self, raw_row: dict) -> list[str]:
        mapped = {source for rule in self.rules for source in rule.sources}
        return [col for col in raw_row if col not in mapped]


class MappingRegistry:
    """从配置目录加载各数据源的映射版本。"""

    def __init__(self, mapping_dir: str):
        self.mapping_dir = mapping_dir
        self._cache: dict[tuple[str, str], MappingConfig] = {}
        self._latest: dict[str, str] = {}
        self._problems: list[str] = []
        self.reload()

    @staticmethod
    def _file_pattern(source_sys: str) -> re.Pattern:
        return re.compile(rf"^mapping\.{re.escape(source_sys)}(?:\.v(?P<version>[^.]+))?\.json$")

    def reload(self) -> None:
        self._cache.clear()
        self._latest.clear()
        self._problems.clear()
        if not os.path.isdir(self.mapping_dir):
            self._problems.append(f"映射目录不存在: {self.mapping_dir}")
            return
        for filename in sorted(os.listdir(self.mapping_dir)):
            if not filename.startswith("mapping.") or not filename.endswith(".json"):
                continue
            path = os.path.join(self.mapping_dir, filename)
            try:
                with open(path, encoding="utf-8") as handle:
                    payload = json.load(handle)
                config = MappingConfig.from_dict(payload)
            except (OSError, json.JSONDecodeError, MappingConfigError) as exc:
                self._problems.append(f"{filename}: {exc}")
                continue
            key = (config.source_sys, config.version)
            self._cache[key] = config
            # 版本号按自然排序，数字版本优先
            current = self._latest.get(config.source_sys)
            if current is None or _version_key(config.version) > _version_key(current):
                self._latest[config.source_sys] = config.version

    def problems(self) -> list[str]:
        return list(self._problems)

    def available(self) -> dict[str, str]:
        return dict(self._latest)

    def get(self, source_sys: str, version: str | None = None) -> MappingConfig:
        version = version or self._latest.get(source_sys)
        if version is None:
            raise MappingConfigError(
                [f"数据源 {source_sys} 无可用映射配置（目录 {self.mapping_dir}）"], source_sys
            )
        try:
            return self._cache[(source_sys, version)]
        except KeyError:
            raise MappingConfigError(
                [f"数据源 {source_sys} 的映射版本 {version} 不存在"], source_sys
            ) from None

    def register(self, config: MappingConfig) -> None:
        """运行时下发/覆盖映射（平台层配置中心调用）。"""

        self._cache[(config.source_sys, config.version)] = config
        self._latest[config.source_sys] = config.version


def _version_key(version: str):
    return tuple(int(part) if part.isdigit() else part for part in re.split(r"[._-]", version))


__all__ = [
    "MappingConfig",
    "MappingConfigError",
    "MappingRegistry",
    "FieldRule",
    "TransformSpec",
    "TRANSFORMS",
    "NATURAL_KEY_FIELDS",
]