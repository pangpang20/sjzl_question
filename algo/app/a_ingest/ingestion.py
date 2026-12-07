"""导入编排：全量/增量、错误行定位、失败重试、断点水印。

``IngestService`` 是模块 A 唯一的写入入口，返回的 ``IngestResult`` 同时是
「可定位错误清单」「质量检查输入」和「重试凭据」，避免错误行被静默丢弃。
"""

from __future__ import annotations

import json
import os
import threading
import time
import uuid
from dataclasses import dataclass, field
from datetime import datetime, timezone

from ..common.errors import FieldError, RowError
from ..common.fields import FIELD_INDEX
from .mapping import MappingConfig, MappingRegistry
from .reader import ReaderError, SourceReader, SourceRow

FULL = "full"
INCREMENTAL = "incremental"
MODES = (FULL, INCREMENTAL)


class IngestError(ValueError):
    """导入请求非法。"""


@dataclass
class IngestRequest:
    """一次导入请求。"""

    source_sys: str
    mode: str = FULL
    #: 数据来源之一：文件路径或内联文本（便于本地验证与平台层任务下发）
    path: str | None = None
    content: str | None = None
    fmt: str | None = None
    encoding: str = "utf-8-sig"
    delimiter: str | None = None
    mapping_version: str | None = None
    #: 增量模式起始水印（含）；为空表示按状态库记录续跑
    since: datetime | None = None
    #: 严格模式：出现任何行错误即整批拒绝
    strict: bool = False
    max_error_samples: int | None = None

    def validate(self) -> None:
        if self.mode not in MODES:
            raise IngestError(f"mode 必须是 {MODES} 之一，实际 {self.mode}")
        if (self.path is None) == (self.content is None):
            raise IngestError("path 与 content 必须且只能提供一个")
        if self.strict and self.max_error_samples is not None:
            raise IngestError("strict 模式不接受 max_error_samples")


@dataclass
class IngestResult:
    """导入结果（可序列化，作为审计与重试凭据）。"""

    job_ref: str
    source_sys: str
    mode: str
    mapping_version: str
    mapping_signature: str
    total_rows: int = 0
    accepted_rows: int = 0
    rejected_rows: int = 0
    skipped_unchanged_rows: int = 0
    skipped_before_watermark_rows: int = 0
    skipped_not_retried_rows: int = 0
    records: list[dict] = field(default_factory=list)
    errors: list[dict] = field(default_factory=list)
    error_total: int = 0
    errors_truncated: bool = False
    rejected: list[RowError] = field(default_factory=list, repr=False)
    unmapped_columns: list[str] = field(default_factory=list)
    watermark_out: datetime | None = None
    blocked: bool = False
    block_reason: str = ""
    warnings: list[str] = field(default_factory=list)
    elapsed_ms: int = 0

    def as_dict(self, *, include_records: bool = True) -> dict:
        payload = {
            "job_ref": self.job_ref,
            "source_sys": self.source_sys,
            "mode": self.mode,
            "mapping_version": self.mapping_version,
            "mapping_signature": self.mapping_signature,
            "total_rows": self.total_rows,
            "accepted_rows": self.accepted_rows,
            "rejected_rows": self.rejected_rows,
            "skipped_unchanged_rows": self.skipped_unchanged_rows,
            "skipped_before_watermark_rows": self.skipped_before_watermark_rows,
            "skipped_not_retried_rows": self.skipped_not_retried_rows,
            "error_total": self.error_total,
            "errors_truncated": self.errors_truncated,
            "failed_line_nos": [row.line_no for row in self.rejected],
            "errors": self.errors,
            "unmapped_columns": self.unmapped_columns,
            "watermark_out": self.watermark_out.isoformat() if self.watermark_out else None,
            "blocked": self.blocked,
            "block_reason": self.block_reason,
            "warnings": self.warnings,
            "elapsed_ms": self.elapsed_ms,
        }
        if include_records:
            payload["records"] = self.records
        return payload


