"""REST 接口契约（平台层据此编排模块 A）。"""

from __future__ import annotations

from tests.conftest import CUSTOMS_CSV


def test_meta_fields_exposes_canonical_contract(client):
    payload = client.get("/api/v1/meta/fields").json()

    names = {field["name"] for field in payload["fields"]}
    assert {"source_sys", "uscc", "ent_name", "amount", "hs_code", "tax_refund_amount"} <= names
    assert payload["internal_prefix"] == "_"


def test_ingest_run_returns_located_errors(client):
    response = client.post(
        "/api/v1/ingest/run",
        json={"source_sys": "customs_declaration", "content": CUSTOMS_CSV},
    )

    assert response.status_code == 200
    result = response.json()["result"]
    assert result["accepted_rows"] == 2
    assert result["rejected_rows"] == 1
    assert result["errors"][0]["line_no"] == 3
    assert result["records"][0]["uscc"] == "91310000MA1K35Q123"


def test_ingest_run_reports_unconfigured_source_without_crashing(client):
    response = client.post(
        "/api/v1/ingest/run",
        json={"source_sys": "logistics", "content": "a\n1\n"},
    )

    assert response.status_code == 200
    result = response.json()["result"]
    assert result["blocked"] is True
    assert "logistics" in result["block_reason"]


def test_ingest_retry_accepts_physical_line_numbers(client):
    response = client.post(
        "/api/v1/ingest/retry",
        json={"source_sys": "customs_declaration", "content": CUSTOMS_CSV, "line_nos": [3]},
    )

    assert response.status_code == 200
    result = response.json()["result"]
    assert result["total_rows"] == 1
    assert result["rejected_rows"] == 1


def test_ingest_retry_requires_line_numbers(client):
    response = client.post(
        "/api/v1/ingest/retry",
        json={"source_sys": "customs_declaration", "content": CUSTOMS_CSV, "line_nos": []},
    )

    assert response.status_code == 422


def test_ingest_retry_rejects_row_when_digest_mismatch(client):
    """重试请求可带原始失败行的 raw_digest；行内容已变更时必须拒绝而不是导入。"""

    original = client.post(
        "/api/v1/ingest/run",
        json={"source_sys": "customs_declaration", "content": CUSTOMS_CSV},
    ).json()["result"]
    digest = original["failed_line_digests"]["3"]

    changed = CUSTOMS_CSV.replace(
        "CUS2024002,12345", "CUS9999999,91310000MA1K35Q123"
    ).replace("2024-03-02", "2024-03-09")
    response = client.post(
        "/api/v1/ingest/retry",
        json={
            "source_sys": "customs_declaration",
            "content": changed,
            "line_nos": [3],
            "expected_digests": {"3": digest},
        },
    )

    assert response.status_code == 200
    result = response.json()["result"]
    assert result["accepted_rows"] == 0
    assert result["rejected_rows"] == 1
    assert result["errors"][0]["errors"][0]["code"] == "RETRY_SOURCE_CHANGED"


def test_standardize_endpoint_returns_report(client):
    response = client.post(
        "/api/v1/pipeline/standardize",
        json={"source_sys": "customs_declaration", "content": CUSTOMS_CSV},
    )

    assert response.status_code == 200
    report = response.json()["report"]
    assert report["blocked"] is False
    assert len(report["records"]) == 2
    assert report["release_records"][0]["uscc"].startswith("tk_")


def test_mapping_validation_endpoint_reports_problems(client):
    valid = client.post(
        "/api/v1/meta/mappings/validate",
        json={
            "mapping": {
                "source_sys": "customs_declaration",
                "version": "9",
                "natural_key": ["source_sys", "source_record_key"],
                "defaults": {"source_sys": "customs_declaration"},
                "rules": [{"target": "source_record_key", "sources": ["报关单号"], "required": True}],
            }
        },
    ).json()
    assert valid["valid"] is True
    assert valid["signature"]

    invalid = client.post(
        "/api/v1/meta/mappings/validate",
        json={"mapping": {"source_sys": "customs_declaration", "natural_key": [], "rules": []}},
    ).json()
    assert invalid["valid"] is False
    assert invalid["problems"]


def test_classify_ruleset_and_audit_endpoints(client):
    ruleset = client.get("/api/v1/classify/ruleset").json()
    audit = client.post("/api/v1/classify/audit").json()

    assert ruleset["ruleset_signature"] == audit["ruleset"]["ruleset_signature"]
    assert audit["decision_count"] >= 15
    assert audit["sample_decisions"]


def test_quality_check_endpoint(client):
    response = client.post(
        "/api/v1/quality/check",
        json={"records": [{"source_sys": "customs_declaration", "source_record_key": "C1"}]},
    )

    report = response.json()["report"]
    assert report["total_rows"] == 1
    assert isinstance(report["passed"], bool)


def test_plaintext_projection_endpoint_blocks_and_allows(client):
    blocked = client.post(
        "/api/v1/plaintext/projection",
        json={"source_sys": "customs_declaration", "record": {"uscc": "91310000MA1K35Q123"}},
    ).json()
    assert blocked["allowed"] is False
    assert blocked["blocked_fields"] == ["uscc"]

    allowed = client.post(
        "/api/v1/plaintext/projection",
        json={
            "source_sys": "customs_declaration",
            "record": {"uscc": "91310000MA1K35Q123"},
            "authorized_fields": ["uscc"],
        },
    ).json()
    assert allowed["allowed"] is True
    assert allowed["projection"]["uscc"]