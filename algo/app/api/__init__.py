"""REST 路由（模块 A）。"""

from __future__ import annotations

from .meta import router as meta_router
from .ingest import router as ingest_router
from .governance import router as governance_router

__all__ = ["meta_router", "ingest_router", "governance_router"]