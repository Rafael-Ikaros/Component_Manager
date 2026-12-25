from __future__ import annotations

from datetime import datetime, timedelta, timezone
from pathlib import Path

from fastapi.testclient import TestClient

from app.config import get_settings
from app.main import create_app

HEADERS = {"Authorization": "Bearer test-token"}


def _client(tmp_path: Path, monkeypatch) -> TestClient:
    monkeypatch.setenv("API_TOKEN", "test-token")
    monkeypatch.setenv("DATABASE_PATH", str(tmp_path / "typed-inventory.db"))
    monkeypatch.setenv("MQTT_ENABLED", "false")
    monkeypatch.setenv("WEB_INVENTORY_ENABLED", "true")
    get_settings.cache_clear()
    return TestClient(create_app())


def _component(component_id: str, sku: str, *, category: str = "Resistor", package: str = "0603") -> dict:
    return {
        "id": component_id,
        "sku": sku,
        "name": "10K resistor",
        "category": category,
        "package_name": package,
        "location": "Drawer A",
        "description": None,
        "quantity": 20,
        "min_stock": 1,
        "updated_at": "2026-06-01T00:00:00Z",
        "deleted": False,
    }


def test_category_tree_and_server_auto_classification(tmp_path: Path, monkeypatch) -> None:
    with _client(tmp_path, monkeypatch) as client:
        groups = client.get("/admin-api/inventory/groups?inventory_type=component", headers=HEADERS)
        assert groups.status_code == 200
        all_groups = groups.json()["items"]
        root = next(item for item in all_groups if item["id"] == "lcsc-component-library")
        assert root["name"] == "元件仓库"
        assert root["parent_id"] is None
        resistor = next(item for item in all_groups if item["source_key"] == "resistor")
        assert resistor["parent_id"] == root["id"]

        pushed = client.post("/sync/push", headers=HEADERS, json={
            "device_id": "test-phone",
            "components": [_component("res-1", "R-10K-0603")],
        })
        assert pushed.status_code == 200, pushed.text
        pulled = client.get("/sync/pull", headers=HEADERS)
        assert pulled.status_code == 200, pulled.text
        assignments = pulled.json()["component_group_assignments"]
        assert len(assignments) == 1
        assert assignments[0]["classification_method"] == "automatic"
        leaf = next(item for item in pulled.json()["inventory_groups"] if item["id"] == assignments[0]["group_id"])
        assert leaf["parent_id"] is not None
        group_index = {item["id"]: item for item in pulled.json()["inventory_groups"]}
        # New hierarchy is Library -> component type -> package leaf.
        assert leaf["parent_id"] == resistor["id"]
        assert group_index[resistor["id"]]["parent_id"] == root["id"]

        manual = client.post("/admin-api/inventory/groups", headers=HEADERS, json={
            "id": "component-custom-resistors", "inventory_type": "component",
            "parent_id": resistor["id"], "name": "精密电阻", "source": "custom",
        })
        assert manual.status_code == 201, manual.text
        assigned = client.put("/admin-api/inventory/components/res-1/assignment", headers=HEADERS,
                              json={"group_id": "component-custom-resistors"})
        assert assigned.status_code == 200, assigned.text
        assert assigned.json()["classification_method"] == "manual"

        unknown = client.post("/sync/push", headers=HEADERS, json={
            "device_id": "test-phone",
            "components": [_component("unknown-1", "UNKNOWN-1", category="Unmapped catalog category", package="DIP")],
        })
        assert unknown.status_code == 200, unknown.text
        preview = client.get("/admin-api/inventory/classification-migration/preview", headers=HEADERS)
        assert preview.status_code == 200
        assert preview.json()["unclassified"] == 1


def test_custom_component_type_is_used_for_automatic_package_routing(tmp_path: Path, monkeypatch) -> None:
    with _client(tmp_path, monkeypatch) as client:
        groups = client.get("/admin-api/inventory/groups?inventory_type=component", headers=HEADERS).json()["items"]
        root = next(group for group in groups if group["id"] == "lcsc-component-library")
        custom_type = client.post("/admin-api/inventory/groups", headers=HEADERS, json={
            "id": "component-custom-power-module", "inventory_type": "component",
            "parent_id": root["id"], "name": "自定义电源模块", "source": "custom",
        })
        assert custom_type.status_code == 201, custom_type.text

        pushed = client.post("/sync/push", headers=HEADERS, json={
            "device_id": "custom-type-phone",
            "components": [_component("custom-type-component", "CUSTOM-POWER-1", category="自定义电源模块", package="BGA-64")],
        })
        assert pushed.status_code == 200, pushed.text
        pulled = client.get("/sync/pull", headers=HEADERS).json()
        assignments = [item for item in pulled["component_group_assignments"] if item["component_id"] == "custom-type-component"]
        assert len(assignments) == 1
        package = next(group for group in pulled["inventory_groups"] if group["id"] == assignments[0]["group_id"])
        assert package["name"] == "BGA-64"
        assert package["parent_id"] == custom_type.json()["id"]


def test_component_tree_uses_only_library_type_and_package_levels(tmp_path: Path, monkeypatch) -> None:
    with _client(tmp_path, monkeypatch) as client:
        groups = client.get("/admin-api/inventory/groups?inventory_type=component", headers=HEADERS).json()["items"]
        root = next(group for group in groups if group["id"] == "lcsc-component-library")
        resistor = next(group for group in groups if group["source_key"] == "resistor")
        assert resistor["parent_id"] == root["id"]

        custom_type = client.post("/admin-api/inventory/groups", headers=HEADERS, json={
            "id": "component-custom-passives", "inventory_type": "component",
            "parent_id": root["id"], "name": "无源器件", "source": "custom",
        })
        assert custom_type.status_code == 201, custom_type.text
        custom_package = client.post("/admin-api/inventory/groups", headers=HEADERS, json={
            "id": "component-custom-package-0402", "inventory_type": "component",
            "parent_id": custom_type.json()["id"], "name": "0402", "source": "custom",
        })
        assert custom_package.status_code == 201, custom_package.text

        too_deep = client.post("/admin-api/inventory/groups", headers=HEADERS, json={
            "id": "component-custom-fourth-level", "inventory_type": "component",
            "parent_id": custom_package.json()["id"], "name": "高精度", "source": "custom",
        })
        assert too_deep.status_code == 422
        missing_parent = client.post("/admin-api/inventory/groups", headers=HEADERS, json={
            "id": "component-rootless", "inventory_type": "component",
            "parent_id": None, "name": "根外分类", "source": "custom",
        })
        assert missing_parent.status_code == 422
        assert client.post("/admin-api/inventory/groups/sync-lcsc", headers=HEADERS, json={}).status_code == 405


