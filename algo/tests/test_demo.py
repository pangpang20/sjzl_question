"""演示级算法接口（价格分位数 / 三流比对 / 候选对）的确定性契约。"""

from __future__ import annotations


def test_price_quantile_is_deterministic(client):
    payload = {
        "hs_code": "8471300000",
        "prices": ["7000", "7200", "7300", "7500", "12800"],
    }

    first = client.post("/api/v1/demo/price-quantile", json=payload).json()
    second = client.post("/api/v1/demo/price-quantile", json=payload).json()

    assert first == second
    assert first["count"] == 5
    assert first["p50"] == 7300.0
    assert first["benchmark"] == 12800.0
    assert "演示" in first["note"]


def test_three_flow_flags_severe_deviation(client):
    response = client.post(
        "/api/v1/demo/three-flow",
        json={"customs_value": "2560000", "forex_value": "980000", "refund_value": "402000"},
    )

    result = response.json()
    assert result["deviation_pct"] == 61.7
    assert result["conclusion"].startswith("背离")
    assert result["forex_gap"] == 1580000.0


def test_three_flow_matched_when_values_close(client):
    result = client.post(
        "/api/v1/demo/three-flow",
        json={"customs_value": "100000", "forex_value": "98000", "refund_value": "13000"},
    ).json()

    assert result["conclusion"] == "匹配"
    assert result["deviation_pct"] == 2.0


def test_candidate_pairs_dice_similarity_and_order(client):
    response = client.post(
        "/api/v1/demo/candidate-pairs",
        json={
            "left": ["宁波海升进出口有限公司", "上海远洋供应链有限公司"],
            "right": ["宁波海升进出口有限公司", "深圳金鹏报关服务有限公司"],
        },
    )

    result = response.json()
    assert result["count"] >= 1
    best = result["pairs"][0]
    assert best["left_index"] == 0
    assert best["right_index"] == 0
    assert best["similarity"] == 1.0
    similarities = [item["similarity"] for item in result["pairs"]]
    assert similarities == sorted(similarities, reverse=True)