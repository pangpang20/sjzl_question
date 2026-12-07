"""多源数据读取：CSV / JSONL / JSON 数组，带物理行号与数据行号。

行号语义：
- ``line_no``：源文件中的物理行号（1 起，CSV 含表头；用于在编辑器里直接跳转）；
- ``row_no``：数据行序号（1 起，不含表头；用于给人看的「第 N 行错误」）。
"""

from __future__ import annotations

import csv
import io
import json
import os
from dataclasses import dataclass
from typing import Iterator


class ReaderError(ValueError):
    """读取失败（编码/格式/表头问题），定位到物理行号。"""

    def __init__(self, message: str, line_no: int = 0):
        self.message = message
        self.line_no = line_no
        super().__init__(message)


@dataclass(frozen=True)
class SourceRow:
    row_no: int
    line_no: int
    values: dict


SUPPORTED_FORMATS = ("csv", "jsonl", "json")


def detect_format(path: str) -> str:
    lower = path.lower()
    if lower.endswith((".csv", ".tsv", ".txt")):
        return "csv"
    if lower.endswith(".jsonl") or lower.endswith(".ndjson"):
        return "jsonl"
    if lower.endswith(".json"):
        return "json"
    raise ReaderError(f"无法识别的文件格式: {path}（支持 CSV/JSONL/JSON）")


class SourceReader:
    """按统一方式产出 ``SourceRow``，屏蔽三种文件格式差异。"""

    def __init__(
        self,
        *,
        path: str | None = None,
        content: str | None = None,
        fmt: str | None = None,
        encoding: str = "utf-8-sig",
        delimiter: str | None = None,
    ):
        if path is None and content is None:
            raise ReaderError("必须提供 path 或 content")
        if path is not None and content is not None:
            raise ReaderError("path 与 content 不能同时提供")
        self.path = path
        self.content = content
        self.encoding = encoding
        self.fmt = fmt or (detect_format(path) if path else "csv")
        if self.fmt not in SUPPORTED_FORMATS:
            raise ReaderError(f"不支持的格式: {self.fmt}")
        self.delimiter = delimiter

    # ------------------------------------------------------------------ #
    def header(self) -> list[str]:
        if self.fmt != "csv":
            return []
        with self._open_text() as handle:
            reader = csv.reader(handle, delimiter=self._delimiter())
            try:
                return [name.strip() for name in next(reader)]
            except StopIteration:
                return []

    def rows(self) -> Iterator[SourceRow]:
        if self.fmt == "csv":
            yield from self._csv_rows()
        elif self.fmt == "jsonl":
            yield from self._jsonl_rows()
        else:
            yield from self._json_rows()

    # ------------------------------------------------------------------ #
    def _delimiter(self) -> str:
        if self.delimiter:
            return self.delimiter
        if self.path and self.path.lower().endswith(".tsv"):
            return "\t"
        return ","

    def _open_text(self):
        if self.content is not None:
            return io.StringIO(self.content)
        return open(self.path, encoding=self.encoding, newline="")

    def _csv_rows(self) -> Iterator[SourceRow]:
        with self._open_text() as handle:
            reader = csv.reader(handle, delimiter=self._delimiter())
            try:
                header = [name.strip() for name in next(reader)]
            except StopIteration:
                return
            if not header or all(not name for name in header):
                raise ReaderError("CSV 表头为空，无法定位列", line_no=1)
            seen: set[str] = set()
            for index, name in enumerate(header, start=1):
                if not name:
                    raise ReaderError(f"CSV 第 {index} 列表头为空", line_no=1)
                if name in seen:
                    raise ReaderError(f"CSV 表头列名重复: {name}", line_no=1)
                seen.add(name)
            row_no = 0
            while True:
                try:
                    values = next(reader)
                except StopIteration:
                    break
                except csv.Error as exc:
                    raise ReaderError(f"CSV 解析失败: {exc}", line_no=reader.line_num) from exc
                line_no = reader.line_num
                if not values or all(cell.strip() == "" for cell in values):
                    continue  # 跳过空行，不占数据行号
                row_no += 1
                if len(values) != len(header):
                    raise ReaderError(
                        f"第 {line_no} 行列数 {len(values)} 与表头列数 {len(header)} 不一致",
                        line_no=line_no,
                    )
                yield SourceRow(row_no=row_no, line_no=line_no, values=dict(zip(header, values)))

    def _jsonl_rows(self) -> Iterator[SourceRow]:
        with self._open_text() as handle:
            row_no = 0
            for line_no, line in enumerate(handle, start=1):
                if line.strip() == "":
                    continue
                try:
                    payload = json.loads(line)
                except json.JSONDecodeError as exc:
                    raise ReaderError(f"第 {line_no} 行 JSON 解析失败: {exc.msg}", line_no=line_no) from exc
                row_no += 1
                yield SourceRow(row_no=row_no, line_no=line_no, values=self._require_object(payload, line_no))

    def _json_rows(self) -> Iterator[SourceRow]:
        with self._open_text() as handle:
            try:
                payload = json.load(handle)
            except json.JSONDecodeError as exc:
                raise ReaderError(f"JSON 解析失败: {exc.msg}", line_no=exc.lineno) from exc
        if isinstance(payload, dict) and "records" in payload:
            payload = payload["records"]
        if not isinstance(payload, list):
            raise ReaderError("JSON 顶层必须是对象数组")
        for row_no, item in enumerate(payload, start=1):
            yield SourceRow(row_no=row_no, line_no=row_no, values=self._require_object(item, row_no))

    # ------------------------------------------------------------------ #
    @staticmethod
    def _require_object(payload, line_no: int) -> dict:
        if not isinstance(payload, dict):
            raise ReaderError(f"第 {line_no} 行不是 JSON 对象", line_no=line_no)
        return {str(key): value for key, value in payload.items()}

    def describe(self) -> dict:
        name = self.path or "<inline>"
        size = os.path.getsize(self.path) if self.path and os.path.exists(self.path) else None
        return {"name": name, "format": self.fmt, "encoding": self.encoding, "size_bytes": size}