"""脱敏（FR-A2 后半）：mask / hash / tokenize / drop，动作由分级决策驱动。

安全默认：若字段分级高于明文许可等级而规则要求 ``keep``，一律强制降级为 ``mask``，
避免「规则写错就明文出域」。tokenize 使用 HMAC-SHA256（密钥来自配置的 salt），
同一值可稳定得到同一 token，供后续 PPRL/对齐在密文域使用。
"""

from __future__ import annotations

import hashlib
import hmac
from dataclasses import dataclass, field

from .classification import LEVEL_ORDER, ClassificationDecision, Classifier, UnauthorizedFieldError

SENSITIVE_ACTIONS = ("mask", "hash", "tokenize", "drop")


class MaskingError(ValueError):
    """脱敏失败。"""


def _to_text(value) -> str:
    if value is None:
        return ""
    if isinstance(value, str):
        return value
    return str(value)


@dataclass(frozen=True)
class MaskingApplied:
    """一个字段的脱敏执行记录（入审计）。"""

    field: str
    level: str
    requested_action: str
    applied_action: str
    rule_id: str
    forced: bool = False

    def as_dict(self) -> dict:
        return {
            "field": self.field,
            "level": self.level,
            "requested_action": self.requested_action,
            "applied_action": self.applied_action,
            "rule_id": self.rule_id,
            "forced": self.forced,
        }


class Desensitizer:
    """按分级决策对记录做脱敏。"""

    def __init__(self, salt: str, *, plaintext_max_level: str = "L2"):
        if not salt:
            raise MaskingError("脱敏 salt 不能为空")
        self._salt = salt.encode("utf-8")
        self.plaintext_max_level = plaintext_max_level

    # ------------------------------------------------------------------ #
    # 单值动作
    # ------------------------------------------------------------------ #
    def mask(self, value, keep_head: int = 2, keep_tail: int = 2) -> str:
        text = _to_text(value)
        if not text:
            return ""
        if len(text) <= keep_head + keep_tail:
            return "*" * len(text)
        return text[:keep_head] + "*" * (len(text) - keep_head - keep_tail) + text[-keep_tail:]

    def digest(self, value, length: int = 16) -> str:
        text = _to_text(value)
        return hmac.new(self._salt, text.encode("utf-8"), hashlib.sha256).hexdigest()[:length]

    def hmac_hex(self, value, length: int = 64) -> str:
        return self.digest(value, length)

    def tokenize(self, value) -> str:
        """稳定假名化 token（不可逆，可跨批次比较）。"""

        return "tk_" + self.digest(value, 32)

    # ------------------------------------------------------------------ #
    # 记录级动作
    # ------------------------------------------------------------------ #
    def apply(
        self,
        record: dict,
        decisions: dict[str, ClassificationDecision],
        *,
        source_sys: str | None = None,
    ) -> tuple[dict, list[MaskingApplied]]:
        """返回 ``(脱敏记录, 执行记录)``；分级高于明文等级的字段必不保留明文。"""

        source = source_sys or str(record.get("source_sys") or "")
        masked: dict = {}
        applied: list[MaskingApplied] = []

        for name, value in record.items():
            if name.startswith("_"):
                masked[name] = value  # 内部溯源字段不含业务明文
                continue
            decision = decisions.get(name)
            if decision is None:
                raise MaskingError(f"字段 {name} 缺少分级决策，拒绝脱敏（安全默认：不落明文）")
            action, forced = self._effective_action(decision)
            masked[name] = self._apply_action(action, value, name)
            applied.append(
                MaskingApplied(
                    field=name,
                    level=decision.level,
                    requested_action=decision.action,
                    applied_action=action,
                    rule_id=decision.rule_id,
                    forced=forced,
                )
            )
        _ = source
        return masked, applied

    def _effective_action(self, decision: ClassificationDecision) -> tuple[str, bool]:
        over_level = LEVEL_ORDER[decision.level] > LEVEL_ORDER[self.plaintext_max_level]
        if over_level and decision.action == "keep":
            return "mask", True
        return decision.action, False

    def _apply_action(self, action: str, value, field_name: str):
        if action == "keep":
            return value
        if action == "drop":
            return None
        if action == "mask":
            if isinstance(value, (int, float)):
                return self.mask(str(value), keep_head=1, keep_tail=0)
            return self.mask(value)
        if action == "hash":
            return self.hmac_hex(value)
        if action == "tokenize":
            return self.tokenize(value)
        raise MaskingError(f"未知脱敏动作 {action}（字段 {field_name}）")


@dataclass
class MaskingReport:
    """一次脱敏的汇总（入审计日志）。"""

    source_sys: str
    applied: list[dict] = field(default_factory=list)
    forced_count: int = 0

    def as_dict(self) -> dict:
        return {
            "source_sys": self.source_sys,
            "forced_count": self.forced_count,
            "applied": self.applied,
        }


def find_plaintext_rule_leaks(
    applied: list[MaskingApplied],
    plaintext_max_level: str = "L2",
) -> list[str]:
    """检测「规则要求 keep 但字段等级高于明文许可等级」的配置缺陷。

    正常脱敏（mask/hash/tokenize/drop）不产生告警；仅当规则误配 `keep` 命中，
    使闸门能区分「真实规则泄漏」与「正常脱敏后的值」，避免告警疲劳。
    """

    max_order = LEVEL_ORDER[plaintext_max_level]
    return [
        item.field
        for item in applied
        if item.requested_action == "keep" and LEVEL_ORDER[item.level] > max_order
    ]


def build_plaintext_projection(
    record: dict,
    classifier: Classifier,
    *,
    source_sys: str,
    plaintext_max_level: str = "L2",
    authorized_fields: tuple[str, ...] = (),
) -> dict:
    """生成可进入明文通道的字段投影。

    - 等级 ≤ ``plaintext_max_level`` 的字段直接透出；
    - 其余字段必须显式出现在 ``authorized_fields`` 中，否则抛
      :class:`UnauthorizedFieldError`（AC：未授权字段不得进入 PPRL 明文通道）。
    """

    allowed: dict = {}
    violations: list[str] = []
    for name, value in record.items():
        if name.startswith("_"):
            continue
        if classifier.allowed_in_plaintext(name, source_sys, plaintext_max_level):
            allowed[name] = value
            continue
        if name in authorized_fields:
            allowed[name] = value
            continue
        violations.append(name)
    if violations:
        raise UnauthorizedFieldError(
            f"字段超出明文通道许可等级 {plaintext_max_level} 且未授权: {', '.join(sorted(violations))}",
            fields=tuple(sorted(violations)),
        )
    return allowed


def assert_pprl_input(projection: dict, classifier: Classifier, source_sys: str) -> None:
    """PPRL 明文通道入口断言：任何敏感字段混入即失败。"""

    classifier.assert_plaintext_safe(projection.keys(), source_sys)