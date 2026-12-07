"""公共依赖：从 app.state 取服务容器。"""

from __future__ import annotations

from fastapi import Request

from ..deps import ServiceContainer


def get_container(request: Request) -> ServiceContainer:
    return request.app.state.container