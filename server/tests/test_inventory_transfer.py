from __future__ import annotations

from io import BytesIO
import json
from zipfile import ZipFile, ZIP_DEFLATED
from hashlib import sha256

import pytest
from fastapi.testclient import TestClient

from app.config import get_settings
from app.main import create_app
from app.pack_backup import TABLES

HEADERS = {"Authorization": "Bearer directional-test-token"}


@pytest.fixture
def client(tmp_path, monkeypatch):
    monkeypatch.setenv("API_TOKEN", "directional-test-token")
    monkeypatch.setenv("DATABASE_PATH", str(tmp_path / "inventory.db"))
    monkeypatch.setenv("MQTT_ENABLED", "false")
    # Native synchronization must not depend on the Web write preference.
    monkeypatch.setenv("WEB_INVENTORY_ENABLED", "false")
    get_settings.cache_clear()
    with TestClient(create_app()) as value:
        yield value
    get_settings.cache_clear()


def pack(photos=None, *, omit=(), **rows):
    output = BytesIO()
    manifest = {"format": "component-vault-pack", "format_version": 1, "tables": {}, "photos": []}
    with ZipFile(output, "w", ZIP_DEFLATED) as archive:
        for table in TABLES:
            if table in omit:
                continue
            encoded = json.dumps(rows.get(table, []), ensure_ascii=False).encode()
            archive.writestr(f"data/{table}.json", encoded)
            manifest["tables"][table] = {"count": len(rows.get(table, [])), "sha256": sha256(encoded).hexdigest()}
        for key, payload in (photos or {}).items():
            archive.writestr(f"resources/photos/{key}", payload)
            manifest["photos"].append({"key": key, "size_bytes": len(payload), "sha256": sha256(payload).hexdigest()})
        archive.writestr("manifest.json", json.dumps(manifest))
    return output.getvalue()


def component(key, quantity=4, updated_at="2026-06-01T00:00:00Z"):
    return {"id": key, "sku": key.upper(), "name": key, "category": "Resistor", "package_name": "0603",
            "location": "package-0603", "quantity": quantity, "min_stock": 1, "updated_at": updated_at,
            "deleted": False, "base_updated_at": None}


def upload(client, content, mode="merge", expected=None, headers=HEADERS):
    expected = expected or client.get("/sync/inventory/state", headers=headers).json()["revision"]
    return client.post(f"/sync/inventory/snapshot?mode={mode}&expected_revision={expected}", headers=headers,
                       files={"file": ("inventory.pack", content, "application/octet-stream")})


def test_fresh_server_has_no_stock_or_movements(client):
    state = client.get("/sync/inventory/state", headers=HEADERS).json()
    assert state["has_data"] is False
    assert all(value == 0 for value in state["counts"].values())
    # Classifications are allowed; they are not inventory records.
    assert client.get("/sync/pull", headers=HEADERS).json()["inventory_groups"]


def test_native_push_without_web_editing_and_android_only_column(client):
    result = upload(client, pack(components=[component("android")]))
    assert result.status_code == 200, result.text
    pulled = client.get("/sync/pull", headers=HEADERS).json()
    assert pulled["components"][0]["quantity"] == 4
    assert result.json()["component_versions"]["android"]


def test_merge_keeps_unique_rows_and_newer_destination(client):
    assert upload(client, pack(components=[component("a", 6, "2026-06-03 00:00:00"), component("b")])).status_code == 200
    assert upload(client, pack(components=[component("a", 1), component("c")])).status_code == 200
    records = {row["id"]: row for row in client.get("/sync/pull", headers=HEADERS).json()["components"]}
    assert set(records) == {"a", "b", "c"}
    assert records["a"]["quantity"] == 6


def test_replace_removes_omitted_stock_and_preserves_accounts(client):
    user = client.post("/admin-api/accounts", headers=HEADERS, json={"name": "Keep account"}).json()
    assert upload(client, pack(components=[component("a"), component("b")])).status_code == 200
    result = upload(client, pack(components=[component("a", 2)]), "replace")
    assert result.status_code == 200, result.text
    rows = {row["id"]: row for row in client.get("/sync/pull", headers=HEADERS).json()["components"]}
    assert rows["a"]["quantity"] == 2 and rows["b"]["deleted"]
    assert any(account["account_id"] == user["account_id"] for account in client.get("/admin-api/accounts", headers=HEADERS).json())