def test_legacy_external_category_sync_is_stored_as_local_custom_node(tmp_path: Path, monkeypatch) -> None:
    with _client(tmp_path, monkeypatch) as client:
        pushed = client.post("/sync/push", headers=HEADERS, json={
            "device_id": "legacy-category-phone",
            "typed_inventory_protocol": 1,
            "inventory_groups": [{
                "id": "legacy-local-package", "inventory_type": "component",
                "parent_id": "lcsc-root-resistor", "name": "0805",
                "source": "lcsc-baseline", "source_key": "lcsc:12345",
                "sort_order": 0, "updated_at": "2026-06-02T00:00:00Z",
                "deleted": False,
            }],
        })
        assert pushed.status_code == 200, pushed.text
        groups = client.get("/admin-api/inventory/groups?inventory_type=component", headers=HEADERS).json()["items"]
        package = next(group for group in groups if group["id"] == "legacy-local-package")
        assert package["source"] == "custom"
        assert package["source_key"] is None
        assert package["parent_id"] == "lcsc-root-resistor"


def test_legacy_deep_tree_migrates_to_package_nodes_without_losing_assignment(tmp_path: Path, monkeypatch) -> None:
    from app.config import get_settings
    from app.database import init_db
    import sqlite3

    with _client(tmp_path, monkeypatch) as client:
        client.post("/sync/push", headers=HEADERS, json={"device_id": "legacy-tree-phone", "components": [
            _component("legacy-tree-component", "LEGACY-0603"),
        ]})
    settings = get_settings()
    connection = sqlite3.connect(settings.database_path)
    connection.row_factory = sqlite3.Row
    try:
        now = "2026-06-02T00:00:00Z"
        connection.execute("INSERT INTO inventory_groups(id,inventory_type,parent_id,name,source,source_key,sort_order,updated_at) VALUES('legacy-package-mid','component','lcsc-root-resistor','贴片电阻','lcsc-baseline','lcsc:111',0,?)", (now,))
        connection.execute("INSERT INTO inventory_groups(id,inventory_type,parent_id,name,source,source_key,sort_order,updated_at) VALUES('legacy-package-leaf','component','legacy-package-mid','0603','lcsc-baseline','lcsc:11106',0,?)", (now,))
        connection.execute("UPDATE component_group_assignments SET group_id='legacy-package-leaf' WHERE component_id='legacy-tree-component'")
        connection.commit()
    finally:
        connection.close()
    init_db(settings)
    connection = sqlite3.connect(settings.database_path)
    connection.row_factory = sqlite3.Row
    try:
        assignment = connection.execute("SELECT group_id FROM component_group_assignments WHERE component_id='legacy-tree-component'").fetchone()
        group = connection.execute("SELECT * FROM inventory_groups WHERE id=?", (assignment['group_id'],)).fetchone()
        parent = connection.execute("SELECT * FROM inventory_groups WHERE id=?", (group['parent_id'],)).fetchone()
        assert group['name'] == "0603"
        expected_digest = __import__("hashlib").sha256(
            "0603".encode("utf-8")
        ).hexdigest()[:24]
        assert group['id'] == f"auto-package-lcsc-root-resistor-{expected_digest}"
        assert parent['id'] == "lcsc-root-resistor"
        assert connection.execute("SELECT deleted FROM inventory_groups WHERE id='legacy-package-leaf'").fetchone()[0] == 1
        assert connection.execute("SELECT deleted FROM inventory_groups WHERE id='legacy-package-mid'").fetchone()[0] == 1
    finally:
        connection.close()


