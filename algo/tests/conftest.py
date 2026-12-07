"""测试公共夹具：真实配置目录 + 临时状态库。"""

from __future__ import annotations

from pathlib import Path

import pytest
from fastapi.testclient import TestClient

from app.config import Settings
from app.deps import ServiceContainer
from app.main import create_app

CONFIG_DIR = Path(__file__).resolve().parent.parent / "config"

CUSTOMS_CSV = (
    "报关单号,境内收发货人代码,境内收发货人名称,商品编号,数量,成交总价,币制,申报日期,集装箱号,航次,行业代码\n"
    "CUS2024001,91310000MA1K35Q123,深圳市远航进出口有限公司,8471300000,100,125000.50,USD,2024-03-01,CSLU1234567,V.2403,C39\n"
    "CUS2024002,12345,深圳市远航进出口有限公司,8471300000,50,62500,USD,2024-03-02,CSLU1234568,V.2403,C39\n"
    "CUS2024003,91440300MA5FT3XK2B,东莞市宏图贸易有限公司,8528720000,20,88000,cny,2024-03-03,CSLU1234569,V.2404,C39\n"
)

GOOD_ROWS = [row.split(",") for row in CUSTOMS_CSV.strip().splitlines()[1:]]


@pytest.fixture
def settings(tmp_path) -> Settings:
    return Settings(
        field_mapping_dir=str(CONFIG_DIR),
        classification_rules_path=str(CONFIG_DIR / "classification_rules.json"),
        masking_salt="test-salt",
    )


@pytest.fixture
def container(settings, tmp_path) -> ServiceContainer:
    return ServiceContainer.build(settings, state_store_path=str(tmp_path / "state.json"))


@pytest.fixture
def client(container) -> TestClient:
    return TestClient(create_app(container, container.settings))


@pytest.fixture
def customs_csv(tmp_path):
    path = tmp_path / "customs.csv"
    path.write_text(CUSTOMS_CSV, encoding="utf-8")
    return str(path)