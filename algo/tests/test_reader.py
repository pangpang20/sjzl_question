"""读取契约：行号可定位、格式错误显式报错。"""

from __future__ import annotations

import pytest

from app.a_ingest.reader import ReaderError, SourceReader, detect_format


def test_csv_rows_keep_physical_line_and_data_row_numbers():
    content = "a,b\n1,2\n,\n3,4\n"
    reader = SourceReader(content=content, fmt="csv")

    rows = list(reader.rows())

    assert reader.header() == ["a", "b"]
    assert [(row.row_no, row.line_no) for row in rows] == [(1, 2), (2, 4)]
    assert rows[1].values == {"a": "3", "b": "4"}


def test_csv_column_count_mismatch_reports_line_number():
    reader = SourceReader(content="a,b\n1,2,3\n", fmt="csv")

    with pytest.raises(ReaderError) as exc:
        list(reader.rows())

    assert exc.value.line_no == 2
    assert "列数" in exc.value.message


def test_csv_duplicate_header_is_rejected():
    reader = SourceReader(content="a,a\n1,2\n", fmt="csv")

    with pytest.raises(ReaderError) as exc:
        list(reader.rows())

    assert "重复" in exc.value.message


def test_jsonl_reports_physical_line_for_broken_json():
    reader = SourceReader(content='{"a":1}\n{"a":\n', fmt="jsonl")

    with pytest.raises(ReaderError) as exc:
        list(reader.rows())

    assert exc.value.line_no == 2


def test_json_array_and_records_wrapper_are_supported():
    assert [row.values for row in SourceReader(content='[{"a":"1"}]', fmt="json").rows()] == [{"a": "1"}]
    assert [row.values for row in SourceReader(content='{"records":[{"a":"2"}]}', fmt="json").rows()] == [{"a": "2"}]


def test_detect_format_and_reject_unknown():
    assert detect_format("x.csv") == "csv"
    assert detect_format("x.jsonl") == "jsonl"
    assert detect_format("x.json") == "json"
    with pytest.raises(ReaderError):
        detect_format("x.parquet")


def test_reader_requires_exactly_one_input_source():
    with pytest.raises(ReaderError):
        SourceReader()
    with pytest.raises(ReaderError):
        SourceReader(content="a\n", path="x.csv")