def test_filament_and_misc_inventory_movements(tmp_path: Path, monkeypatch) -> None:
    with _client(tmp_path, monkeypatch) as client:
        brand_group = client.post("/admin-api/inventory/groups", headers=HEADERS, json={
            "id": "filament-example-brand", "inventory_type": "misc", "parent_id": "filament-warehouse-root",
            "name": "Example", "source": "custom",
        })
        assert brand_group.status_code == 201, brand_group.text
        material_group = client.post("/admin-api/inventory/groups", headers=HEADERS, json={
            "id": "filament-example-pla", "inventory_type": "misc", "parent_id": "filament-example-brand",
            "name": "PLA", "source": "custom",
        })
        assert material_group.status_code == 201, material_group.text
        filament = client.post("/admin-api/inventory/filaments", headers=HEADERS, json={
            "group_id": "filament-example-pla", "material": "PLA", "brand": "Example", "color_name": "Blue", "color_hex": "#3366ff",
            "color_stops_json": '["#3366FF","#FF33AA"]', "min_stock_g": "900",
            "diameter_mm": "1.75", "initial_weight_g": "1000", "remaining_weight_g": "1000",
        })
        assert filament.status_code == 201, filament.text
        assert filament.json()["color_stops_json"] == '["#3366FF","#FF33AA"]'
        assert filament.json()["min_stock_g"] == "900"
        filament_id = filament.json()["id"]
        # A spool is its own stock record: additional stock must be imported as
        # another spool, never added to this one through an inbound movement.
        inbound_replenishment = client.post(f"/admin-api/inventory/filaments/{filament_id}/movements", headers=HEADERS, json={
            "movement_type": "inbound", "quantity": "100", "reason": "不允许补充入库",
        })
        assert inbound_replenishment.status_code == 422
        too_much_adjustment = client.post(f"/admin-api/inventory/filaments/{filament_id}/movements", headers=HEADERS, json={
            "movement_type": "adjustment", "quantity": "1", "reason": "不能超过初始净重",
        })
        assert too_much_adjustment.status_code == 422

        partial_spool = client.post("/admin-api/inventory/filaments", headers=HEADERS, json={
            "id": "filament-partial-import", "group_id": "filament-example-pla", "material": "PLA",
            "brand": "Example", "color_name": "Partially used", "diameter_mm": "1.75",
            "initial_weight_g": "1000", "remaining_weight_g": "650",
        })
        assert partial_spool.status_code == 201, partial_spool.text
        partial_history = client.get(
            "/admin-api/inventory/movements?inventory_type=filament&item_id=filament-partial-import",
            headers=HEADERS,
        ).json()["items"]
        assert any(row["movement_type"] == "inbound" and row["quantity"] == "650" for row in partial_history)

        movement = client.post(f"/admin-api/inventory/filaments/{filament_id}/movements", headers=HEADERS, json={
            "movement_type": "outbound", "quantity": "125", "reason": "打印消耗",
        })
        assert movement.status_code == 201, movement.text
        assert movement.json()["remaining_weight_g"] == "875"
        independent_spool = client.get("/admin-api/inventory/filaments", headers=HEADERS).json()["items"]
        assert next(item for item in independent_spool if item["id"] == "filament-partial-import")["remaining_weight_g"] == "650"

        edited = client.put(f"/admin-api/inventory/filaments/{filament_id}", headers=HEADERS, json={
            "group_id": "filament-example-pla", "material": "PLA", "brand": "Example Updated", "color_name": "Blue", "color_hex": "#3366ff",
            "color_stops_json": '["#3366FF","#33CC66","#FF33AA"]', "min_stock_g": "850",
            "diameter_mm": "1.75", "initial_weight_g": "1000", "remaining_weight_g": "800",
            "sku": "PLA-BLUE", "spool_weight_g": "220", "note": "sample spool",
        })
        assert edited.status_code == 200, edited.text
        assert edited.json()["brand"] == "Example Updated"
        assert edited.json()["min_stock_g"] == "850"
        assert edited.json()["color_stops_json"] == '["#3366FF","#33CC66","#FF33AA"]'
        adjustments = client.get("/admin-api/inventory/movements?inventory_type=filament", headers=HEADERS).json()["items"]
        assert any(row["movement_type"] == "adjustment" and row["quantity"] == "-75" for row in adjustments)
        valid_adjustment = client.post(f"/admin-api/inventory/filaments/{filament_id}/movements", headers=HEADERS, json={
            "movement_type": "adjustment", "quantity": "150", "reason": "校准余量",
        })
        assert valid_adjustment.status_code == 201, valid_adjustment.text
        assert valid_adjustment.json()["remaining_weight_g"] == "950"
        over_capacity_adjustment = client.post(f"/admin-api/inventory/filaments/{filament_id}/movements", headers=HEADERS, json={
            "movement_type": "adjustment", "quantity": "51", "reason": "不能超过初始净重",
        })
        assert over_capacity_adjustment.status_code == 422
        insufficient = client.post(f"/admin-api/inventory/filaments/{filament_id}/movements", headers=HEADERS, json={
            "movement_type": "outbound", "quantity": "951", "reason": "过量测试",
        })
        assert insufficient.status_code == 409

        area = client.post("/admin-api/inventory/groups", headers=HEADERS, json={
            "id": "misc-workbench", "inventory_type": "misc", "name": "工作台", "source": "custom",
        })
        assert area.status_code == 201, area.text
        category = client.post("/admin-api/inventory/groups", headers=HEADERS, json={
            "id": "misc-workbench-fasteners", "inventory_type": "misc",
            "parent_id": "misc-workbench", "name": "紧固件", "source": "custom",
        })
        assert category.status_code == 201, category.text
        item = client.post("/admin-api/inventory/misc", headers=HEADERS, json={
            "name": "M3 螺丝", "sku": "SCREW-M3", "group_id": "misc-workbench-fasteners",
            "unit": "颗", "quantity": 30, "min_stock": 5, "image_url": "https://example.com/screw.png",
        })
        assert item.status_code == 201, item.text
        item_id = item.json()["id"]
        assert item.json()["image_url"] == "https://example.com/screw.png"
        rejected_silent_stock_edit = client.put(f"/admin-api/inventory/misc/{item_id}", headers=HEADERS, json={
            "name": "M3 螺丝", "sku": "SCREW-M3", "group_id": "misc-workbench-fasteners",
            "unit": "颗", "quantity": 99, "min_stock": 5,
        })
        assert rejected_silent_stock_edit.status_code == 409
        outbound = client.post(f"/admin-api/inventory/misc/{item_id}/movements", headers=HEADERS, json={
            "movement_type": "outbound", "quantity": "6", "reason": "装配使用",
        })
        assert outbound.status_code == 201, outbound.text
        listed = client.get("/admin-api/inventory/misc?group_id=misc-workbench-fasteners", headers=HEADERS)
        assert listed.status_code == 200
        assert listed.json()["items"][0]["quantity"] == 24

        assert client.delete(f"/admin-api/inventory/filaments/{filament_id}", headers=HEADERS).status_code == 200
        assert client.delete(f"/admin-api/inventory/misc/{item_id}", headers=HEADERS).status_code == 200
        history = client.get("/admin-api/inventory/movements", headers=HEADERS)
        assert history.status_code == 200, history.text
        by_id = {entry["id"]: entry for entry in history.json()["items"]}
        assert by_id[movement.json()["id"]]["item_name"] == "Example Updated · PLA · Blue"
        assert by_id[movement.json()["id"]]["unit"] == "g"
        assert by_id[outbound.json()["id"]]["item_name"] == "M3 螺丝"
        assert by_id[outbound.json()["id"]]["unit"] == "颗"


def test_pack_export_merge_and_replace_tombstones(tmp_path: Path, monkeypatch) -> None:
    with _client(tmp_path, monkeypatch) as client:
        first = client.post("/sync/push", headers=HEADERS, json={
            "device_id": "test-phone", "components": [_component("pack-a", "PACK-A")],
        })
        assert first.status_code == 200, first.text
        exported = client.get("/admin-api/backup/pack", headers=HEADERS)
        assert exported.status_code == 200
        assert exported.content[:2] == b"PK"

        second = client.post("/sync/push", headers=HEADERS, json={
            "device_id": "test-phone", "components": [_component("pack-b", "PACK-B")],
        })
        assert second.status_code == 200, second.text
        imported = client.post("/admin-api/backup/pack/import?mode=replace", headers=HEADERS,
                               files={"file": ("snapshot.pack", exported.content, "application/vnd.component-vault.pack+zip")})
        assert imported.status_code == 200, imported.text
        body = imported.json()
        assert body["mode"] == "replace"
        assert body["restored"]["tombstoned"] >= 1

        pulled = client.get("/sync/pull", headers=HEADERS)
        records = {item["id"]: item for item in pulled.json()["components"]}
        assert records["pack-a"]["deleted"] is False
        assert records["pack-a"]["updated_at"] > "2026-06-01T00:00:00"
        assert records["pack-b"]["deleted"] is True


