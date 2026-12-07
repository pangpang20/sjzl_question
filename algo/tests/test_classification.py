"""分类分级契约：规则可配置、决策可审计、明文通道可拦截。"""

from __future__ import annotations

import pytest

from app.a_governance.classification import (
    ClassificationAudit,
    ClassificationConfigError,
    ClassificationRuleset,
    Classifier,
    UnauthorizedFieldError,
)
from tests.conftest import CONFIG_DIR


@pytest.fixture
def ruleset() -> ClassificationRuleset:
    return ClassificationRuleset.load(str(CONFIG_DIR / "classification_rules.json"))


@pytest.fixture
def classifier(ruleset) -> Classifier:
    return Classifier(ruleset)


def test_ruleset_is_versioned_and_signed(ruleset):
    assert ruleset.version == "1.0.0"
    assert ruleset.signature() == ruleset.signature()
    assert ruleset.validate() == []
    assert len(ruleset.rules) >= 8


def test_customs_detail_is_classified_as_sensitive(classifier):
    decision = classifier.classify("amount", "customs_declaration")

    assert decision.level == "L3"
    assert decision.label == "敏感"
    assert decision.action == "mask"
    assert decision.rule_id == "R-CUS-DETAIL"
    assert decision.ruleset_signature


def test_same_field_in_other_source_uses_generic_rule(classifier):
    decision = classifier.classify("amount", "business_registration")

    assert decision.rule_id == "R-BIZ-AMOUNT"


def test_tax_refund_is_important_level_and_hashed(classifier):
    decision = classifier.classify("tax_refund_amount", "tax_declaration")

    assert decision.level in ("L4",)
    assert decision.action == "hash"


def test_unknown_field_falls_back_to_default_rule(classifier):
    decision = classifier.classify("mystery_field", "customs_declaration")

    assert decision.rule_id == "R-DEFAULT"
    assert decision.level == "L2"


def test_wildcard_and_regex_field_patterns_are_supported():
    ruleset = ClassificationRuleset.from_dict(
        {
            "ruleset_version": "t",
            "default_level": "L2",
            "rules": [
                {"id": "R-WILD", "fields": ["uscc*"], "level": "L4", "action": "tokenize"},
                {"id": "R-RE", "fields": [r"re:^legal_.*$"], "level": "L3", "action": "tokenize"},
            ],
        }
    )
    classifier = Classifier(ruleset)

    assert classifier.classify("uscc_extra").rule_id == "R-WILD"
    assert classifier.classify("legal_rep").rule_id == "R-RE"
    assert classifier.classify("other").rule_id == "R-DEFAULT"


def test_source_scoped_rule_does_not_leak_to_other_sources(classifier):
    customs = classifier.classify("container_no", "customs_declaration")
    business = classifier.classify("container_no", "business_registration")

    assert customs.rule_id == "R-CUS-DETAIL"
    assert business.rule_id == "R-DEFAULT"


def test_classify_record_covers_all_business_fields(classifier):
    record = {"source_sys": "customs_declaration", "uscc": "x", "amount": 1, "_source_row_no": 1}

    decisions = classifier.classify_record(record)

    assert set(decisions) == {"source_sys", "uscc", "amount"}


@pytest.mark.parametrize(
    "payload,expected",
    [
        ({"rules": [{"id": "A", "level": "L9"}]}, "level 非法"),
        ({"rules": [{"id": "A", "level": "L3", "action": "encrypt"}]}, "action 非法"),
        ({"rules": [{"id": "A", "level": "L3"}, {"id": "A", "level": "L3"}]}, "id 重复"),
        ({"rules": [{"level": "L3"}]}, "缺少 id"),
        ({"default_level": "LX", "rules": []}, "default_level 非法"),
    ],
)
def test_invalid_ruleset_is_rejected(payload, expected):
    with pytest.raises(ClassificationConfigError) as exc:
        ClassificationRuleset.from_dict(payload)
    assert expected in str(exc.value)


def test_empty_ruleset_is_rejected():
    ruleset = ClassificationRuleset.from_dict({"rules": []})

    with pytest.raises(ClassificationConfigError):
        Classifier(ruleset)


def test_plaintext_channel_only_allows_low_levels(classifier):
    assert classifier.allowed_in_plaintext("hs_code", "customs_declaration") is True
    assert classifier.allowed_in_plaintext("uscc", "customs_declaration") is False


def test_plaintext_safety_assertion_lists_offending_fields(classifier):
    with pytest.raises(UnauthorizedFieldError) as exc:
        classifier.assert_plaintext_safe(["hs_code", "uscc", "legal_rep"], "customs_declaration")

    assert set(exc.value.fields) == {"uscc", "legal_rep"}


def test_audit_trail_is_serializable_with_ruleset_signature(classifier):
    decisions = [classifier.classify(name, "customs_declaration") for name in ("uscc", "amount", "hs_code")]

    audit = ClassificationAudit.build(classifier, decisions).as_dict()

    assert audit["ruleset_version"] == ruleset_version_of(classifier)
    assert len(audit["decisions"]) == 3
    assert {item["field"] for item in audit["decisions"]} == {"uscc", "amount", "hs_code"}
    assert audit["ruleset_signature"]


def ruleset_version_of(classifier: Classifier) -> str:
    return classifier.ruleset.version