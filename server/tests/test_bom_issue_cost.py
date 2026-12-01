from decimal import Decimal

import pytest

from test_admin_inventory_writes import HEADERS, _client, _create_component, _create_location, _movement


def _issue(client, component, quantity_per_set, production_sets):
    draft = {
        "project_name": "BOM issue cost",
        "production_sets": production_sets,
        "lines": [{
            "id": "row-1",
            "component_id": component["id"],
            "quantity_per_set": quantity_per_set,
        }],
    }
    response = client.post("/admin-api/bom/preview", headers=HEADERS, json=draft)
    assert response.status_code == 200, response.text
    preview = response.json()
    assert preview["can_issue"]
    before = client.get("/sync/pull", headers=HEADERS).json()
    assert before["components"][0]["quantity"] == component["quantity"]
    assert all(move["movement_type"] != "outbound" for move in before["stock_movements"])
    request = draft | {
        "request_id": "bom-issue-cost-retry",
        "expected_updated_at": {component["id"]: preview["lines"][0]["component"]["updated_at"]},
    }

    first = client.post("/admin-api/bom/issue", headers=HEADERS, json=request)
    assert first.status_code == 200, first.text
    assert first.json()["replayed"] is False
    after = client.get("/sync/pull", headers=HEADERS).json()
    retry = client.post("/admin-api/bom/issue", headers=HEADERS, json=request)
    assert retry.status_code == 200, retry.text
    assert retry.json()["replayed"] is True
    assert retry.json()["issued"] == first.json()["issued"]
    repeated_snapshot = client.get("/sync/pull", headers=HEADERS).json()
    for field in ("components", "stock_movements", "sync_cursor"):
        assert repeated_snapshot[field] == after[field]
    return after["components"][0], [x for x in after["stock_movements"] if x["movement_type"] == "outbound"]


@pytest.mark.parametrize("quantity_per_set,production_sets,expected", [
    (2, 3, {"A": (6, "9")}),
    (6, 2, {"A": (10, "15"), "B": (2, "3")}),
    (20, 1, {"A": (10, "15"), "B": (10, "15")}),
])
def test_web_bom_issue_records_weighted_cost_by_location(tmp_path, monkeypatch, quantity_per_set, production_sets, expected):
    with _client(tmp_path, monkeypatch, True) as client:
        assert _create_location(client).status_code == 201
        assert _create_location(client, {"request_id": "location-request-002", "id": "B", "name": "Shelf B"}).status_code == 201
        created = _create_component(client)
        assert created.status_code == 201, created.text
        component = created.json()
        for location, amount in (("A", "10"), ("B", "20")):
            stocked = client.post(
                f"/admin-api/components/{component['id']}/movements",
                headers=HEADERS,
                json=_movement(component, request_id=f"inbound-cost-at-{location}", location_id=location,
                               quantity=10, purchase_amount=amount),
            )
            assert stocked.status_code == 200, stocked.text
            component = stocked.json()
        assert component["quantity"] == 20
        assert component["inventory_unit_cost"] == "1.5"

        remaining, outbound = _issue(client, component, quantity_per_set, production_sets)
        issued = quantity_per_set * production_sets
        assert remaining["quantity"] == 20 - issued
        assert remaining["inventory_unit_cost"] == ("1.5" if issued < 20 else None)
        assert len(outbound) == len(expected)
        assert {m["location_id"]: (m["quantity"], m["cost_amount"]) for m in outbound} == expected
        assert sum(Decimal(m["cost_amount"]) for m in outbound) == Decimal("1.5") * issued


@pytest.mark.parametrize("unit_cost,expected_amount", [
    ("0.3333333333333333", "0.9999999999999999"),
    ("0", "0"),
    (None, None),
])
def test_web_bom_issue_values_legacy_scalar_stock_without_inventing_cost(tmp_path, monkeypatch, unit_cost, expected_amount):
    with _client(tmp_path, monkeypatch, True) as client:
        stocked = client.post("/sync/push", headers=HEADERS, json={
            "device_id": "scalar-cost-fixture",
            "cost_protocol": 1,
            "components": [{
                "id": "scalar-item", "sku": "SCALAR", "name": "Legacy component",
                "category": "Test", "package_name": "SMD", "location": "Legacy Shelf",
                "quantity": 5, "min_stock": 0, "updated_at": "2026-01-01T00:00:00Z",
                "inventory_unit_cost": unit_cost,
            }],
        })
        assert stocked.status_code == 200, stocked.text
        component = client.get("/sync/pull", headers=HEADERS).json()["components"][0]
        assert component["allocations"] is None
        remaining, outbound = _issue(client, component, 3, 1)
        assert remaining["quantity"] == 2
        assert remaining["inventory_unit_cost"] == unit_cost
        assert len(outbound) == 1
        assert outbound[0]["quantity"] == 3
        assert outbound[0]["location_id"] is None
        assert outbound[0]["cost_amount"] == expected_amount


def test_web_bom_mixes_managed_and_scalar_stock(tmp_path, monkeypatch):
    with _client(tmp_path, monkeypatch, True) as client:
        assert _create_location(client).status_code == 201
        created = _create_component(client)
        assert created.status_code == 201, created.text
        managed = created.json()
        stocked = client.post(
            f"/admin-api/components/{managed['id']}/movements",
            headers=HEADERS,
            json=_movement(managed, purchase_amount="10"),
        )
        assert stocked.status_code == 200, stocked.text
        synced = client.post("/sync/push", headers=HEADERS, json={
            "device_id": "mixed-fixture", "cost_protocol": 1,
            "components": [{
                "id": "scalar-item", "sku": "SCALAR", "name": "Legacy component",
                "category": "Test", "package_name": "SMD", "location": "Legacy Shelf",
                "quantity": 5, "min_stock": 0, "updated_at": "2026-01-01T00:00:00Z",
                "inventory_unit_cost": "3",
            }],
        })
        assert synced.status_code == 200, synced.text
        draft = {
            "project_name": "Mixed stock",
            "lines": [
                {"id": "managed-line", "component_id": managed["id"], "quantity_per_set": 2},
                {"id": "scalar-line", "component_id": "scalar-item", "quantity_per_set": 3},
            ],
        }
        preview = client.post("/admin-api/bom/preview", headers=HEADERS, json=draft)
        assert preview.status_code == 200, preview.text
        issued = client.post("/admin-api/bom/issue", headers=HEADERS, json=draft | {
            "request_id": "mixed-bom-issue",
            "expected_updated_at": {
                line["component"]["id"]: line["component"]["updated_at"]
                for line in preview.json()["lines"]
            },
        })
        assert issued.status_code == 200, issued.text
        snapshot = client.get("/sync/pull", headers=HEADERS).json()
        assert {c["id"]: (c["quantity"], c["inventory_unit_cost"]) for c in snapshot["components"]} == {
            managed["id"]: (3, "2"), "scalar-item": (2, "3"),
        }
        assert {m["component_id"]: (m["location_id"], m["cost_amount"])
                for m in snapshot["stock_movements"] if m["movement_type"] == "outbound"} == {
            managed["id"]: ("A", "4"), "scalar-item": (None, "9"),
        }
