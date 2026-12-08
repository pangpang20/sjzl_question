"""算法层 FastAPI 应用入口。

启动：``uvicorn app.main:app --host 0.0.0.0 --port 8080``
健康检查：``GET /health``（平台层与 compose 探针共同使用）
"""

from __future__ import annotations

from fastapi import FastAPI, Request
from fastapi.responses import JSONResponse

from . import __version__
from .a_ingest.mapping import MappingConfigError
from .a_ingest.reader import ReaderError
from .api import demo_router, governance_router, ingest_router, meta_router
from .config import Settings, get_settings
from .deps import ServiceContainer
from .schemas import HealthCheck, HealthResponse


def create_app(container: ServiceContainer | None = None, settings: Settings | None = None) -> FastAPI:
    settings = settings or get_settings()
    container = container or ServiceContainer.build(settings)

    app = FastAPI(
        title="SJZL 算法层",
        description="政务数据治理与出口套退税识别系统 · 算法层（模块 A 已就绪，B/C/D 按里程碑接入）",
        version=__version__,
    )
    app.state.container = container

    app.include_router(meta_router)
    app.include_router(ingest_router)
    app.include_router(governance_router)
    app.include_router(demo_router)

    @app.get("/health", response_model=HealthResponse, tags=["ops"])
    def health() -> HealthResponse:
        payload = container.health()
        checks = [HealthCheck(**item) for item in payload["checks"]]
        degraded = any(item.status == "down" for item in checks)
        return HealthResponse(
            status="degraded" if degraded else "ok",
            service=settings.app_name,
            version=__version__,
            checks=checks,
        )

    @app.get("/ready", tags=["ops"])
    def ready() -> dict:
        """就绪探针：映射与分级规则均可用才算就绪。"""

        payload = container.health()
        ready_flag = all(item["status"] != "down" for item in payload["checks"])
        return {"ready": ready_flag, "checks": payload["checks"]}

    # ------------------------------------------------------------------ #
    # 统一错误响应：导入/配置类错误返回 400 并带可定位信息
    # ------------------------------------------------------------------ #
    @app.exception_handler(ReaderError)
    def _reader_error(request: Request, exc: ReaderError) -> JSONResponse:
        return JSONResponse(
            status_code=400,
            content={"error": "READING_FAILED", "message": exc.message, "line_no": exc.line_no},
        )

    @app.exception_handler(MappingConfigError)
    def _mapping_error(request: Request, exc: MappingConfigError) -> JSONResponse:
        return JSONResponse(
            status_code=400,
            content={"error": "MAPPING_CONFIG_INVALID", "problems": exc.problems},
        )

    return app


app = create_app()