def test_pack_rejects_corrupt_payload(tmp_path: Path, monkeypatch) -> None:
    with _client(tmp_path, monkeypatch) as client:
        result = client.post("/admin-api/backup/pack/import", headers=HEADERS,
                             files={"file": ("broken.pack", b"not a zip", "application/octet-stream")})
        assert result.status_code == 422


def test_bom_preview_aggregates_duplicate_component_demand(tmp_path: Path, monkeypatch) -> None:
    with _client(tmp_path, monkeypatch) as client:
        pushed = client.post("/sync/push", headers=HEADERS, json={
            "device_id": "test-phone", "components": [_component("bom-1", "BOM-1")],
        })
        assert pushed.status_code == 200, pushed.text
        preview = client.post("/admin-api/bom/preview", headers=HEADERS, json={
            "project_name": "Duplicate demand", "production_sets": 1,
            "lines": [
                {"id": "line-a", "component_id": "bom-1", "quantity_per_set": 12},
                {"id": "line-b", "component_id": "bom-1", "quantity_per_set": 9},
            ],
        })
        assert preview.status_code == 200, preview.text
        result = preview.json()
        assert result["can_issue"] is False
        assert result["shortage_count"] == 1
        assert [line["shortage"] for line in result["lines"]] == [0, 1]


def test_pack_merge_keeps_items_absent_from_imported_snapshot(tmp_path: Path, monkeypatch) -> None:
    with _client(tmp_path, monkeypatch) as client:
        first = client.post("/sync/push", headers=HEADERS, json={
            "device_id": "test-phone", "components": [_component("merge-a", "MERGE-A")],
        })
        assert first.status_code == 200, first.text
        exported = client.get("/admin-api/backup/pack", headers=HEADERS)
        assert exported.status_code == 200

        second = client.post("/sync/push", headers=HEADERS, json={
            "device_id": "test-phone", "components": [_component("merge-b", "MERGE-B")],
        })
        assert second.status_code == 200, second.text
        imported = client.post("/admin-api/backup/pack/import?mode=merge", headers=HEADERS,
                               files={"file": ("snapshot.pack", exported.content, "application/vnd.component-vault.pack+zip")})
        assert imported.status_code == 200, imported.text
        pulled = client.get("/sync/pull", headers=HEADERS)
        records = {item["id"]: item for item in pulled.json()["components"]}
        assert records["merge-a"]["deleted"] is False
        assert records["merge-b"]["deleted"] is False


def test_typed_inventory_sync_push_pull_roundtrip(tmp_path: Path, monkeypatch) -> None:
    with _client(tmp_path, monkeypatch) as client:
        updated = "2026-11-29T00:00:00Z"
        pushed = client.post("/sync/push", headers=HEADERS, json={
            "device_id": "android-test",
            "typed_inventory_protocol": 1,
            "components": [_component("sync-component", "SYNC-COMPONENT")],
            "inventory_groups": [{
                "id": "sync-misc-area", "inventory_type": "misc", "parent_id": None,
                "name": "同步区域", "source": "custom", "sort_order": 2, "updated_at": updated,
            }],
            "component_group_assignments": [{
                "component_id": "sync-component", "group_id": "lcsc-root-resistor",
                "classification_method": "manual", "confidence": 100, "updated_at": updated,
            }],
            "filament_inventory": [{
                "id": "sync-filament", "material": "PETG", "brand": "Sync Brand", "color_name": "Gray",
                "color_stops_json": '["#808080","#DDDDDD"]', "min_stock_g": "250",
                "diameter_mm": "1.75", "initial_weight_g": "1000", "remaining_weight_g": "920",
                "updated_at": updated,
            }],
            "misc_inventory": [{
                "id": "sync-misc", "name": "M4 螺母", "image_url": "本地图片：" + "a" * 64 + ".jpg", "group_id": "sync-misc-area", "unit": "颗",
                "quantity": 18, "min_stock": 2, "updated_at": updated,
            }],
            "typed_inventory_movements": [{
                "id": "sync-misc-movement", "inventory_type": "misc", "item_id": "sync-misc",
                "movement_type": "inbound", "quantity": "18", "unit": "颗", "reason": "初始入库",
                "happened_at": updated, "updated_at": updated,
            }],
        })
        assert pushed.status_code == 200, pushed.text
        assert pushed.json()["accepted_typed_inventory"] == 5
        pulled = client.get("/sync/pull", headers=HEADERS).json()
        assert any(row["id"] == "sync-misc-area" for row in pulled["inventory_groups"])
        synced_filament = next(row for row in pulled["filament_inventory"] if row["id"] == "sync-filament")
        assert synced_filament["color_stops_json"] == '["#808080","#DDDDDD"]'
        assert synced_filament["min_stock_g"] == "250"
        synced_misc = next(row for row in pulled["misc_inventory"] if row["id"] == "sync-misc")
        assert synced_misc["image_url"] == "本地图片：" + "a" * 64 + ".jpg"
        assert any(row["id"] == "sync-misc-movement" for row in pulled["typed_inventory_movements"])
        assert any(row["component_id"] == "sync-component" and row["classification_method"] == "manual"
                   for row in pulled["component_group_assignments"])




