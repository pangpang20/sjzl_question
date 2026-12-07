"""标准实体字段定义（模块 A 输出契约）。

平台层与算法层共享同一份字段清单；前端展示与 PPRL 通道白名单也从这里派生。
"""

from __future__ import annotations

import re
from dataclasses import dataclass


@dataclass(frozen=True)
class FieldSpec:
    """一个标准字段的类型/约束描述。"""

    name: str
    label: str
    kind: str  # str | decimal | datetime | enum
    required: bool = False
    max_length: int | None = None
    pattern: str | None = None
    enum_values: tuple[str, ...] = ()

    def check(self, value) -> str | None:
        """校验单个字段值，返回错误码；合法返回 None。"""

        if value is None or (isinstance(value, str) and value.strip() == ""):
            return "REQUIRED_MISSING" if self.required else None
        if self.kind == "decimal":
            try:
                amount = float(value)
            except (TypeError, ValueError):
                return "NOT_DECIMAL"
            if amount < 0:
                return "NEGATIVE_VALUE"
            return None
        if self.kind == "datetime":
            return None if hasattr(value, "isoformat") else "NOT_DATETIME"
        text = str(value)
        if self.max_length is not None and len(text) > self.max_length:
            return "TOO_LONG"
        if self.pattern is not None and not re.match(self.pattern, text):
            return "PATTERN_MISMATCH"
        if self.enum_values and text not in self.enum_values:
            return "NOT_IN_ENUM"
        return None


USCC_PATTERN = r"^[0-9A-HJ-NPQRTUWXY]{18}$"

#: 内部溯源字段前缀（``_source_row_no`` 等），不属于业务字段，不参与分级与质量统计
AUDIT_EXCLUDED_PREFIX = "_"

#: 标准实体记录字段清单（顺序即输出顺序）。
FIELD_SPECS: tuple[FieldSpec, ...] = (
    FieldSpec("source_sys", "来源系统", "str", required=True, max_length=32),
    FieldSpec("source_record_key", "源系统主键", "str", required=True, max_length=128),
    FieldSpec("uscc", "统一社会信用代码", "str", max_length=18, pattern=USCC_PATTERN),
    FieldSpec("ent_name", "企业名称", "str", max_length=256),
    FieldSpec("legal_rep", "法定代表人", "str", max_length=64),
    FieldSpec("address", "注册地址", "str", max_length=512),
    FieldSpec("industry_code", "行业码", "str", max_length=16),
    FieldSpec("valid_from", "有效起始", "datetime"),
    FieldSpec("valid_to", "有效截止", "datetime"),
    FieldSpec("status", "登记状态", "str", max_length=16),
    FieldSpec("biz_no", "业务单号(报关/申报)", "str", max_length=64),
    FieldSpec("hs_code", "HS 商品编码", "str", max_length=10, pattern=r"^\d{4,10}$"),
    FieldSpec("qty", "数量", "decimal"),
    FieldSpec("amount", "货值/金额", "decimal"),
    FieldSpec("currency", "币种", "str", max_length=3),
    FieldSpec("occurred_at", "业务发生时间", "datetime"),
    FieldSpec("port_code", "口岸代码", "str", max_length=16),
    FieldSpec("container_no", "集装箱号", "str", max_length=32),
    FieldSpec("voyage_no", "航次", "str", max_length=32),
    FieldSpec("tax_refund_amount", "退税金额", "decimal"),
    FieldSpec("forex_receipt_amount", "收汇金额", "decimal"),
    FieldSpec("counterparty_uscc", "交易对手统一社会信用代码", "str", max_length=18, pattern=USCC_PATTERN),
)

FIELD_INDEX = {spec.name: spec for spec in FIELD_SPECS}
CANONICAL_FIELDS: tuple[str, ...] = tuple(FIELD_INDEX)

#: 可作为「自然键」用于增量去重 / 重复检查的候选字段
NATURAL_KEY_FIELDS: tuple[str, ...] = (
    "source_sys",
    "source_record_key",
)

#: 跨源主体级去重可用的候选字段（MDM/对齐全量去重时使用）
SUBJECT_KEY_FIELDS: tuple[str, ...] = (
    "uscc",
    "biz_no",
)

#: 支持接入的数据源（PRD §8）
SOURCE_SYSTEMS: tuple[str, ...] = (
    "customs_declaration",  # 出口报关单
    "import_declaration",  # 进口报关单
    "tax_declaration",  # 税务申报
    "business_registration",  # 工商登记
    "logistics",  # 物流/运输
    "forex",  # 外汇/银行流水
)