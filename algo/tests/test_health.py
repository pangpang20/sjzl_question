"""健康检查契约：平台层与 compose 探针依赖的稳定接口。"""

from __future__ import annotations

from app.config import Settings
from app.deps import ServiceContainer


def test_health_reports_ok_with_all_dependencies_up(client):
    response = client.get("/health")

    assert response.status_code == 200
    payload = response.json()
    assert payload["status"] == "ok"
    assert payload["service"] == "sjzl-algo"
    assert payload["version"]
    checks = {item["name"]: item for item in payload["checks"]}
    assert checks["field_mapping"]["status"] == "up"
    assert "customs_declaration" in checks["field_mapping"]["detail"]
    assert checks["classification_rules"]["status"] == "up"


def test_ready_endpoint_reports_ready_when_mapping_available(client):
    response = client.get("/ready")

    assert response.status_code == 200
    assert response.json()["ready"] is True


def test_health_degrades_when_mapping_directory_missing(tmp_path):
    settings = Settings(field_mapping_dir=str(tmp_path / "not-exists"))
    container = ServiceContainer.build(settings)
    from app.main import create_app
    from fastapi.testclient import TestClient

    client = TestClient(create_app(container, settings))
    payload = client.get("/health").json()

    assert payload["status"] == "degraded"
    checks = {item["name"] for item in payload["checks"]}
    assert "field_mapping" in checks