def test_renaming_warehouse_nodes_updates_assigned_stock_labels(tmp_path: Path, monkeypatch) -> None:
    with _client(tmp_path, monkeypatch) as client:
        # Component type + package: both legacy component fields and the location
        # projection must follow the warehouse tree rename without editing the item.
        pushed = client.post("/sync/push", headers=HEADERS, json={
            "device_id": "rename-component-phone",
            "components": [_component("rename-component", "R-10K-0603")],
        })
        assert pushed.status_code == 200, pushed.text
        assignment = client.get(
            "/admin-api/inventory/components/rename-component/assignment", headers=HEADERS,
        ).json()["assignment"]
        package_id = assignment["group_id"]
        groups = client.get("/admin-api/inventory/groups?inventory_type=component", headers=HEADERS).json()["items"]
        resistor = next(group for group in groups if group["id"] == "lcsc-root-resistor")

        renamed_type = client.put(f"/admin-api/inventory/groups/{resistor['id']}", headers=HEADERS, json={
            "parent_id": resistor["parent_id"], "name": "电阻器件", "sort_order": resistor["sort_order"],
            "expected_updated_at": resistor["updated_at"],
        })
        assert renamed_type.status_code == 200, renamed_type.text
        component_after_type = client.get(
            f"/admin-api/inventory/groups/{package_id}/components", headers=HEADERS,
        ).json()["items"][0]
        assert component_after_type["category"] == "电阻器件"
        component_locations = client.get("/admin-api/storage-locations", headers=HEADERS)
        assert component_locations.status_code == 200, component_locations.text
        location_rows = component_locations.json()
        package_location = next(item for item in location_rows if item["id"] == package_id)
        assert package_location["name"] == "电阻器件 / 0603"

        current_package = next(group for group in client.get(
            "/admin-api/inventory/groups?inventory_type=component", headers=HEADERS,
        ).json()["items"] if group["id"] == package_id)
        renamed_package = client.put(f"/admin-api/inventory/groups/{package_id}", headers=HEADERS, json={
            "parent_id": current_package["parent_id"], "name": "0603 封装", "sort_order": current_package["sort_order"],
            "expected_updated_at": current_package["updated_at"],
        })
        assert renamed_package.status_code == 200, renamed_package.text
        component_after_package = client.get(
            f"/admin-api/inventory/groups/{package_id}/components", headers=HEADERS,
        ).json()["items"][0]
        assert component_after_package["category"] == "电阻器件"
        assert component_after_package["package_name"] == "0603 封装"
        location_rows = client.get("/admin-api/storage-locations", headers=HEADERS).json()
        assert next(item for item in location_rows if item["id"] == package_id)["name"] == "电阻器件 / 0603 封装"

        # A material node is shared by name across brands; renaming a brand changes
        # only records below that brand, and renaming a material changes its leaf's
        # records without touching another brand's same-named material.
        for brand_id, brand_name in (("rename-brand-a", "Brand A"), ("rename-brand-b", "Brand B")):
            created_brand = client.post("/admin-api/inventory/groups", headers=HEADERS, json={
                "id": brand_id, "inventory_type": "misc", "parent_id": "filament-warehouse-root",
                "name": brand_name, "source": "custom",
            })
            assert created_brand.status_code == 201, created_brand.text
            created_material = client.post("/admin-api/inventory/groups", headers=HEADERS, json={
                "id": f"{brand_id}-petg", "inventory_type": "misc", "parent_id": brand_id,
                "name": "PETG Basic", "source": "custom",
            })
            assert created_material.status_code == 201, created_material.text
            created_filament = client.post("/admin-api/inventory/filaments", headers=HEADERS, json={
                "id": f"{brand_id}-spool", "group_id": f"{brand_id}-petg", "material": "PETG Basic",
                "brand": brand_name, "color_name": "Black", "color_hex": "#222222",
                "initial_weight_g": "1000", "remaining_weight_g": "800", "min_stock_g": "100",
            })
            assert created_filament.status_code == 201, created_filament.text

        brand = next(group for group in client.get(
            "/admin-api/inventory/groups?inventory_type=misc", headers=HEADERS,
        ).json()["items"] if group["id"] == "rename-brand-a")
        renamed_brand = client.put("/admin-api/inventory/groups/rename-brand-a", headers=HEADERS, json={
            "parent_id": brand["parent_id"], "name": "Brand A Updated", "sort_order": brand["sort_order"],
            "expected_updated_at": brand["updated_at"],
        })
        assert renamed_brand.status_code == 200, renamed_brand.text
        filaments = {item["id"]: item for item in client.get("/admin-api/inventory/filaments", headers=HEADERS).json()["items"]}
        assert filaments["rename-brand-a-spool"]["brand"] == "Brand A Updated"
        assert filaments["rename-brand-b-spool"]["brand"] == "Brand B"

        material = next(group for group in client.get(
            "/admin-api/inventory/groups?inventory_type=misc", headers=HEADERS,
        ).json()["items"] if group["id"] == "rename-brand-a-petg")
        renamed_material = client.put("/admin-api/inventory/groups/rename-brand-a-petg", headers=HEADERS, json={
            "parent_id": material["parent_id"], "name": "PETG Pro", "sort_order": material["sort_order"],
            "expected_updated_at": material["updated_at"],
        })
        assert renamed_material.status_code == 200, renamed_material.text
        filaments = {item["id"]: item for item in client.get("/admin-api/inventory/filaments", headers=HEADERS).json()["items"]}
        assert filaments["rename-brand-a-spool"]["material"] == "PETG Pro"
        assert filaments["rename-brand-b-spool"]["material"] == "PETG Basic"

        # Parts keep their stable group ID. The API's joined group_name and the
        # Android tree-derived full path therefore reflect the renamed storage slot.
        shelf = client.post("/admin-api/inventory/groups", headers=HEADERS, json={
            "id": "rename-parts-shelf", "inventory_type": "misc", "parent_id": "misc-warehouse-root",
            "name": "A 架", "source": "custom",
        })
        assert shelf.status_code == 201, shelf.text
        slot = client.post("/admin-api/inventory/groups", headers=HEADERS, json={
            "id": "rename-parts-slot", "inventory_type": "misc", "parent_id": "rename-parts-shelf",
            "name": "1 层", "source": "custom",
        })
        assert slot.status_code == 201, slot.text
        part = client.post("/admin-api/inventory/misc", headers=HEADERS, json={
            "id": "rename-parts-item", "name": "M3 螺丝", "group_id": "rename-parts-slot", "unit": "个", "quantity": 24,
        })
        assert part.status_code == 201, part.text
        current_slot = slot.json()
        renamed_slot = client.put("/admin-api/inventory/groups/rename-parts-slot", headers=HEADERS, json={
            "parent_id": current_slot["parent_id"], "name": "紧固件盒 1", "sort_order": current_slot["sort_order"],
            "expected_updated_at": current_slot["updated_at"],
        })
        assert renamed_slot.status_code == 200, renamed_slot.text
        parts = client.get("/admin-api/inventory/misc", headers=HEADERS).json()["items"]
        renamed_part = next(item for item in parts if item["id"] == "rename-parts-item")
        assert renamed_part["group_id"] == "rename-parts-slot"
        assert renamed_part["group_name"] == "紧固件盒 1"


