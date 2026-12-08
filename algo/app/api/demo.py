"""演示级确定性算法接口（价格分位数 / 三流比对 / 候选对）。

真实算法（同态加密、PSI、GNN、ILP）属 P2，不在演示版范围内；
本模块只提供无随机、可复现的替身，供平台层联调与演示主线使用。
"""

from __future__ import annotations

from typing import Optional

from fastapi import APIRouter
from pydantic import BaseModel, Field

router = APIRouter(prefix="/api/v1/demo", tags=["demo"])


class PriceQuantileRequest(BaseModel):
    hs_code: str
    prices: list[float] = Field(default_factory=list)


class ThreeFlowRequest(BaseModel):
    customs_value: Optional[float] = None
    forex_value: Optional[float] = None
    refund_value: Optional[float] = None


class CandidatePairsRequest(BaseModel):
    left: list[str] = Field(default_factory=list)
    right: list[str] = Field(default_factory=list)


def _percentile(values: list[float], ratio: float) -> float:
    """最近秩分位数（无插值），保证演示输出可复现。"""

    if not values:
        return 0.0
    ordered = sorted(values)
    index = max(0, min(len(ordered) - 1, int(round(ratio * (len(ordered) - 1)))))
    return round(ordered[index], 2)


def _trigrams(text: str) -> set[str]:
    normalized = (text or "").strip()
    if len(normalized) < 3:
        return {normalized} if normalized else set()
    return {normalized[i : i + 3] for i in range(len(normalized) - 2)}


def _dice(left: str, right: str) -> float:
    a, b = _trigrams(left), _trigrams(right)
    if not a or not b:
        return 0.0
    return round(2 * len(a & b) / (len(a) + len(b)), 4)


@router.post("/price-quantile")
def price_quantile(payload: PriceQuantileRequest) -> dict:
    """同 HS 编码历史价格分位数；benchmark 取 P90 作为高偏离判定基准。"""

    values = [float(item) for item in payload.prices if item is not None]
    p50 = _percentile(values, 0.5)
    p90 = _percentile(values, 0.9)
    return {
        "hs_code": payload.hs_code,
        "count": len(values),
        "p50": p50,
        "p90": p90,
        "benchmark": p90,
        "note": "演示分位数（无插值），非生产统计口径",
    }


@router.post("/three-flow")
def three_flow(payload: ThreeFlowRequest) -> dict:
    """报关货值 vs 收汇 vs 退税：输出背离度与结论（演示口径）。"""

    customs = float(payload.customs_value or 0)
    forex = float(payload.forex_value or 0)
    refund = float(payload.refund_value or 0)
    base = customs if customs else 1.0
    deviation = round(abs(base - forex) / base * 100, 1)
    if deviation >= 30:
        conclusion = "背离（收汇严重不足）"
    elif deviation >= 10:
        conclusion = "部分背离"
    else:
        conclusion = "匹配"
    expected_refund = round(customs * 0.13, 2)
    return {
        "conclusion": conclusion,
        "deviation_pct": deviation,
        "forex_gap": round(base - forex, 2),
        "refund_gap": round(expected_refund - refund, 2),
        "note": "演示口径：以报关货值为基准、13% 退税率为参考",
    }


@router.post("/candidate-pairs")
def candidate_pairs(payload: CandidatePairsRequest) -> dict:
    """基于 q-gram（三元组）Dice 的候选对相似度（演示级文本基线）。"""

    pairs: list[dict] = []
    for left_index, left_name in enumerate(payload.left):
        for right_index, right_name in enumerate(payload.right):
            similarity = _dice(left_name, right_name)
            if similarity >= 0.25:
                pairs.append(
                    {
                        "left_index": left_index,
                        "right_index": right_index,
                        "similarity": similarity,
                    }
                )
    pairs.sort(key=lambda item: (-item["similarity"], item["left_index"], item["right_index"]))
    return {"count": len(pairs), "pairs": pairs, "note": "演示级 q-gram Dice，非生产对齐结论"}