def test_changed_destination_rejects_stale_confirmation(client):
    reviewed = client.get("/sync/inventory/state", headers=HEADERS).json()["revision"]
    assert upload(client, pack(components=[component("new")])).status_code == 200
    result = upload(client, pack(), "replace", expected=reviewed)
    assert result.status_code == 409
    assert client.get("/sync/pull", headers=HEADERS).json()["components"][0]["deleted"] is False


def test_pull_is_read_only_and_excludes_bom(client):
    assert upload(client, pack(components=[component("a")])).status_code == 200
    before = client.get("/sync/inventory/state", headers=HEADERS).json()
    result = client.get("/sync/inventory/snapshot", headers=HEADERS)
    assert result.status_code == 200
    with ZipFile(BytesIO(result.content)) as archive:
        assert json.loads(archive.read("data/bom_presets.json")) == []
        assert json.loads(archive.read("data/components.json"))[0]["id"] == "a"
    assert client.get("/sync/inventory/state", headers=HEADERS).json() == before


def test_transfer_is_account_scoped_and_permission_checked(client):
    assert client.put("/admin-api/accounts/warehouse-access", headers=HEADERS, json={"shared": False}).status_code == 200
    user = client.post("/admin-api/accounts", headers=HEADERS, json={
        "name": "Limited", "permissions": ["inventory.read", "inventory.write"],
    }).json()
    headers = {"Authorization": "Bearer " + user["api_token"], "X-Component-Vault-Account-Id": user["account_id"]}
    assert upload(client, pack(components=[component("private")]), headers=headers).status_code == 200
    assert client.get("/sync/inventory/state", headers=HEADERS).json()["has_data"] is False
    assert upload(client, pack(), "replace", headers=headers).status_code == 403
    mismatched = {**headers, "X-Component-Vault-Account-Id": "admin"}
    assert client.get("/sync/inventory/snapshot", headers=mismatched).status_code == 403
    no_account = {"Authorization": headers["Authorization"]}
    assert client.get("/sync/inventory/state", headers=no_account).status_code == 409


def test_missing_revision_or_corrupt_pack_cannot_mutate_inventory(client):
    assert client.post("/sync/inventory/snapshot?mode=replace", headers=HEADERS,
                       files={"file": ("bad.pack", b"bad")}).status_code == 422
    assert upload(client, b"bad").status_code == 422
    assert client.get("/sync/inventory/state", headers=HEADERS).json()["has_data"] is False


def test_inventory_overwrite_does_not_change_bom_presets(client):
    from app.config import get_settings
    from app.database import _connect
    db = _connect(get_settings().database_path)
    with db:
        db.execute("INSERT INTO bom_presets(id,name,updated_at,deleted,content_json) VALUES('keep','Keep','2026-06-01T00:00:00Z',0,'{}')")
    db.close()
    result = upload(client, pack(), "replace")
    assert result.status_code == 200, result.text
    db = _connect(get_settings().database_path)
    assert db.execute("SELECT deleted,content_json FROM bom_presets WHERE id='keep'").fetchone()["deleted"] == 0
    db.close()


def test_parts_photo_export_uses_image_field_even_with_description(client):
    from app.config import get_settings
    from app.database import _connect
    from app.pack_backup import build_pack
    from pathlib import Path
    db = _connect(get_settings().database_path)
    from test_photos import PNG
    payload = PNG
    key = sha256(payload).hexdigest() + ".png"
    with db:
        db.execute("INSERT INTO misc_inventory(id,name,description,image_url,unit,quantity,min_stock,updated_at) VALUES('p','Part','Text description',?,'pcs',1,0,'2026-06-01T00:00:00Z')",
                   ("本地图片：" + key,))
    folder = Path(get_settings().database_path + ".photos")
    folder.mkdir()
    (folder / key).write_bytes(payload)
    with ZipFile(BytesIO(build_pack(db, inventory_only=True))) as archive:
        assert archive.read("resources/photos/" + key) == payload
    db.close()