def test_older_sync_client_does_not_clear_filament_gradient_or_minimum(tmp_path: Path, monkeypatch) -> None:
    with _client(tmp_path, monkeypatch) as client:
        client.post("/admin-api/inventory/groups", headers=HEADERS, json={
            "id": "legacy-compatible-filament-brand", "inventory_type": "misc",
            "parent_id": "filament-warehouse-root", "name": "Compatible", "source": "custom",
        })
        client.post("/admin-api/inventory/groups", headers=HEADERS, json={
            "id": "legacy-compatible-filament-leaf", "inventory_type": "misc",
            "parent_id": "legacy-compatible-filament-brand", "name": "PLA", "source": "custom",
        })
        created = client.post("/admin-api/inventory/filaments", headers=HEADERS, json={
            "id": "legacy-compatible-filament", "group_id": "legacy-compatible-filament-leaf",
            "material": "PLA", "brand": "Compatible", "color_name": "Gradient",
            "color_hex": "#3366FF", "color_stops_json": '["#3366FF","#FF33AA"]',
            "min_stock_g": "300", "initial_weight_g": "1000", "remaining_weight_g": "500",
        })
        assert created.status_code == 201, created.text

        pushed = client.post("/sync/push", headers=HEADERS, json={
            "device_id": "older-filament-device", "typed_inventory_protocol": 1,
            "filament_inventory": [{
                "id": "legacy-compatible-filament", "material": "PLA", "brand": "Compatible",
                "color_name": "Gradient", "color_hex": "#3366FF", "diameter_mm": "1.75",
                "initial_weight_g": "1000", "remaining_weight_g": "450", "group_id": "legacy-compatible-filament-leaf",
                # Ensure this sync payload is newer than the just-created server row.
                # A fixed timestamp becomes stale as the CI runner's clock advances.
                "updated_at": (datetime.now(timezone.utc) + timedelta(seconds=1)).isoformat(),
                "deleted": False,
            }],
        })
        assert pushed.status_code == 200, pushed.text
        synced = client.get("/admin-api/inventory/filaments", headers=HEADERS).json()["items"][0]
        assert synced["color_stops_json"] == '["#3366FF","#FF33AA"]'
        assert synced["min_stock_g"] == "300"
        assert synced["remaining_weight_g"] == "450"


def test_older_sync_client_does_not_clear_misc_image_url(tmp_path: Path, monkeypatch) -> None:
    with _client(tmp_path, monkeypatch) as client:
        top = client.post("/admin-api/inventory/groups", headers=HEADERS, json={
            "id": "image-preserve-top", "inventory_type": "misc", "parent_id": None,
            "name": "紧固件", "source": "custom",
        })
        assert top.status_code == 201, top.text
        leaf = client.post("/admin-api/inventory/groups", headers=HEADERS, json={
            "id": "image-preserve-leaf", "inventory_type": "misc", "parent_id": "image-preserve-top",
            "name": "螺丝", "source": "custom",
        })
        assert leaf.status_code == 201, leaf.text
        created = client.post("/admin-api/inventory/misc", headers=HEADERS, json={
            "id": "image-preserve-item", "name": "M3 螺丝", "group_id": "image-preserve-leaf",
            "unit": "颗", "quantity": 12, "image_url": "https://example.com/m3.png",
        })
        assert created.status_code == 201, created.text

        # Simulate an older device: the row timestamp advances, but its payload
        # has no image_url property because that client version predates the field.
        pushed = client.post("/sync/push", headers=HEADERS, json={
            "device_id": "older-device", "typed_inventory_protocol": 1,
            "misc_inventory": [{
                "id": "image-preserve-item", "sku": None, "name": "M3 螺丝",
                "description": None, "group_id": "image-preserve-leaf", "unit": "颗",
                "quantity": 12, "min_stock": 0,
                "updated_at": "2026-11-30T00:00:00Z", "deleted": False,
            }],
        })
        assert pushed.status_code == 200, pushed.text
        rows = client.get("/admin-api/inventory/misc", headers=HEADERS).json()["items"]
        assert next(item for item in rows if item["id"] == "image-preserve-item")["image_url"] == "https://example.com/m3.png"



def test_pack_replace_restores_filament_misc_groups_and_movements(tmp_path: Path, monkeypatch) -> None:
    with _client(tmp_path, monkeypatch) as client:
        area = client.post("/admin-api/inventory/groups", headers=HEADERS, json={
            "id": "pack-misc-area", "inventory_type": "misc", "parent_id": None,
            "name": "PACK 区域", "source": "custom",
        })
        assert area.status_code == 201, area.text
        leaf = client.post("/admin-api/inventory/groups", headers=HEADERS, json={
            "id": "pack-misc-fasteners", "inventory_type": "misc", "parent_id": "pack-misc-area",
            "name": "紧固件", "source": "custom",
        })
        assert leaf.status_code == 201, leaf.text
        brand_group = client.post("/admin-api/inventory/groups", headers=HEADERS, json={
            "id": "pack-filament-brand", "inventory_type": "misc", "parent_id": "filament-warehouse-root",
            "name": "Pack Brand", "source": "custom",
        })
        assert brand_group.status_code == 201, brand_group.text
        material_group = client.post("/admin-api/inventory/groups", headers=HEADERS, json={
            "id": "pack-filament-pla", "inventory_type": "misc", "parent_id": "pack-filament-brand",
            "name": "PLA", "source": "custom",
        })
        assert material_group.status_code == 201, material_group.text
        filament = client.post("/admin-api/inventory/filaments", headers=HEADERS, json={
            "id": "pack-filament", "group_id": "pack-filament-pla", "material": "PLA", "brand": "Pack Brand", "color_name": "Red",
            "diameter_mm": "1.75", "initial_weight_g": "1000", "remaining_weight_g": "1000",
        })
        assert filament.status_code == 201, filament.text
        misc = client.post("/admin-api/inventory/misc", headers=HEADERS, json={
            "id": "pack-misc", "name": "PACK 螺丝", "group_id": "pack-misc-fasteners",
            "unit": "颗", "quantity": 10, "min_stock": 2, "image_url": "https://example.com/pack-screw.png",
        })
        assert misc.status_code == 201, misc.text
        snapshot = client.get("/admin-api/backup/pack", headers=HEADERS)
        assert snapshot.status_code == 200

        consumed = client.post("/admin-api/inventory/filaments/pack-filament/movements", headers=HEADERS, json={
            "movement_type": "outbound", "quantity": "250", "reason": "恢复测试前消耗",
        })
        assert consumed.status_code == 201
        client.post("/admin-api/inventory/misc/pack-misc/movements", headers=HEADERS, json={
            "movement_type": "outbound", "quantity": "3", "reason": "恢复测试前出库",
        })
        extra = client.post("/admin-api/inventory/misc", headers=HEADERS, json={
            "id": "pack-extra", "name": "恢复后应删除", "group_id": "pack-misc-fasteners",
            "unit": "件", "quantity": 1,
        })
        assert extra.status_code == 201, extra.text

        restored = client.post("/admin-api/backup/pack/import?mode=replace", headers=HEADERS,
                               files={"file": ("snapshot.pack", snapshot.content, "application/vnd.component-vault.pack+zip")})
        assert restored.status_code == 200, restored.text
        filaments = client.get("/admin-api/inventory/filaments", headers=HEADERS).json()["items"]
        assert next(item for item in filaments if item["id"] == "pack-filament")["remaining_weight_g"] == "1000"
        misc_items = client.get("/admin-api/inventory/misc", headers=HEADERS).json()["items"]
        assert next(item for item in misc_items if item["id"] == "pack-misc")["quantity"] == 10
        assert next(item for item in misc_items if item["id"] == "pack-misc")["image_url"] == "https://example.com/pack-screw.png"
        assert all(item["id"] != "pack-extra" for item in misc_items)
        pulled = client.get("/sync/pull", headers=HEADERS).json()
        assert next(item for item in pulled["misc_inventory"] if item["id"] == "pack-extra")["deleted"] is True
        assert any(item["id"] == "pack-misc-area" for item in pulled["inventory_groups"])