class IngestStateStore:
    """增量水印与自然键状态（可落盘，支持断点续跑）。"""

    def __init__(self, path: str | None = None):
        self.path = path
        self._data: dict[str, dict] = {}
        self._lock = threading.RLock()
        if path and os.path.exists(path):
            try:
                with open(path, encoding="utf-8") as handle:
                    self._data = json.load(handle)
            except (OSError, json.JSONDecodeError):
                self._data = {}
            # 存量状态可能由修复前的构建写入（键版本带 +08:00 偏移），载入时即归一，
            # 避免与归一后的新版本字符串不等、导致同一行每次增量都被重复接受
            for entry in self._data.values():
                if isinstance(entry, dict) and isinstance(entry.get("keys"), dict):
                    entry["keys"] = {
                        key: _normalize_version(version)
                        for key, version in entry["keys"].items()
                    }

    def state(self, source_sys: str) -> dict:
        # 读侧与 flush 共用同一把锁并返回独立副本：否则 known_keys 快照可能读到并发 flush 的中间状态，
        # 同一 source_sys 并发导入会重复接受同一行。存量键版本在读取时归一，兼容修复前落盘的带偏移版本。
        with self._lock:
            entry = self._data.get(source_sys, {})
            keys = {
                key: _normalize_version(version)
                for key, version in (entry.get("keys") or {}).items()
            }
            return {"watermark": entry.get("watermark"), "keys": keys}

    def flush(self, source_sys: str, *, watermark: datetime | None, keys: dict[str, str]) -> None:
        # 并发 flush 的读-比较-写必须串行：否则旧刷新可能晚于新刷新落盘，水位/键版本回退
        with self._lock:
            entry = self._data.setdefault(source_sys, {"watermark": None, "keys": {}})
            if watermark is not None:
                # 水位只进不退：重试较旧的失败行不得把增量断点回拨，否则后续增量会重放区间数据
                normalized = _naive(watermark)
                current = self.watermark(source_sys)
                if current is None or normalized > current:
                    entry["watermark"] = normalized.isoformat()
            # 键版本同样只进不退：较旧的重试不得覆盖较新的存储版本，否则新行会被判为已变更反复处理
            # 版本先归一再比较/落盘：存量带偏移版本与归一后版本同一时刻必须视为相同
            for key, version in keys.items():
                candidate = _normalize_version(version)
                existing = entry["keys"].get(key)
                if existing is None or _version_newer(candidate, _normalize_version(existing)):
                    entry["keys"][key] = candidate
            if self.path:
                with open(self.path, "w", encoding="utf-8") as handle:
                    json.dump(self._data, handle, ensure_ascii=False, indent=2)

    def watermark(self, source_sys: str) -> datetime | None:
        with self._lock:
            raw = self._data.get(source_sys, {}).get("watermark")
        if not raw:
            return None
        try:
            return _naive(datetime.fromisoformat(raw))
        except ValueError:
            return None