def test_merge_validates_final_active_skus_and_rolls_back_conflicts(client):
    first = component("a")
    second = component("b")
    assert upload(client, pack(components=[first, second])).status_code == 200
    # Use the same component IDs in reversed SKU ownership, then retire one and
    # hand its SKU to a new ID. Both snapshots have a valid final index.
    swapped = [{**first, "sku": "B"}, {**second, "sku": "A"}]
    assert upload(client, pack(components=swapped), "replace").status_code == 200
    current = "2099-01-02T00:00:00Z"
    handoff = [{**first, "sku": "B", "updated_at": current, "deleted": True},
               {**component("c"), "sku": "B", "updated_at": current}]
    assert upload(client, pack(components=handoff)).status_code == 200
    before = client.get("/sync/inventory/state", headers=HEADERS).json()
    # An older tombstone cannot release the current owner's SKU.
    rejected = [{**handoff[1], "deleted": True, "updated_at": "2026-01-01T00:00:00Z"},
                {**component("distinct"), "sku": "B"}]
    assert upload(client, pack(components=rejected)).status_code == 422
    assert client.get("/sync/inventory/state", headers=HEADERS).json() == before


def test_merge_replaces_allocation_set_only_for_accepted_component(client):
    from app.database import _connect

    # Android does not export the server-only inventory_managed column.
    live = component("a", 9)
    package = {"id": live["location"], "name": "0603", "updated_at": live["updated_at"], "deleted": False}
    allocation = {"component_id": "a", "location_id": package["id"], "quantity": 9}
    assert upload(client, pack(components=[live], storage_locations=[package],
                               component_allocations=[allocation])).status_code == 200
    db = _connect(get_settings().database_path)
    try:
        assert db.execute("SELECT inventory_managed FROM components WHERE id='a'").fetchone()[0] == 1
        pulled = client.get("/sync/pull", headers=HEADERS).json()["components"][0]
        assert pulled["allocations"] == [{"location_id": package["id"], "quantity": 9}]
        newer = {**live, "quantity": 0, "updated_at": "2099-01-01T00:00:00Z"}
        stale = {**newer, "updated_at": "2000-01-01T00:00:00Z"}
        assert upload(client, pack(components=[stale])).status_code == 200
        wrong_total = pack(components=[{**newer, "quantity": 8}], component_allocations=[allocation])
        assert upload(client, wrong_total).status_code == 422
        legacy = pack(components=[live], omit=["component_allocations"])
        assert upload(client, legacy).status_code == 200
        assert upload(client, legacy, "replace").status_code == 422
        assert upload(client, pack(components=[newer], omit=["component_allocations"])).status_code == 422
        assert db.execute("SELECT quantity FROM component_allocations WHERE component_id='a'").fetchone()[0] == 9
        assert upload(client, pack(components=[newer])).status_code == 200
        assert db.execute("SELECT 1 FROM component_allocations WHERE component_id='a'").fetchone() is None
    finally:
        db.close()


def test_replace_keeps_inventory_if_photo_resource_is_invalid_or_cannot_be_written(client, monkeypatch):
    from app import pack_backup
    from test_photos import PNG

    assert upload(client, pack(components=[component("keep")])).status_code == 200
    before = client.get("/sync/inventory/state", headers=HEADERS).json()
    digest = sha256(PNG).hexdigest()
    assert upload(client, pack(photos={digest + ".jpg": PNG}), "replace").status_code == 422

    def fail_write(*args):
        raise OSError("injected photo write failure")

    monkeypatch.setattr(pack_backup, "_restore_photos", fail_write)
    assert upload(client, pack(photos={digest + ".png": PNG}), "replace").status_code == 507
    assert client.get("/sync/inventory/state", headers=HEADERS).json() == before


def test_replace_reuses_a_valid_original_without_opening_a_write_file(client, monkeypatch):
    from app import pack_backup
    from app.photos import photo_directory
    from test_photos import PNG

    key = sha256(PNG).hexdigest() + ".png"
    directory = photo_directory(get_settings().database_path)
    directory.mkdir()
    (directory / key).write_bytes(PNG)

    def fail_temporary_file(*args, **kwargs):
        raise OSError("no new files allowed")

    monkeypatch.setattr(pack_backup.tempfile, "mkstemp", fail_temporary_file)
    result = upload(client, pack(photos={key: PNG}), "replace")
    assert result.status_code == 200, result.text
    assert result.json()["restored_photos"] == 1
