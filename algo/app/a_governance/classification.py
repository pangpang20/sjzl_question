"""数据分类分级（FR-A2 前半）：规则可配置、决策可审计。

分级采用政务数据常用的五级：L1 公开 / L2 内部 / L3 敏感 / L4 重要 / L5 核心。
每条字段的分级决策记录「命中规则 + 规则集版本 + 规则集签名」，写入审计日志，
从而满足「分级规则可配置、可审计」与「未授权字段不得进入 PPRL 明文通道」。
"""

from __future__ import annotations

import hashlib
import json
import os
import re
from dataclasses import dataclass, field

LEVELS = ("L1", "L2", "L3", "L4", "L5")
LEVEL_LABELS = {
    "L1": "公开",
    "L2": "内部",
    "L3": "敏感",
    "L4": "重要",
    "L5": "核心",
}
LEVEL_ORDER = {level: index for index, level in enumerate(LEVELS)}

ACTIONS = ("keep", "mask", "hash", "tokenize", "drop")


class ClassificationConfigError(ValueError):
    """分级规则集非法。"""


@dataclass(frozen=True)
class ClassificationRule:
    """一条分级规则。

    ``fields`` 支持精确名、``前缀*`` 通配、``re:正则`` 三种写法；``sources`` 为空表示不限数据源。
    """

    id: str
    level: str
    action: str = "mask"
    sources: tuple[str, ...] = ()
    fields: tuple[str, ...] = ()
    category: str = ""
    reason: str = ""
    priority: int = 100

    def matches(self, field_name: str, source_sys: str) -> bool:
        if self.sources and source_sys not in self.sources:
            return False
        if not self.fields:
            return True
        return any(_field_pattern_match(pattern, field_name) for pattern in self.fields)


def _field_pattern_match(pattern: str, field_name: str) -> bool:
    if pattern == "*":
        return True
    if pattern.startswith("re:"):
        return re.match(pattern[3:], field_name) is not None
    if pattern.endswith("*"):
        return field_name.startswith(pattern[:-1])
    return field_name == pattern


@dataclass(frozen=True)
class ClassificationDecision:
    """单字段分级决策（可直接入审计）。"""

    field: str
    source_sys: str
    level: str
    label: str
    action: str
    rule_id: str
    category: str
    reason: str
    ruleset_version: str
    ruleset_signature: str

    def as_dict(self) -> dict:
        return {
            "field": self.field,
            "source_sys": self.source_sys,
            "level": self.level,
            "label": self.label,
            "action": self.action,
            "rule_id": self.rule_id,
            "category": self.category,
            "reason": self.reason,
            "ruleset_version": self.ruleset_version,
            "ruleset_signature": self.ruleset_signature,
        }


@dataclass
class ClassificationRuleset:
    """分级规则集：可配置、带版本与签名。"""

    version: str = "1.0.0"
    default_level: str = "L2"
    default_action: str = "mask"
    rules: tuple[ClassificationRule, ...] = ()

    @classmethod
    def from_dict(cls, payload: dict) -> "ClassificationRuleset":
        if not isinstance(payload, dict):
            raise ClassificationConfigError("分级规则集必须是 JSON 对象")
        version = str(payload.get("ruleset_version", "1.0.0"))
        default_level = str(payload.get("default_level", "L2")).upper()
        default_action = str(payload.get("default_action", "mask")).lower()
        if default_level not in LEVELS:
            raise ClassificationConfigError(f"default_level 非法: {default_level}")
        if default_action not in ACTIONS:
            raise ClassificationConfigError(f"default_action 非法: {default_action}")

        rules = []
        seen: set[str] = set()
        for raw in payload.get("rules", []) or []:
            rule_id = str(raw.get("id", "")).strip()
            if not rule_id:
                raise ClassificationConfigError("规则缺少 id")
            if rule_id in seen:
                raise ClassificationConfigError(f"规则 id 重复: {rule_id}")
            seen.add(rule_id)
            level = str(raw.get("level", default_level)).upper()
            if level not in LEVELS:
                raise ClassificationConfigError(f"规则 {rule_id} 的 level 非法: {level}")
            action = str(raw.get("action", default_action)).lower()
            if action not in ACTIONS:
                raise ClassificationConfigError(f"规则 {rule_id} 的 action 非法: {action}")
            rules.append(
                ClassificationRule(
                    id=rule_id,
                    level=level,
                    action=action,
                    sources=tuple(raw.get("sources") or ()),
                    fields=tuple(raw.get("fields") or ()),
                    category=str(raw.get("category", "")),
                    reason=str(raw.get("reason", "")),
                    priority=int(raw.get("priority", 100)),
                )
            )
        rules.sort(key=lambda rule: (rule.priority, rule.id))
        return cls(
            version=version,
            default_level=default_level,
            default_action=default_action,
            rules=tuple(rules),
        )

    @classmethod
    def load(cls, path: str) -> "ClassificationRuleset":
        with open(path, encoding="utf-8") as handle:
            return cls.from_dict(json.load(handle))

    def to_dict(self) -> dict:
        return {
            "ruleset_version": self.version,
            "default_level": self.default_level,
            "default_action": self.default_action,
            "rules": [
                {
                    "id": rule.id,
                    "level": rule.level,
                    "action": rule.action,
                    "sources": list(rule.sources),
                    "fields": list(rule.fields),
                    "category": rule.category,
                    "reason": rule.reason,
                    "priority": rule.priority,
                }
                for rule in self.rules
            ],
        }

    def signature(self) -> str:
        canonical = json.dumps(self.to_dict(), sort_keys=True, ensure_ascii=False)
        return hashlib.sha256(canonical.encode("utf-8")).hexdigest()[:16]

    def validate(self) -> list[str]:
        problems: list[str] = []
        ids = [rule.id for rule in self.rules]
        if len(ids) != len(set(ids)):
            problems.append("规则 id 存在重复")
        covered_levels = {rule.level for rule in self.rules}
        if not covered_levels:
            problems.append("规则集为空，至少需要一条规则")
        return problems


