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
from contextlib import contextmanager
from dataclasses import dataclass, field
from datetime import datetime, timezone

from ..common.errors import FieldError, RowError, raw_digest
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
    #: 键已存储更新的版本，本次较旧版本被跳过（重试旧失败行不得覆盖较新键）
    skipped_stale_version_rows: int = 0
    records: list[dict] = field(default_factory=list)
    errors: list[dict] = field(default_factory=list)
    error_total: int = 0
    errors_truncated: bool = False
    #: 全部失败行的物理行号（不受 ``errors`` 采样上限截断，保证重试可覆盖全量失败行）
    failed_line_nos: list[int] = field(default_factory=list)
    #: 全部失败行的内容指纹（``str(line_no) -> raw_digest``），重试时校验源行未变更
    failed_line_digests: dict[str, str] = field(default_factory=dict)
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
            "skipped_stale_version_rows": self.skipped_stale_version_rows,
            "error_total": self.error_total,
            "errors_truncated": self.errors_truncated,
            "failed_line_nos": self.failed_line_nos,
            "failed_line_digests": self.failed_line_digests,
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
    """增量水印与自然键状态（可落盘，支持断点续跑）。

    并发约定：状态按数据源串行化（``source_lock``），``flush`` 在进程内加锁并以
    「写临时文件 + ``os.replace``」原子落盘，保证并发刷新不会写出半个 JSON。
    """

    def __init__(self, path: str | None = None):
        self.path = path
        self._data: dict[str, dict] = {}
        self._lock = threading.RLock()
        self._source_locks: dict[str, threading.RLock] = {}
        if path and os.path.exists(path):
            try:
                with open(path, encoding="utf-8") as handle:
                    self._data = json.load(handle)
            except (OSError, json.JSONDecodeError):
                self._data = {}

    @contextmanager
    def source_lock(self, source_sys: str):
        """同一数据源的导入串行执行：读状态 -> 处理 -> 落状态不可交错。

        重叠重试若并发读到「键尚未写入」的快照，会各自接受同一失败行并重复输出记录；
        串行化后第二次重试必然读到第一次写入的键版本并被幂等跳过。
        """

        with self._lock:
            lock = self._source_locks.setdefault(source_sys, threading.RLock())
        with lock:
            yield

    def state(self, source_sys: str) -> dict:
        with self._lock:
            return dict(self._data.get(source_sys, {}))

    def flush(self, source_sys: str, *, watermark: datetime | None, keys: dict[str, str]) -> None:
        with self._lock:
            entry = self._data.setdefault(source_sys, {"watermark": None, "keys": {}})
            if watermark is not None:
                # 水印只进不退：重试较旧的失败行不得让增量断点回退，避免后续增量重放区间数据
                current = self._watermark_locked(source_sys)
                if current is None or self._comparable(watermark) > self._comparable(current):
                    entry["watermark"] = watermark.isoformat()
            # 键版本只进不退：重试较旧失败行不得用旧版本覆盖已存储的较新版本，
            # 否则后续增量会把已处理的新版本当「未见过」重新导入（重复数据）
            stored: dict[str, str] = entry.setdefault("keys", {})
            for key, version in keys.items():
                current_version = stored.get(key)
                if current_version is None or _version_is_newer(str(version), str(current_version)):
                    stored[key] = version
            if self.path:
                self._write_locked()

    def _write_locked(self) -> None:
        assert self.path is not None
        tmp_path = f"{self.path}.tmp"
        with open(tmp_path, "w", encoding="utf-8") as handle:
            json.dump(self._data, handle, ensure_ascii=False, indent=2)
            handle.flush()
            os.fsync(handle.fileno())
        os.replace(tmp_path, self.path)

    def watermark(self, source_sys: str) -> datetime | None:
        with self._lock:
            return self._watermark_locked(source_sys)

    def _watermark_locked(self, source_sys: str) -> datetime | None:
        raw = self._data.get(source_sys, {}).get("watermark")
        if not raw:
            return None
        try:
            return datetime.fromisoformat(raw)
        except ValueError:
            return None

    @staticmethod
    def _comparable(value: datetime) -> datetime:
        """把水印归一化为 UTC 瞬时，按绝对时刻而非墙钟比较。

        带 tz 的水印必须先换算到同一时区再比较：直接剥掉 tz 会按墙钟比较，导致
        「墙钟更大但瞬时更早」被误判为推进（水印回退若干小时），以及「墙钟更小但
        瞬时更晚」被误判为不推进（水印停滞）。naive 水印统一约定为 UTC。
        """
        if value.tzinfo is None:
            return value
        return value.astimezone(timezone.utc).replace(tzinfo=None)


def _version_instant(version: str) -> datetime | None:
    if not version:
        return None
    try:
        return IngestStateStore._comparable(datetime.fromisoformat(version))
    except ValueError:
        return None


