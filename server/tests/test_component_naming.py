from __future__ import annotations

from pathlib import Path

from fastapi.testclient import TestClient

import app.admin.api as admin_api
from app.component_naming import merge_catalog_description, suggest_component_name
from app.config import get_settings
from app.main import create_app


HEADERS = {"Authorization": "Bearer test-token"}


def _client(tmp_path: Path, monkeypatch, enabled: bool = True) -> TestClient:
    monkeypatch.setenv("API_TOKEN", "test-token")
    monkeypatch.setenv("DATABASE_PATH", str(tmp_path / "sync.db"))
    monkeypatch.setenv("MQTT_ENABLED", "false")
    monkeypatch.setenv("WEB_INVENTORY_ENABLED", str(enabled).lower())
    get_settings.cache_clear()
    return TestClient(create_app())


def test_suggest_component_name_aligns_brands_manufacturers_and_title_normalization():
    resistor = suggest_component_name(
        "贴片电阻",
        "0603",
        "制造商：UNI-ROYAL\n官方描述：贴片电阻 10KΩ +/-1% 50V",
    )
    assert resistor == "10kΩ ±1% 50V 0603 厚声"

    inductor = suggest_component_name(
        "功率电感",
        "0805",
        "manufacturer: Sunlord\n参数：感值：4.7μH\n参数：容差：+/-20%",
    )
    assert inductor == "4.7µH ±20% 0805 顺络"

    diode = suggest_component_name(
        "开关二极管",
        "SOD-323",
        "型号：1N4148WS\n官方描述：1N4148WS 150 mA 75 V 开关二极管",
    )
    assert diode == "1N4148WS 150mA 75V 开关二极管"

    led = suggest_component_name(
        "发光二极管",
        "0603",
        "参数：Illumination Color：Red\n参数：Forward Voltage(Vf)：2V\n参数：Reverse Voltage(Vr)：5V",
    )
    assert led == "LED 红色 2V 5V 0603"

    assert suggest_component_name("RGB LED", "5050", "参数：发光颜色：红色\n参数：正向压降：2V") is None
    assert suggest_component_name("场效应管", "SOT-23", f"型号：{'A' * 4001}") is None


def test_merge_catalog_description_is_idempotent():
    catalog = {
        "match_model": "RC0603FR-0710KL",
        "match_brand": "YAGEO",
        "parameters": {"阻值": "10kΩ", "精度": "±1%"},
        "source_url": "https://item.szlcsc.com/123.html",
    }
    initial = "型号：RC0603FR-0710KL\n参数：阻值：10kΩ"
    once = merge_catalog_description(initial, catalog)
    twice = merge_catalog_description(once, catalog)
    assert once == twice
    assert once.count("型号：") == 1
    assert once.count("品牌：") == 1
    assert once.count("参数：阻值：") == 1
    assert once.count("参数：精度：") == 1
    assert once.count("官方链接：") == 1


def test_name_preview_route_respects_permissions_and_is_idempotent(tmp_path: Path, monkeypatch):
    with _client(tmp_path, monkeypatch, enabled=False) as disabled:
        blocked = disabled.post(
            "/admin-api/components/name-preview",
            headers=HEADERS,
            json={"sku": "C25804", "category": "电阻", "package_name": "0603", "description": ""},
        )
        assert blocked.status_code == 403

        unauth = disabled.post(
            "/admin-api/components/name-preview",
            json={"sku": "C25804", "category": "电阻", "package_name": "0603", "description": ""},
        )
        assert unauth.status_code == 401

    calls = 0

    def fake_lookup(sku: str):
        nonlocal calls
        calls += 1
        return {
            "category": "贴片电阻",
            "package_name": "0603",
            "parameters": {"阻值": "10kΩ", "精度": "±1%"},
            "source_url": "https://item.szlcsc.com/25804.html",
            "match_model": "0603WAF1002T5E",
            "match_brand": "UNI-ROYAL",
        }

    monkeypatch.setattr(admin_api, "lookup_catalog", fake_lookup)
    with _client(tmp_path, monkeypatch, enabled=True) as client:
        first = client.post(
            "/admin-api/components/name-preview",
            headers=HEADERS,
            json={
                "sku": "C25804",
                "category": "电阻",
                "package_name": "0603",
                "description": "型号：0603WAF1002T5E",
            },
        )
        assert first.status_code == 200
        body = first.json()
        assert body["name"] == "10kΩ ±1% 0603 厚声"
        assert calls == 1
        assert body["description"].count("型号：") == 1
        assert body["description"].count("品牌：UNI-ROYAL") == 1

        second = client.post(
            "/admin-api/components/name-preview",
            headers=HEADERS,
            json={
                "sku": "C25804",
                "category": "电阻",
                "package_name": "0603",
                "description": body["description"],
            },
        )
        assert second.status_code == 200
        assert second.json() == body
        assert calls == 1

        # Creating component with empty name auto-suggests when specs exist, or returns 422 when insufficient.
        assert client.post(
            "/admin-api/storage-locations",
            headers=HEADERS,
            json={"request_id": "loc-naming-001", "id": "A1", "name": "Shelf A1"},
        ).status_code == 201

        created = client.post(
            "/admin-api/components",
            headers=HEADERS,
            json={
                "request_id": "cmp-naming-001",
                "sku": "C25804",
                "name": "",
                "category": "电阻",
                "package_name": "0603",
                "description": body["description"],
                "min_stock": 0,
                "location_id": "A1",
            },
        )
        assert created.status_code == 201
        assert created.json()["name"] == "10kΩ ±1% 0603 厚声"

        missing = client.post(
            "/admin-api/components",
            headers=HEADERS,
            json={
                "request_id": "cmp-naming-002",
                "sku": "NO-SPECS-001",
                "name": "",
                "category": "电阻",
                "package_name": "0603",
                "description": "no specs here",
                "min_stock": 0,
                "location_id": "A1",
            },
        )
        assert missing.status_code == 422
