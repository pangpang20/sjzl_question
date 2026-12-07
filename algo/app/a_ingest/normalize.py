"""数据标准化：USCC、名称、地址、日期、金额、行业码。

标准化是模块 A 的核心——多源同名不同企、同企不同名的问题在对齐之前先把值收敛到可比较形态。
所有函数遇到非法输入抛 ``FieldError``，由上层收集为可定位的行错误。
"""

from __future__ import annotations

import re
import unicodedata
from datetime import date, datetime
from decimal import Decimal, InvalidOperation

from ..common.errors import FieldError

USCC_RE = re.compile(r"^[0-9A-HJ-NPQRTUWXY]{18}$")
INDUSTRY_RE = re.compile(r"^[A-Z]\d{2,4}$")
_WS_RE = re.compile(r"\s+")
_ADDR_NOISE_RE = re.compile(r"[\s·・,，.。;；:：()（）\[\]【】\"'“”‘’]")
_CURRENCY_NOISE_RE = re.compile(r"[¥￥$€,，\s]")
_CJK_RE = re.compile(r"[\u4e00-\u9fff]")

_DATE_FORMATS = (
    "%Y-%m-%d",
    "%Y/%m/%d",
    "%Y.%m.%d",
    "%Y%m%d",
    "%Y-%m-%dT%H:%M:%S",
    "%Y-%m-%d %H:%M:%S",
    "%Y-%m-%dT%H:%M:%S%z",
)


def _fullwidth_to_halfwidth(text: str) -> str:
    return unicodedata.normalize("NFKC", text)


def _clean(value) -> str:
    if value is None:
        return ""
    return _fullwidth_to_halfwidth(str(value)).strip()


def normalize_uscc(value) -> str:
    """统一社会信用代码：全角转半角、大写、去分隔符，并校验 18 位字符集。"""

    text = _clean(value).upper()
    text = re.sub(r"[\s\-－]", "", text)
    if not text:
        raise FieldError("USCC_EMPTY", "统一社会信用代码为空")
    if not USCC_RE.match(text):
        raise FieldError("USCC_INVALID", f"统一社会信用代码非法: {text}")
    return text


def normalize_name(value) -> str:
    """企业名称：NFKC、去空白、去括号类噪声，中文保留原文，英文大写。"""

    text = _clean(value)
    if not text:
        raise FieldError("NAME_EMPTY", "企业名称为空")
    text = text.replace("（", "(").replace("）", ")")
    if _CJK_RE.search(text):
        # 中文名称内部空白无意义，直接去除
        return _WS_RE.sub("", text)
    # 拉丁名称保留词间单空格
    return _WS_RE.sub(" ", text).upper()


def name_prefix(value, length: int = 1) -> str:
    """取名称前缀，供模块 B 分块键使用（不改变主存储值）。"""

    return normalize_name(value)[:length]


def normalize_address(value) -> str:
    """地址：去标点/空白，全角转半角，便于地址相似度比较。"""

    text = _clean(value)
    if not text:
        raise FieldError("ADDRESS_EMPTY", "地址为空")
    return _ADDR_NOISE_RE.sub("", text)


def normalize_legal_rep(value) -> str:
    """法定代表人：去空白，中文保留，英文大写。"""

    text = _WS_RE.sub("", _clean(value))
    if not text:
        raise FieldError("LEGAL_REP_EMPTY", "法定代表人为空")
    return text if _CJK_RE.search(text) else text.upper()


def normalize_industry_code(value) -> str:
    """行业码：大写、去点号，形如 A01 / C39 等。"""

    text = _clean(value).upper().replace(".", "").replace("-", "")
    if not text:
        raise FieldError("INDUSTRY_EMPTY", "行业码为空")
    if not INDUSTRY_RE.match(text):
        raise FieldError("INDUSTRY_INVALID", f"行业码非法: {text}")
    return text


def normalize_decimal(value) -> Decimal:
    """金额/数量：去货币符号与千分位，转 Decimal（保留 6 位小数）。"""

    if isinstance(value, Decimal):
        amount = value
    elif isinstance(value, (int, float)):
        amount = Decimal(str(value))
    else:
        text = _CURRENCY_NOISE_RE.sub("", _clean(value))
        if text == "":
            raise FieldError("DECIMAL_EMPTY", "金额/数量为空")
        try:
            amount = Decimal(text)
        except InvalidOperation as exc:  # pragma: no cover - 依赖具体输入
            raise FieldError("DECIMAL_INVALID", f"金额/数量非法: {value}") from exc
    if amount.is_nan() or amount.is_infinite():
        raise FieldError("DECIMAL_INVALID", f"金额/数量非法: {value}")
    if amount < 0:
        raise FieldError("DECIMAL_NEGATIVE", f"金额/数量不可为负: {value}")
    return amount.quantize(Decimal("0.000001"))


def normalize_int(value) -> int:
    amount = normalize_decimal(value)
    if amount != amount.to_integral_value():
        raise FieldError("INT_NOT_INTEGER", f"期望整数，实际 {value}")
    return int(amount)


def normalize_date(value) -> datetime:
    """日期/时间：支持 ISO 与常见政务格式，统一为 ``datetime``。"""

    if isinstance(value, datetime):
        return value
    if isinstance(value, date):
        return datetime(value.year, value.month, value.day)
    text = _clean(value)
    if not text:
        raise FieldError("DATE_EMPTY", "日期为空")
    for pattern in _DATE_FORMATS:
        try:
            return datetime.strptime(text, pattern)
        except ValueError:
            continue
    raise FieldError("DATE_INVALID", f"日期非法: {text}")


def normalize_currency(value) -> str:
    text = _clean(value).upper()
    if not text:
        raise FieldError("CURRENCY_EMPTY", "币种为空")
    if not re.match(r"^[A-Z]{3}$", text):
        raise FieldError("CURRENCY_INVALID", f"币种非法: {text}")
    return text


def normalize_text(value, *, max_length: int | None = None) -> str:
    text = _WS_RE.sub(" ", _clean(value))
    if not text:
        raise FieldError("TEXT_EMPTY", "文本为空")
    if max_length is not None and len(text) > max_length:
        raise FieldError("TEXT_TOO_LONG", f"文本超过 {max_length} 字符")
    return text


#: 字段名 -> 标准化函数（供映射规则 ``transform: normalize`` 使用）
NORMALIZERS = {
    "uscc": normalize_uscc,
    "ent_name": normalize_name,
    "legal_rep": normalize_legal_rep,
    "address": normalize_address,
    "industry_code": normalize_industry_code,
    "amount": normalize_decimal,
    "qty": normalize_decimal,
    "tax_refund_amount": normalize_decimal,
    "forex_receipt_amount": normalize_decimal,
    "currency": normalize_currency,
    "valid_from": normalize_date,
    "valid_to": normalize_date,
    "occurred_at": normalize_date,
    "counterparty_uscc": normalize_uscc,
}


def normalize_field(field_name: str, value):
    """按字段名选择标准化函数；无专用函数时按通用文本处理。"""

    func = NORMALIZERS.get(field_name)
    if func is not None:
        return func(value)
    return normalize_text(value)