"""质量检查接口契约：/api/v1/quality/check 返回六维度。"""

from __future__ import annotations


def test_quality_check_endpoint_returns_six_dimensions(client):
    response = client.post(
        "/api/v1/quality/check",
        json={"records": [{"source_sys": "customs_declaration", "source_record_key": "C1"}]},
    )

    assert response.status_code == 200
    report = response.json()["report"]
    assert [item["name"] for item in report["dimensions"]] == [
        "completeness",
        "validity",
        "accuracy",
        "uniqueness",
        "consistency",
        "timeliness",
    ]
