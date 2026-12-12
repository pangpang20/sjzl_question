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


def test_ingest_run_response_keeps_full_failed_line_list(client):
    """响应序列化不得截断全量失败行号（重试依赖它越过 errors 样本上限）。"""

    header = CUSTOMS_CSV.splitlines()[0]
    rows = [
        f"CUSX{i},12345,甲公司,8471300000,10,100,USD,2024-03-0{i},CSLU123456{i},V.1,C39"
        for i in range(1, 4)
    ]
    content = header + "\n" + "\n".join(rows) + "\n"

    response = client.post(
        "/api/v1/ingest/run",
        json={"source_sys": "customs_declaration", "content": content, "max_error_samples": 1},
    )

    result = response.json()["result"]
    assert result["rejected_rows"] == 3
    assert len(result["errors"]) == 1
    assert result["failed_line_nos"] == [2, 3, 4]


def test_ingest_retry_requires_line_numbers(client):
    response = client.post(
        "/api/v1/ingest/retry",
        json={"source_sys": "customs_declaration", "content": CUSTOMS_CSV, "line_nos": []},
    )

    assert response.status_code == 422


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


def test_ingest_run_accepts_offset_watermark_with_naive_since(client):
    header = CUSTOMS_CSV.splitlines()[0]
    row = (
        "CUS2024101,91310000MA1K35Q123,深圳市远航进出口有限公司,8471300000,100,125000.50,USD,"
        "2024-03-05T08:00:00+08:00,CSLU1234567,V.2403,C39"
    )
    incremental = client.post(
        "/api/v1/ingest/run",
        json={
            "source_sys": "customs_declaration",
            "content": header + "\n" + row + "\n",
            "mode": "incremental",
            "since": "2024-03-01",
        },
    )
    assert incremental.status_code == 200
    assert incremental.json()["result"]["watermark_out"] == "2024-03-05T00:00:00"

    mixed = client.post(
        "/api/v1/ingest/run",
        json={
            "source_sys": "customs_declaration",
            "content": header
            + "\n"
            + "CUS2024102,91310000MA1K35Q123,深圳市远航进出口有限公司,8471300000,100,125000.50,USD,"
            + "2024-03-01,CSLU1234567,V.2403,C39\n"
            + row
            + "\n",
        },
    )
    assert mixed.status_code == 200
    assert mixed.json()["result"]["accepted_rows"] == 2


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
    assert [item["name"] for item in report["dimensions"]] == [
        "completeness",
        "validity",
        "accuracy",
        "uniqueness",
        "consistency",
        "timeliness",
    ]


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