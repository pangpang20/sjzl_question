"""服务容器：集中装配模块 A 各组件，便于 FastAPI 依赖注入与测试替换。

S2 起 B/C/D 服务（PPRL/ER/反骗税）同样在这里注册，保证跨层契约与生命周期一致。
"""

from __future__ import annotations

from dataclasses import dataclass, field

from .a_governance.classification import Classifier
from .a_governance.masking import Desensitizer
from .a_governance.quality import QualityChecker
from .a_ingest.ingestion import IngestService, IngestStateStore
from .a_ingest.mapping import MappingRegistry
from .a_ingest.pipeline import StandardizeService
from .config import Settings, get_settings


@dataclass
class ServiceContainer:
    settings: Settings
    mapping_registry: MappingRegistry
    classifier: Classifier
    desensitizer: Desensitizer
    quality_checker: QualityChecker
    ingestor: IngestService
    standardizer: StandardizeService
    warnings: list[str] = field(default_factory=list)

    @classmethod
    def build(cls, settings: Settings | None = None, *, state_store_path: str | None = None) -> "ServiceContainer":
        settings = settings or get_settings()
        warnings: list[str] = []

        registry = MappingRegistry(settings.field_mapping_dir)
        warnings.extend(registry.problems())

        try:
            classifier = Classifier.from_path(settings.classification_rules_path)
        except Exception as exc:  # noqa: BLE001 - 启动期配置错误必须显式暴露
            warnings.append(f"分级规则加载失败: {exc}")
            raise

        desensitizer = Desensitizer(settings.masking_salt, plaintext_max_level=settings.plaintext_max_level)
        quality_checker = QualityChecker(desensitizer, sample_limit=settings.max_quality_samples)
        ingestor = IngestService(
            registry,
            state_store=IngestStateStore(state_store_path),
            max_error_samples=settings.max_error_samples,
        )
        standardizer = StandardizeService(
            ingestor,
            classifier,
            desensitizer,
            quality_checker,
            plaintext_max_level=settings.plaintext_max_level,
        )
        return cls(
            settings=settings,
            mapping_registry=registry,
            classifier=classifier,
            desensitizer=desensitizer,
            quality_checker=quality_checker,
            ingestor=ingestor,
            standardizer=standardizer,
            warnings=warnings,
        )

    def health(self) -> dict:
        """健康检查明细：映射配置、分级规则集是否可用。"""

        checks = [
            {
                "name": "field_mapping",
                "status": "up" if self.mapping_registry.available() else "down",
                "detail": ", ".join(sorted(self.mapping_registry.available())) or "无可用映射",
            },
            {
                "name": "classification_rules",
                "status": "up",
                "detail": f"version={self.classifier.ruleset.version} rules={len(self.classifier.ruleset.rules)}",
            },
        ]
        for problem in self.warnings:
            checks.append({"name": "config_warning", "status": "degraded", "detail": problem})
        return {"checks": checks}