class Classifier:
    """按规则集对字段做分级决策，并产出可审计轨迹。"""

    def __init__(self, ruleset: ClassificationRuleset):
        problems = ruleset.validate()
        if problems:
            raise ClassificationConfigError("; ".join(problems))
        self.ruleset = ruleset
        self._cache: dict[tuple[str, str], ClassificationDecision] = {}

    @classmethod
    def from_path(cls, path: str) -> "Classifier":
        if not os.path.exists(path):
            raise ClassificationConfigError(f"分级规则文件不存在: {path}")
        return cls(ClassificationRuleset.load(path))

    def classify(self, field_name: str, source_sys: str = "") -> ClassificationDecision:
        cache_key = (field_name, source_sys)
        cached = self._cache.get(cache_key)
        if cached is not None:
            return cached
        decision = self._decide(field_name, source_sys)
        self._cache[cache_key] = decision
        return decision

    def _decide(self, field_name: str, source_sys: str) -> ClassificationDecision:
        for rule in self.ruleset.rules:
            if rule.matches(field_name, source_sys):
                return self._build(field_name, source_sys, rule.level, rule.action, rule.id, rule.category, rule.reason)
        return self._build(
            field_name,
            source_sys,
            self.ruleset.default_level,
            self.ruleset.default_action,
            "R-DEFAULT",
            "默认分级",
            "未命中任何规则，按默认级别处理",
        )

    def _build(self, field_name, source_sys, level, action, rule_id, category, reason) -> ClassificationDecision:
        return ClassificationDecision(
            field=field_name,
            source_sys=source_sys,
            level=level,
            label=LEVEL_LABELS[level],
            action=action,
            rule_id=rule_id,
            category=category,
            reason=reason,
            ruleset_version=self.ruleset.version,
            ruleset_signature=self.ruleset.signature(),
        )

    def classify_record(self, record: dict, source_sys: str | None = None) -> dict[str, ClassificationDecision]:
        """对整条记录的每个字段分级；`_` 前缀的内部字段不分级。"""

        source = source_sys or str(record.get("source_sys") or "")
        return {
            name: self.classify(name, source)
            for name in record
            if not name.startswith("_")
        }

    def allowed_in_plaintext(self, field_name: str, source_sys: str, plaintext_max_level: str = "L2") -> bool:
        """字段是否可出现在明文通道（PPRL 明文投影/工作台明文展示）。"""

        decision = self.classify(field_name, source_sys)
        return LEVEL_ORDER[decision.level] <= LEVEL_ORDER[plaintext_max_level]

    def assert_plaintext_safe(self, fields, source_sys: str, plaintext_max_level: str = "L2") -> None:
        """校验一组字段是否全部允许明文；不允许时抛错（阻断而非降级）。"""

        blocked = [name for name in fields if not self.allowed_in_plaintext(name, source_sys, plaintext_max_level)]
        if blocked:
            raise UnauthorizedFieldError(
                f"字段超出明文通道许可等级 {plaintext_max_level}: {', '.join(sorted(blocked))}",
                fields=tuple(blocked),
            )


class UnauthorizedFieldError(PermissionError):
    """未授权字段试图进入明文通道。"""

    def __init__(self, message: str, fields: tuple[str, ...] = ()):
        self.fields = fields
        super().__init__(message)


@dataclass
class ClassificationAudit:
    """一次分级审计轨迹（可序列化入审计日志）。"""

    source_sys: str
    ruleset_version: str
    ruleset_signature: str
    decisions: list[dict] = field(default_factory=list)

    @classmethod
    def build(cls, classifier: Classifier, decisions) -> "ClassificationAudit":
        return cls(
            source_sys=decisions[0].source_sys if decisions else "",
            ruleset_version=classifier.ruleset.version,
            ruleset_signature=classifier.ruleset.signature(),
            decisions=[d.as_dict() for d in decisions],
        )

    def as_dict(self) -> dict:
        return {
            "source_sys": self.source_sys,
            "ruleset_version": self.ruleset_version,
            "ruleset_signature": self.ruleset_signature,
            "decisions": self.decisions,
        }