class IngestService:
    """执行导入：读取 -> 映射 -> 标准化 -> 增量去重 -> 错误归集。"""

    def __init__(
        self,
        registry: MappingRegistry,
        *,
        state_store: IngestStateStore | None = None,
        max_error_samples: int = 200,
    ):
        self.registry = registry
        self.state_store = state_store or IngestStateStore()
        self.max_error_samples = max_error_samples

    # ------------------------------------------------------------------ #
    def run(self, request: IngestRequest, *, only_line_nos: set[int] | None = None) -> IngestResult:
        """执行导入。``only_line_nos`` 用于「只重试指定物理行」，是失败重试的实现基础。"""

        request.validate()
        started = time.perf_counter()
        config = self.registry.get(request.source_sys, request.mapping_version)
        reader = SourceReader(
            path=request.path,
            content=request.content,
            fmt=request.fmt,
            encoding=request.encoding,
            delimiter=request.delimiter,
        )
        result = IngestResult(
            job_ref=f"ingest-{uuid.uuid4().hex[:12]}",
            source_sys=request.source_sys,
            mode=request.mode,
            mapping_version=config.version,
            mapping_signature=config.signature(),
        )
        limit = request.max_error_samples if request.max_error_samples is not None else self.max_error_samples

        state = self.state_store.state(request.source_sys)
        # since 可能来自 HTTP 参数（ISO-8601 允许 +08:00 偏移 → aware），而记录水位为 naive；
        # 在解析处一次性归一到 UTC naive，避免过滤分支比较时抛 TypeError（键版本比较另行处理）。
        raw_since = request.since or self.state_store.watermark(request.source_sys)
        since = _naive(raw_since) if raw_since is not None else None
        known_keys: dict[str, str] = dict(state.get("keys") or {})
        new_keys: dict[str, str] = {}
        unmapped: set[str] = set()

        rows: list[SourceRow]
        try:
            rows = list(reader.rows())
        except ReaderError as exc:
            result.blocked = True
            result.block_reason = f"读取失败(第 {exc.line_no} 行): {exc.message}"
            result.elapsed_ms = _elapsed(started)
            return result

        for source_row in rows:
            if only_line_nos is not None and source_row.line_no not in only_line_nos:
                result.skipped_not_retried_rows += 1
                continue
            result.total_rows += 1
            record, used, errors = config.apply(source_row.values)
            for column in config.unmapped_columns(source_row.values):
                unmapped.add(column)

            if not errors:
                errors = self._check_canonical(record)

            if errors:
                row_error = RowError.build(
                    request.source_sys,
                    source_row.row_no,
                    source_row.line_no,
                    source_row.values,
                    errors,
                )
                result.rejected.append(row_error)
                result.rejected_rows += 1
                result.error_total += len(errors)
                if len(result.errors) < limit:
                    result.errors.append(row_error.as_dict())
                else:
                    result.errors_truncated = True
                continue

            # 增量过滤与水印比较
            watermark_value = self._watermark_value(record, config)
            # 失败行重试以物理行定位为目标：绕过增量水位过滤，避免修复行被静默跳过
            if (
                only_line_nos is None
                and request.mode == INCREMENTAL
                and since is not None
                and watermark_value is not None
            ):
                if watermark_value < since:
                    result.skipped_before_watermark_rows += 1
                    continue

            key = self._natural_key(record, config)
            # 显式选中的重试行必须真正重跑：重试的前提就是该行上轮未成功，
            # 因此即使其自然键+版本已存，也不得再按"未变更"静默跳过
            if request.mode == INCREMENTAL and only_line_nos is None and key in known_keys:
                if known_keys[key] == self._key_version(watermark_value):
                    result.skipped_unchanged_rows += 1
                    continue
            new_keys[key] = self._key_version(watermark_value)

            record["_source_row_no"] = source_row.row_no
            record["_source_line_no"] = source_row.line_no
            record["_mapping_version"] = config.version
            record["_mapping_signature"] = config.signature()
            record["_source_fields"] = used
            result.records.append(record)
            result.accepted_rows += 1
            if watermark_value is not None:
                if result.watermark_out is None or watermark_value > result.watermark_out:
                    result.watermark_out = watermark_value

        result.unmapped_columns = sorted(unmapped)
        if result.unmapped_columns:
            result.warnings.append(
                f"{len(result.unmapped_columns)} 个源列未配置映射（已忽略）: {', '.join(result.unmapped_columns)}"
            )

        if request.strict and result.rejected_rows:
            result.blocked = True
            result.block_reason = f"严格模式：{result.rejected_rows} 行校验失败，整批已阻断"
            result.records = []
            result.accepted_rows = 0
        else:
            self.state_store.flush(request.source_sys, watermark=result.watermark_out, keys=new_keys)

        result.elapsed_ms = _elapsed(started)
        return result

    # ------------------------------------------------------------------ #
    def retry_lines(self, request: IngestRequest, line_nos) -> IngestResult:
        """只重试指定的物理行（失败行重试的最小实现，避免把原始明文行外传）。"""

        lines = {int(no) for no in line_nos}
        if not lines:
            raise IngestError("line_nos 不能为空")
        result = self.run(request, only_line_nos=lines)
        result.job_ref = f"retry-{uuid.uuid4().hex[:12]}"
        result.warnings.append(f"本次仅重试 {len(lines)} 个物理行")
        return result

    def retry(self, result: IngestResult, config: MappingConfig | None = None) -> IngestResult:
        """重试上一次导入的失败行（不改动已成功行，追加错误清单）。"""

        started = time.perf_counter()
        config = config or self.registry.get(result.source_sys, result.mapping_version)
        retried = IngestResult(
            job_ref=f"retry-{uuid.uuid4().hex[:12]}",
            source_sys=result.source_sys,
            mode=result.mode,
            mapping_version=config.version,
            mapping_signature=config.signature(),
            total_rows=len(result.rejected),
        )
        retried.skipped_before_watermark_rows = result.skipped_before_watermark_rows
        retried.skipped_unchanged_rows = result.skipped_unchanged_rows
        retried.warnings = list(result.warnings)

        for row_error in result.rejected:
            record, used, errors = config.apply(row_error.raw_row)
            if not errors:
                errors = self._check_canonical(record)
            if errors:
                retried.rejected.append(
                    RowError.build(
                        row_error.source_sys,
                        row_error.row_no,
                        row_error.line_no,
                        row_error.raw_row,
                        errors,
                    )
                )
                retried.rejected_rows += 1
                retried.error_total += len(errors)
                retried.errors.append(retried.rejected[-1].as_dict())
                continue
            record["_source_row_no"] = row_error.row_no
            record["_source_line_no"] = row_error.line_no
            record["_mapping_version"] = config.version
            record["_mapping_signature"] = config.signature()
            record["_source_fields"] = used
            retried.records.append(record)
            retried.accepted_rows += 1
            watermark_value = self._watermark_value(record, config)
            if watermark_value is not None and (
                retried.watermark_out is None or watermark_value > retried.watermark_out
            ):
                retried.watermark_out = watermark_value

        if retried.rejected:
            retried.errors_truncated = len(retried.rejected) > self.max_error_samples
            retried.errors = retried.errors[: self.max_error_samples]
        retried.blocked = bool(retried.rejected)
        if retried.blocked:
            retried.block_reason = f"重试后仍有 {retried.rejected_rows} 行失败"
        retried.elapsed_ms = _elapsed(started)
        return retried

    # ------------------------------------------------------------------ #
    @staticmethod
    def _check_canonical(record: dict) -> list[FieldError]:
        errors: list[FieldError] = []
        for name, value in record.items():
            spec = FIELD_INDEX.get(name)
            if spec is None:
                continue
            problem = spec.check(value)
            if problem == "REQUIRED_MISSING":
                errors.append(FieldError(problem, f"必需字段 {name} 为空", field=name))
            elif problem == "PATTERN_MISMATCH":
                errors.append(FieldError(problem, f"字段 {name} 格式非法", field=name))
            elif problem == "TOO_LONG":
                errors.append(FieldError(problem, f"字段 {name} 超过 {spec.max_length} 字符", field=name))
            elif problem in ("NOT_DECIMAL", "NEGATIVE_VALUE"):
                errors.append(FieldError(problem, f"字段 {name} 数值非法", field=name))
        return errors

    @staticmethod
    def _watermark_value(record: dict, config: MappingConfig) -> datetime | None:
        field_name = config.watermark_field
        if not field_name:
            return None
        value = record.get(field_name)
        if isinstance(value, datetime):
            # 记录日期可能带偏移（normalize_date 支持 %z），在解析处即归一为 UTC naive，
            # 否则后续与 since / 水位最大值和键版本比较会抛 TypeError
            return _naive(value)
        if isinstance(value, str) and value:
            try:
                return _naive(datetime.fromisoformat(value))
            except ValueError:
                return None
        return None

    @staticmethod
    def _key_version(watermark_value: datetime | None) -> str:
        return watermark_value.isoformat() if watermark_value else ""

    @staticmethod
    def _natural_key(record: dict, config: MappingConfig) -> str:
        parts = [str(record.get(name)) for name in config.natural_key]
        return "|".join(parts)


def _elapsed(started: float) -> int:
    return int((time.perf_counter() - started) * 1000)


def _naive(value: datetime) -> datetime:
    """把水位统一到"无时区"的 UTC 表示，避免带偏移与不带偏移混用比较时抛 TypeError。"""

    if value.tzinfo is None:
        return value
    return value.astimezone(timezone.utc).replace(tzinfo=None)


def _normalize_version(value: str) -> str:
    """把键版本字符串归一到 UTC naive 的 ISO 形式；不可解析的版本原样返回。"""

    text = str(value or "")
    if not text:
        return text
    try:
        parsed = datetime.fromisoformat(text)
    except ValueError:
        return text
    return _naive(parsed).isoformat()


def _version_newer(candidate: str, existing: str) -> bool:
    """判断候选键版本是否比已存版本更新（空串表示无水位，最早）。"""

    if not existing:
        return True
    if not candidate:
        return False
    try:
        # 带偏移与不带偏移的键版本必须归一到同一时区语义再比较，否则抛 TypeError
        return _naive(datetime.fromisoformat(candidate)) > _naive(datetime.fromisoformat(existing))
    except (ValueError, TypeError):
        # 非法/非字符串版本退化为字典序比较，保证不因解析异常中断导入
        return candidate > existing