"""PR #3 复审 Required 回归测试：重试幂等 / raw_digest 校验 / 键版本不回退。

覆盖：
- 同一失败行重复重试（或成功后再重试）不得重复输出已导入记录（Required 1）；
- 源文件在两次尝试之间变更时，按行重试必须先校验 ``raw_digest``，不得导入无关行（Required 1）；
- 重试较旧版本的失败行不得用旧版本覆盖已存储的较新键版本（Required 2）；
- 并发 flush 不得回退水印，状态文件必须始终是合法 JSON。
"""

from __future__ import annotations

import json
import threading
from datetime import datetime

from app.a_ingest.ingestion import IngestRequest, IngestService, IngestStateStore
from app.a_ingest.mapping import MappingRegistry
from tests.conftest import CONFIG_DIR, CUSTOMS_CSV

HEADER = (
    "报关单号,境内收发货人代码,境内收发货人名称,商品编号,数量,成交总价,币制,申报日期,集装箱号,航次,行业代码\n"
)

#: 端到端键版本回归用例固定数据：同一自然键 CUSX0001 的较新合法行与较旧待重试行
_NEWER_ROW = "CUSX0001,91310000MA1K35Q123,甲公司,8471300000,1,1.0,USD,2024-03-05,CSLU0000001,V.1,C39\n"
_OLDER_FIXED_ROW = "CUSX0001,91440300MA5FT3XK2B,甲公司,8471300000,1,1.0,USD,2024-03-01,CSLU0000001,V.1,C39\n"


def _service(tmp_path, **kwargs) -> IngestService:
    registry = MappingRegistry(str(CONFIG_DIR))
    return IngestService(
        registry, state_store=IngestStateStore(str(tmp_path / "state.json")), **kwargs
    )


def test_repeated_retry_does_not_emit_duplicate_records(tmp_path):
    """第一次重试已接受的行，重复重试必须按幂等跳过，不得再次输出记录。"""

    service = _service(tmp_path)
    first = service.run(IngestRequest(source_sys="customs_declaration", content=CUSTOMS_CSV))
    assert [err["line_no"] for err in first.errors] == [3]

    fixed = CUSTOMS_CSV.replace("CUS2024002,12345", "CUS2024002,91310000MA1K35Q123")
    retry_request = IngestRequest(source_sys="customs_declaration", content=fixed)
    accepted_once = service.retry_lines(retry_request, [3])
    assert accepted_once.accepted_rows == 1
    assert len(accepted_once.records) == 1

    # 同一条失败行再重试一次：行已成功导入，必须跳过而不是重复输出
    accepted_again = service.retry_lines(retry_request, [3])
    assert accepted_again.accepted_rows == 0
    assert accepted_again.records == []
    assert accepted_again.skipped_unchanged_rows == 1
    assert accepted_again.watermark_out is None


def test_retry_rejects_row_whose_content_changed(tmp_path):
    """源文件变更后，同一物理行已不是原始失败行 → 按 raw_digest 拒绝，不导入无关记录。"""

    service = _service(tmp_path)
    first = service.run(IngestRequest(source_sys="customs_declaration", content=CUSTOMS_CSV))
    original_digest = first.failed_line_digests["3"]

    # 对照组：源行未变更（摘要匹配）时照常按原错误拒绝，说明摘要在校验而非一律拒绝
    unchanged = service.retry_lines(
        IngestRequest(source_sys="customs_declaration", content=CUSTOMS_CSV),
        [3],
        expected_digests={"3": original_digest},
    )
    assert unchanged.rejected_rows == 1
    assert unchanged.errors[0]["errors"][0]["code"] == "USCC_INVALID"

    # 第 3 行替换为「合法但完全不同」的记录（不同报关单号、不同日期）
    changed = (
        HEADER
        + "CUS2024001,91310000MA1K35Q123,深圳市远航进出口有限公司,8471300000,100,125000.50,USD,2024-03-01,CSLU1234567,V.2403,C39\n"
        + "CUS9999999,91310000MA1K35Q123,深圳市远航进出口有限公司,8471300000,1,1.0,USD,2024-03-09,CSLU1234567,V.2403,C39\n"
        + "CUS2024003,91440300MA5FT3XK2B,东莞市宏图贸易有限公司,8528720000,20,88000,cny,2024-03-03,CSLU1234569,V.2404,C39\n"
    )

    retried = service.retry_lines(
        IngestRequest(source_sys="customs_declaration", content=changed),
        [3],
        expected_digests={3: original_digest},
    )

    assert retried.accepted_rows == 0
    assert retried.records == []
    assert retried.rejected_rows == 1
    assert retried.errors[0]["errors"][0]["code"] == "RETRY_SOURCE_CHANGED"
    # 变更后的行不得把新自然键写入增量状态，否则后续导入会把它当已处理
    keys = service.state_store.state("customs_declaration")["keys"]
    assert not any("CUS9999999" in key for key in keys)


