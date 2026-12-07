"""标准化函数契约：USCC/名称/地址/金额/日期。"""

from __future__ import annotations

from datetime import datetime
from decimal import Decimal

import pytest

from app.a_ingest import normalize as n
from app.common.errors import FieldError


def test_uscc_normalizes_fullwidth_dashes_and_case():
    assert n.normalize_uscc(" 9131-0000-ma1k35q123 ") == "91310000MA1K35Q123"
    assert n.normalize_uscc("９１３１００００ＭＡ１Ｋ３５Ｑ１２３") == "91310000MA1K35Q123"


@pytest.mark.parametrize("bad", ["", "12345", "91310000MA1K35Q12"])
def test_uscc_rejects_illegal_values(bad):
    with pytest.raises(FieldError) as exc:
        n.normalize_uscc(bad)
    assert exc.value.code.startswith("USCC_")


def test_name_removes_spaces_and_normalizes_fullwidth_brackets():
    assert n.normalize_name(" 深圳市 远航（进出口）有限公司 ") == "深圳市远航(进出口)有限公司"
    assert n.name_prefix("  深圳市远航进出口有限公司", 2) == "深圳"


def test_name_uppercases_latin_names():
    assert n.normalize_name("acme trading co.") == "ACME TRADING CO."


def test_address_strips_punctuation_and_spaces():
    assert n.normalize_address("广东省 深圳市南山区（科技园）1号,C栋") == "广东省深圳市南山区科技园1号C栋"


def test_decimal_strips_currency_and_thousands_separator():
    assert n.normalize_decimal(" ¥1,234,567.89 ") == Decimal("1234567.890000")
    assert n.normalize_decimal(100) == Decimal("100.000000")


@pytest.mark.parametrize("bad", ["-1", "abc", ""])
def test_decimal_rejects_negative_and_garbage(bad):
    with pytest.raises(FieldError):
        n.normalize_decimal(bad)


@pytest.mark.parametrize(
    "raw,expected",
    [
        ("2024-03-01", datetime(2024, 3, 1)),
        ("2024/03/01", datetime(2024, 3, 1)),
        ("20240301", datetime(2024, 3, 1)),
        ("2024-03-01 08:30:00", datetime(2024, 3, 1, 8, 30)),
    ],
)
def test_date_accepts_common_government_formats(raw, expected):
    assert n.normalize_date(raw) == expected


def test_date_rejects_illegal_value():
    with pytest.raises(FieldError) as exc:
        n.normalize_date("2024年13月40日")
    assert exc.value.code == "DATE_INVALID"


def test_industry_code_and_currency_normalization():
    assert n.normalize_industry_code(" c.39 ") == "C39"
    assert n.normalize_currency(" usd ") == "USD"
    with pytest.raises(FieldError):
        n.normalize_currency("US")


def test_normalize_field_dispatches_by_field_name():
    assert n.normalize_field("uscc", "91310000ma1k35q123") == "91310000MA1K35Q123"
    assert n.normalize_field("amount", "1,000") == Decimal("1000.000000")