def _version_is_newer(candidate: str, current: str) -> bool:
    """候选键版本是否严格新于已存储版本。

    空版本（未配置水印字段）视为最旧；无法解析的版本按「不更新」处理，宁可少写
    也不让状态回退。
    """

    candidate_instant = _version_instant(candidate)
    current_instant = _version_instant(current)
    if candidate_instant is None:
        return False
    if current_instant is None:
        return True
    return candidate_instant > current_instant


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
    def run(
        self,
        request: IngestRequest,
        *,
        only_line_nos: set[int] | None = None,
        expected_digests: dict[int, str] | None = None,
        bypass_watermark: bool = False,
    ) -> IngestResult:
        """执行导入。``only_line_nos`` 用于「只重试指定物理行」，是失败重试的实现基础。

        ``expected_digests`` 是失败重试的源行指纹（``line_no -> raw_digest``）：提供时
        逐行校验当前源文件内容是否仍是原始失败行，不匹配则拒绝导入（源已变更时按物理
        行号重试会导入无关数据、污染增量状态）。

        ``bypass_watermark`` 供失败行重试使用：显式重试行必须无条件重新处理，不能被
        增量水印 ``since`` 静默跳过（否则任务会误报成功但数据丢失）。注意它只绕过水印，
        不绕过去重：已成功导入的自然键仍按幂等跳过，重复/重叠重试不会重复输出记录。
        """

        request.validate()
        # 同一数据源串行：读状态 -> 处理 -> 落状态不可交错，否则重叠重试会各自接受同一行
        with self.state_store.source_lock(request.source_sys):
            return self._run_locked(
                request,
                only_line_nos=only_line_nos,
                expected_digests=expected_digests,
                bypass_watermark=bypass_watermark,
            )

    def _run_locked(
        self,
        request: IngestRequest,
        *,
        only_line_nos: set[int] | None,
        expected_digests: dict[int, str] | None,
        bypass_watermark: bool,
    ) -> IngestResult:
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
        since = request.since or self.state_store.watermark(request.source_sys)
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
            expected_digest = expected_digests.get(source_row.line_no) if expected_digests else None
            if expected_digest is not None and raw_digest(source_row.values) != expected_digest:
                # 源文件在两次尝试之间被改写：该物理行已不是原始失败行，拒绝导入无关数据
                row_error = RowError.build(
                    request.source_sys,
                    source_row.row_no,
                    source_row.line_no,
                    source_row.values,
                    [
                        FieldError(
                            "RETRY_SOURCE_CHANGED",
                            f"第 {source_row.line_no} 行内容与原始失败行不一致（源文件已变更），拒绝重试导入",
                            field=None,
                        )
                    ],
                )
                result.rejected.append(row_error)
                result.rejected_rows += 1
                result.error_total += len(row_error.errors)
                result.failed_line_nos.append(source_row.line_no)
                result.failed_line_digests[str(source_row.line_no)] = row_error.raw_digest
                if len(result.errors) < limit:
                    result.errors.append(row_error.as_dict())
                else:
                    result.errors_truncated = True
                continue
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
                result.failed_line_nos.append(source_row.line_no)
                result.failed_line_digests[str(source_row.line_no)] = row_error.raw_digest
                if len(result.errors) < limit:
                    result.errors.append(row_error.as_dict())
                else:
                    result.errors_truncated = True
                continue

            # 增量过滤与水印比较
            watermark_value = self._watermark_value(record, config)
            if not bypass_watermark and request.mode == INCREMENTAL and since is not None and watermark_value is not None:
                if IngestStateStore._comparable(watermark_value) < IngestStateStore._comparable(since):
                    result.skipped_before_watermark_rows += 1
                    continue

            key = self._natural_key(record, config)
            version = self._key_version(watermark_value)
            # 重试同样按已知键去重（只绕水印，不绕幂等）：重复/重叠重试不得重复输出记录
            dedupe = only_line_nos is not None or request.mode == INCREMENTAL
            if dedupe and key in known_keys:
                known_version = known_keys[key]
                if known_version == version:
                    result.skipped_unchanged_rows += 1
                    continue
                if not _version_is_newer(version, known_version):
                    # 已存储更新的版本：较旧失败行的重试只能跳过，不能用旧版本覆盖新版本
                    result.skipped_stale_version_rows += 1
                    continue
            if key not in new_keys or _version_is_newer(version, new_keys[key]):
                new_keys[key] = version

            record["_source_row_no"] = source_row.row_no
            record["_source_line_no"] = source_row.line_no
            record["_mapping_version"] = config.version
            record["_mapping_signature"] = config.signature()
            record["_source_fields"] = used
            result.records.append(record)
            result.accepted_rows += 1
            if watermark_value is not None:
                if result.watermark_out is None or IngestStateStore._comparable(
                    watermark_value
                ) > IngestStateStore._comparable(result.watermark_out):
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
    def retry_lines(
        self,
        request: IngestRequest,
        line_nos,
        expected_digests: dict[int | str, str] | None = None,
    ) -> IngestResult:
        """只重试指定的物理行（失败行重试的最小实现，避免把原始明文行外传）。

        ``expected_digests`` 传原始任务 ``failed_line_digests`` 即可校验源行未变更：
        行内容已被改写时拒绝导入，而不是把无关记录写进增量状态。
        """

        lines = {int(no) for no in line_nos}
        if not lines:
            raise IngestError("line_nos 不能为空")
        digests = (
            {int(no): str(digest) for no, digest in expected_digests.items()}
            if expected_digests
            else None
        )
        result = self.run(
            request,
            only_line_nos=lines,
            expected_digests=digests,
            bypass_watermark=True,
        )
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
                retried.failed_line_nos.append(row_error.line_no)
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
                retried.watermark_out is None
                or IngestStateStore._comparable(watermark_value)
                > IngestStateStore._comparable(retried.watermark_out)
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
            return value
        if isinstance(value, str) and value:
            try:
                return datetime.fromisoformat(value)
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