def test_pack_merge_does_not_restore_allocations_from_an_older_component_snapshot(tmp_path: Path, monkeypatch) -> None:
    with _client(tmp_path, monkeypatch) as client:
        location = client.post("/admin-api/storage-locations", headers=HEADERS, json={
            "request_id": "loc-pack-merge", "id": "pack-shelf", "name": "PACK Shelf",
        })
        assert location.status_code == 201, location.text
        component = client.post("/admin-api/components", headers=HEADERS, json={
            "request_id": "component-pack-merge", "sku": "PACK-MERGE-ALLOC", "name": "Allocation test",
            "category": "Resistor", "package_name": "0603", "description": "merge allocation",
            "min_stock": 0, "location_id": "pack-shelf",
        })
        assert component.status_code == 201, component.text
        component_id = component.json()["id"]
        first_movement = client.post(f"/admin-api/components/{component_id}/movements", headers=HEADERS, json={
            "request_id": "movement-pack-merge-1", "expected_updated_at": component.json()["updated_at"],
            "movement_type": "inbound", "quantity": 10, "reason": "initial stock", "location_id": "pack-shelf",
        })
        assert first_movement.status_code == 200, first_movement.text
        old_snapshot = client.get("/admin-api/backup/pack", headers=HEADERS)
        assert old_snapshot.status_code == 200

        current = first_movement.json()
        second_movement = client.post(f"/admin-api/components/{component_id}/movements", headers=HEADERS, json={
            "request_id": "movement-pack-merge-2", "expected_updated_at": current["updated_at"],
            "movement_type": "inbound", "quantity": 10, "reason": "new stock", "location_id": "pack-shelf",
        })
        assert second_movement.status_code == 200, second_movement.text
        assert second_movement.json()["allocations"] == [{"location_id": "pack-shelf", "quantity": 20}]

        merged = client.post("/admin-api/backup/pack/import?mode=merge", headers=HEADERS,
                             files={"file": ("older.pack", old_snapshot.content, "application/vnd.component-vault.pack+zip")})
        assert merged.status_code == 200, merged.text
        after = client.get(f"/admin-api/components/{component_id}", headers=HEADERS)
        assert after.status_code == 200, after.text
        assert after.json()["allocations"] == [{"location_id": "pack-shelf", "quantity": 20}]
        assert after.json()["quantity"] == 20


def test_manual_reclassification_preserves_physical_stock_and_transfer_history(tmp_path: Path, monkeypatch) -> None:
    with _client(tmp_path, monkeypatch) as client:
        component_id = "reclassified"
        initial = _component(component_id, "PHYSICAL-STOCK") | {
            "location": "A",
            "allocations": [{"location_id": "A", "quantity": 20}],
        }
        initial_push = client.post("/sync/push", headers=HEADERS, json={
            "device_id": "warehouse-device", "inventory_protocol": 1, "components": [initial],
            "storage_locations": [
                {"id": code, "name": name, "updated_at": initial["updated_at"], "deleted": False}
                for code, name in (("A", "Drawer A"), ("B", "Drawer B"))
            ],
        })
        assert initial_push.status_code == 200, initial_push.text
        movement_time = "2026-06-01T00:01:00Z"
        allocations = [{"location_id": "A", "quantity": 13}, {"location_id": "B", "quantity": 7}]
        transfer_push = client.post("/sync/push", headers=HEADERS, json={
            "device_id": "warehouse-device", "inventory_protocol": 1,
            "components": [initial | {"updated_at": movement_time, "base_updated_at": initial["updated_at"], "allocations": allocations}],
            "stock_movements": [{
                "id": "warehouse-move", "component_id": component_id, "movement_type": "transfer",
                "quantity": 7, "reason": "Move to Drawer B", "happened_at": movement_time, "updated_at": movement_time,
                "location_id": "A", "destination_location_id": "B",
            }],
        })
        assert transfer_push.status_code == 200, transfer_push.text
        before = client.get("/sync/pull", headers=HEADERS).json()
        created = client.post("/admin-api/inventory/groups", headers=HEADERS, json={
            "id": "alternate-package", "inventory_type": "component", "parent_id": "lcsc-root-resistor",
            "name": "0805", "source": "custom",
        })
        assert created.status_code == 201, created.text
        assigned = client.put(f"/admin-api/inventory/components/{component_id}/assignment",
                              headers=HEADERS, json={"group_id": "alternate-package"})
        assert assigned.status_code == 200, assigned.text

        incremental = client.get(f"/sync/pull?cursor={before['sync_cursor']}", headers=HEADERS)
        assert incremental.status_code == 200, incremental.text
        component = incremental.json()["components"][0]
        assert (component["package_name"], component["location"], component["quantity"]) == ("0805", "A", 20)
        assert component["allocations"] == allocations
        assert incremental.json()["stock_movements"] == []
        full = client.get("/sync/pull", headers=HEADERS)
        assert full.status_code == 200, full.text
        assert full.json()["stock_movements"] == before["stock_movements"]
        assert {row["id"]: row["name"] for row in full.json()["storage_locations"] if row["id"] in {"A", "B"}} == {
            "A": "Drawer A", "B": "Drawer B",
        }