def test_retry_older_version_does_not_overwrite_newer_key(tmp_path):
    """同一自然键已有较新版本时，重试较旧版本的失败行只能跳过，不得覆盖较新键。"""

    service = _service(tmp_path)
    key = "customs_declaration|CUSX0001"
    service.state_store.flush(
        "customs_declaration", watermark=None, keys={key: "2024-03-05T00:00:00"}
    )

    csv = (
        HEADER
        + "CUSX0001,91310000MA1K35Q123,甲公司,8471300000,1,1.0,USD,2024-03-01,CSLU0000001,V.1,C39\n"
    )
    retried = service.retry_lines(
        IngestRequest(source_sys="customs_declaration", content=csv), [2]
    )

    # 较旧版本的重试行不得覆盖已存储的较新版本，也不得重复输出
    assert retried.accepted_rows == 0
    assert retried.records == []
    assert retried.skipped_stale_version_rows == 1
    assert service.state_store.state("customs_declaration")["keys"][key] == "2024-03-05T00:00:00"


def test_retry_older_row_then_incremental_does_not_reimport_newer(tmp_path):
    """端到端复现复审 Required：较新记录已导入后重试较旧失败行，后续增量不得重放较新记录。

    复审实测路径：增量 accepted 较新版本 -> 重试较旧失败行 -> 再次增量
    期望 accepted=0 / skipped_unchanged=1，且状态里的键版本保持较新值。
    """

    service = _service(tmp_path)
    newer = service.run(
        IngestRequest(
            source_sys="customs_declaration", mode="incremental", content=HEADER + _NEWER_ROW
        )
    )
    assert newer.accepted_rows == 1
    key = "customs_declaration|CUSX0001"
    assert service.state_store.state("customs_declaration")["keys"][key] == "2024-03-05T00:00:00"

    # 同自然键、较旧日期（2024-03-01）的失败行，修正为合法值后按行重试
    older = service.retry_lines(
        IngestRequest(
            source_sys="customs_declaration",
            mode="incremental",
            content=HEADER + _OLDER_FIXED_ROW,
        ),
        [2],
    )
    assert older.accepted_rows == 0
    assert older.records == []
    assert older.skipped_stale_version_rows == 1
    assert service.state_store.state("customs_declaration")["keys"][key] == "2024-03-05T00:00:00"

    # 再次增量导入较新记录：必须命中已知键版本被跳过，不得重复导入
    again = service.run(
        IngestRequest(
            source_sys="customs_declaration", mode="incremental", content=HEADER + _NEWER_ROW
        )
    )
    assert again.accepted_rows == 0
    assert again.records == []
    assert again.skipped_unchanged_rows == 1


def test_within_run_key_versions_keep_newest(tmp_path):
    """同一次运行内同一自然键出现多个版本时，状态只保留最新版本。"""

    service = _service(tmp_path)
    csv = (
        HEADER
        + "CUSX0001,91310000MA1K35Q123,甲公司,8471300000,1,1.0,USD,2024-03-05,CSLU0000001,V.1,C39\n"
        + "CUSX0001,91310000MA1K35Q123,甲公司,8471300000,1,1.0,USD,2024-03-04,CSLU0000001,V.1,C39\n"
    )
    result = service.run(IngestRequest(source_sys="customs_declaration", content=csv))
    assert result.accepted_rows == 2

    state = service.state_store.state("customs_declaration")
    assert state["keys"]["customs_declaration|CUSX0001"] == "2024-03-05T00:00:00"


def test_flush_merges_key_versions_keeping_newest(tmp_path):
    store = IngestStateStore(str(tmp_path / "state.json"))
    store.flush("customs_declaration", watermark=None, keys={"k": "2024-03-05T00:00:00"})
    store.flush("customs_declaration", watermark=None, keys={"k": "2024-03-01T00:00:00"})

    assert store.state("customs_declaration")["keys"]["k"] == "2024-03-05T00:00:00"

    # 更新的版本必须能推进
    store.flush("customs_declaration", watermark=None, keys={"k": "2024-03-09T00:00:00"})
    assert store.state("customs_declaration")["keys"]["k"] == "2024-03-09T00:00:00"


def test_concurrent_flush_preserves_highest_watermark_and_valid_json(tmp_path):
    path = tmp_path / "state.json"
    store = IngestStateStore(str(path))

    watermarks = [datetime(2024, 3, day) for day in (5, 1, 9, 3, 7)]
    threads = [
        threading.Thread(target=lambda w=w: store.flush("customs_declaration", watermark=w, keys={}))
        for w in watermarks
    ]
    for thread in threads:
        thread.start()
    for thread in threads:
        thread.join()

    assert store.watermark("customs_declaration") == max(watermarks)
    assert json.loads(path.read_text(encoding="utf-8"))["customs_declaration"]["watermark"] == (
        max(watermarks).isoformat()
    )


def test_overlapping_retries_accept_row_once(tmp_path):
    """并发（重叠）重试同一失败行：串行化后仅一次接受，其余按已导入跳过。"""

    service = _service(tmp_path)
    service.run(IngestRequest(source_sys="customs_declaration", content=CUSTOMS_CSV))
    fixed = CUSTOMS_CSV.replace("CUS2024002,12345", "CUS2024002,91310000MA1K35Q123")

    results: list = []
    gate = threading.Barrier(2)

    def worker():
        gate.wait()
        results.append(
            service.retry_lines(
                IngestRequest(source_sys="customs_declaration", content=fixed), [3]
            )
        )

    workers = [threading.Thread(target=worker) for _ in range(2)]
    for thread in workers:
        thread.start()
    for thread in workers:
        thread.join()

    assert sum(result.accepted_rows for result in results) == 1
    assert sum(len(result.records) for result in results) == 1