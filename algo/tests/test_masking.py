"""脱敏契约：mask/hash/tokenize/drop，分级驱动且安全默认。"""

from __future__ import annotations

import pytest
from dataclasses import replace

from app.a_governance.classification import ClassificationRuleset, Classifier
from app.a_governance.masking import (
    Desensitizer,
    MaskingError,
    UnauthorizedFieldError,
    assert_pprl_input,
    build_plaintext_projection,
    is_over_plaintext_level,
)
from tests.conftest import CONFIG_DIR


@pytest.fixture
def classifier() -> Classifier:
    return Classifier(ClassificationRuleset.load(str(CONFIG_DIR / "classification_rules.json")))


@pytest.fixture
def desensitizer() -> Desensitizer:
    return Desensitizer("unit-test-salt")


def test_mask_keeps_head_and_tail(desensitizer):
    assert desensitizer.mask("深圳市远航进出口有限公司") == "深圳********公司"
    assert desensitizer.mask("ab") == "**"
    assert desensitizer.mask(None) == ""


def test_tokenize_is_stable_and_opaque(desensitizer):
    first = desensitizer.tokenize("91310000MA1K35Q123")

    assert first.startswith("tk_")
    assert first == desensitizer.tokenize("91310000MA1K35Q123")
    assert first != desensitizer.tokenize("91440300MA5FT3XK2B")
    assert "91310000" not in first


def test_token_depends_on_salt():
    a = Desensitizer("salt-a").tokenize("91310000MA1K35Q123")
    b = Desensitizer("salt-b").tokenize("91310000MA1K35Q123")

    assert a != b


def test_hash_is_full_length_hex(desensitizer):
    digest = desensitizer.hmac_hex("123.45")

    assert len(digest) == 64
    assert all(char in "0123456789abcdef" for char in digest)


def test_apply_uses_rule_action_per_field(classifier, desensitizer):
    record = {
        "uscc": "91310000MA1K35Q123",
        "ent_name": "深圳市远航进出口有限公司",
        "amount": "125000.500000",
        "hs_code": "8471300000",
        "source_sys": "customs_declaration",
    }
    decisions = classifier.classify_record(record)

    masked, applied = desensitizer.apply(record, decisions)

    assert masked["uscc"].startswith("tk_")
    assert masked["ent_name"] == record["ent_name"]  # L2 keep
    assert masked["hs_code"] == "8471300000"  # L1 keep
    assert masked["amount"] != record["amount"]
    actions = {item.field: item.applied_action for item in applied}
    assert actions["uscc"] == "tokenize"
    assert actions["amount"] == "mask"


def test_drop_action_removes_value(classifier):
    desensitizer = Desensitizer("salt")
    record = {"uscc": "91310000MA1K35Q123", "source_sys": "customs_declaration"}
    decisions = classifier.classify_record(record)
    decisions["uscc"] = replace(decisions["uscc"], action="drop")

    masked, _ = desensitizer.apply(record, decisions)

    assert masked["uscc"] is None


def test_keep_on_sensitive_field_is_forced_to_mask(classifier):
    desensitizer = Desensitizer("salt", plaintext_max_level="L2")
    record = {"uscc": "91310000MA1K35Q123", "source_sys": "customs_declaration"}
    decisions = classifier.classify_record(record)
    decisions["uscc"] = replace(decisions["uscc"], action="keep")

    masked, applied = desensitizer.apply(record, decisions)

    assert masked["uscc"] != record["uscc"]
    assert applied[0].forced is True


def test_apply_refuses_unknown_field_without_decision(desensitizer):
    with pytest.raises(MaskingError):
        desensitizer.apply({"ghost": "value"}, {})


def test_internal_fields_are_passed_through(classifier, desensitizer):
    record = {"uscc": "91310000MA1K35Q123", "_source_row_no": 3, "source_sys": "customs_declaration"}
    decisions = classifier.classify_record(record)

    masked, _ = desensitizer.apply(record, decisions)

    assert masked["_source_row_no"] == 3


def test_plaintext_projection_blocks_unauthorized_fields(classifier):
    record = {"hs_code": "8471300000", "uscc": "91310000MA1K35Q123"}

    with pytest.raises(UnauthorizedFieldError) as exc:
        build_plaintext_projection(record, classifier, source_sys="customs_declaration")

    assert exc.value.fields == ("uscc",)


def test_plaintext_projection_allows_explicitly_authorized_fields(classifier):
    record = {"hs_code": "8471300000", "uscc": "91310000MA1K35Q123"}

    projection = build_plaintext_projection(
        record, classifier, source_sys="customs_declaration", authorized_fields=("uscc",)
    )

    assert projection == {"hs_code": "8471300000", "uscc": "91310000MA1K35Q123"}


def test_pprl_input_assertion_rejects_sensitive_payload(classifier):
    with pytest.raises(UnauthorizedFieldError):
        assert_pprl_input({"ent_name": "甲公司", "uscc": "91310000MA1K35Q123"}, classifier, "customs_declaration")

    assert_pprl_input({"ent_name": "甲公司", "hs_code": "8471300000"}, classifier, "customs_declaration")


def test_empty_salt_is_rejected():
    with pytest.raises(MaskingError):
        Desensitizer("")

def test_over_plaintext_level_is_single_judgement_entry():
    """超等级判定由 masking 统一暴露，pipeline 不再重复实现同一规则。"""

    assert is_over_plaintext_level("L3", "L2") is True
    assert is_over_plaintext_level("L2", "L2") is False