def test_parts_location_group_rejects_children_and_reparenting(tmp_path: Path, monkeypatch) -> None:
    with _client(tmp_path, monkeypatch) as client:
        parts_loc = client.post("/admin-api/inventory/groups", headers=HEADERS, json={
            "id": "parts-loc-a",
            "inventory_type": "misc",
            "parent_id": "misc-warehouse-root",
            "name": "货架 A (A)",
            "source": "custom",
            "source_key": "parts-location:A",
        })
        assert parts_loc.status_code == 201, parts_loc.text
        parts_loc_body = parts_loc.json()

        # Creating a child under a parts-location:* group must be rejected.
        child_attempt = client.post("/admin-api/inventory/groups", headers=HEADERS, json={
            "id": "parts-loc-a-child",
            "inventory_type": "misc",
            "parent_id": "parts-loc-a",
            "name": "非法子分类",
            "source": "custom",
        })
        assert child_attempt.status_code == 422

        # Creating a normal top-level misc category and trying to move it under parts-loc-a must fail.
        normal_area = client.post("/admin-api/inventory/groups", headers=HEADERS, json={
            "id": "misc-area-normal",
            "inventory_type": "misc",
            "parent_id": "misc-warehouse-root",
            "name": "常用紧固件",
            "source": "custom",
        })
        assert normal_area.status_code == 201, normal_area.text
        reparent_into_parts_loc = client.put("/admin-api/inventory/groups/misc-area-normal", headers=HEADERS, json={
            "name": "常用紧固件",
            "parent_id": "parts-loc-a",
            "expected_updated_at": normal_area.json()["updated_at"],
        })
        assert reparent_into_parts_loc.status_code == 422

        # Moving a parts-location:* node away from misc-warehouse-root must be rejected.
        reparent_parts_loc = client.put("/admin-api/inventory/groups/parts-loc-a", headers=HEADERS, json={
            "name": "货架 A (A)",
            "parent_id": "misc-area-normal",
            "expected_updated_at": parts_loc_body["updated_at"],
        })
        assert reparent_parts_loc.status_code == 422

        # Renaming a parts-location:* node while keeping parent_id=misc-warehouse-root succeeds.
        renamed = client.put("/admin-api/inventory/groups/parts-loc-a", headers=HEADERS, json={
            "name": "货架 A1 (A)",
            "parent_id": "misc-warehouse-root",
            "expected_updated_at": parts_loc_body["updated_at"],
        })
        assert renamed.status_code == 200, renamed.text
        assert renamed.json()["name"] == "货架 A1 (A)"


def test_migrated_misc_movement_exposes_transfer_display_type_and_source_location(tmp_path: Path, monkeypatch) -> None:
    with _client(tmp_path, monkeypatch) as client:
        now = "2026-12-20T00:00:00Z"
        pushed = client.post("/sync/push", headers=HEADERS, json={
            "device_id": "migration-device",
            "inventory_protocol": 1,
            "typed_inventory_protocol": 1,
            "storage_locations": [
                {"id": "SHELF-A", "name": "工作台 A 架", "updated_at": now, "deleted": False},
            ],
            "inventory_groups": [
                {
                    "id": "parts-loc-shelf-a",
                    "inventory_type": "misc",
                    "parent_id": "misc-warehouse-root",
                    "name": "工作台 A 架 (SHELF-A)",
                    "source": "custom",
                    "source_key": "parts-location:SHELF-A",
                    "sort_order": 0,
                    "updated_at": now,
                    "deleted": False,
                },
            ],
            "misc_inventory": [
                {
                    "id": "part-migrated-1",
                    "sku": "M3-NUT",
                    "name": "M3 螺母",
                    "description": "304 不锈钢",
                    "image_url": None,
                    "group_id": "parts-loc-shelf-a",
                    "unit": "件",
                    "quantity": 25,
                    "min_stock": 0,
                    "updated_at": now,
                    "deleted": False,
                },
            ],
            "typed_inventory_movements": [
                {
                    "id": "move-migrated-1",
                    "inventory_type": "misc",
                    "item_id": "part-migrated-1",
                    "movement_type": "adjustment",
                    "quantity": "20",
                    "unit": "件",
                    "reason": "库存迁移",
                    "note": "工作台 A 架 (SHELF-A) · comp-1",
                    "source_group_id": "SHELF-A",
                    "destination_group_id": "parts-loc-shelf-a",
                    "happened_at": now,
                    "updated_at": now,
                    "deleted": False,
                },
                {
                    "id": "move-normal-adj",
                    "inventory_type": "misc",
                    "item_id": "part-migrated-1",
                    "movement_type": "adjustment",
                    "quantity": "5",
                    "unit": "件",
                    "reason": "盘点修正",
                    "note": None,
                    "source_group_id": "parts-loc-shelf-a",
                    "destination_group_id": "parts-loc-shelf-a",
                    "happened_at": now,
                    "updated_at": now,
                    "deleted": False,
                },
            ],
        })
        assert pushed.status_code == 200, pushed.text

        movements = client.get("/admin-api/inventory/movements?inventory_type=misc", headers=HEADERS)
        assert movements.status_code == 200, movements.text
        by_id = {entry["id"]: entry for entry in movements.json()["items"]}
        assert by_id["move-migrated-1"]["movement_type"] == "adjustment"
        assert by_id["move-migrated-1"]["display_movement_type"] == "transfer"
        assert by_id["move-migrated-1"]["source_location_name"] == "工作台 A 架"
        assert by_id["move-normal-adj"]["movement_type"] == "adjustment"
        assert by_id["move-normal-adj"].get("display_movement_type") is None
        assert by_id["move-normal-adj"].get("source_location_name") is None
