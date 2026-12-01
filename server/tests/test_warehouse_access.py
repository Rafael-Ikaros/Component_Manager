from io import BytesIO
from zipfile import ZipFile

from fastapi.testclient import TestClient
import pytest

from app.config import get_settings
from app.main import create_app

ADMIN = {"Authorization": "Bearer warehouse-test", "X-Component-Vault-Account-Id": "admin"}
PATH = "/admin-api/accounts/warehouse-access"


@pytest.fixture
def client(tmp_path, monkeypatch):
    monkeypatch.setenv("API_TOKEN", "warehouse-test")
    monkeypatch.setenv("DATABASE_PATH", str(tmp_path / "inventory.db"))
    monkeypatch.setenv("MQTT_ENABLED", "false")
    monkeypatch.setenv("WEB_INVENTORY_ENABLED", "true")
    get_settings.cache_clear()
    with TestClient(create_app()) as value:
        yield value
    get_settings.cache_clear()


def account(client, name, permissions=None):
    draft = {"name": name}
    if permissions is not None:
        draft["permissions"] = permissions
    response = client.post("/admin-api/accounts", headers=ADMIN, json=draft)
    assert response.status_code == 201, response.text
    value = response.json()
    return value, {"Authorization": "Bearer " + value["api_token"],
                   "X-Component-Vault-Account-Id": value["account_id"]}


def push(client, headers, identifier, quantity=1):
    response = client.post("/sync/push", headers=headers, json={"device_id": "shared-test", "components": [{
        "id": identifier, "sku": identifier, "name": identifier, "category": "Test", "package_name": "SMD",
        "location": "", "quantity": quantity, "min_stock": 0,
        "updated_at": "2026-12-01T00:00:00Z", "deleted": False,
    }]})
    assert response.status_code == 200, response.text


def ids(client, headers):
    return {row["id"] for row in client.get("/sync/pull", headers=headers).json()["components"] if not row["deleted"]}


def test_default_shared_inventory_respects_permissions_and_account_binding(client):
    assert client.get(PATH, headers=ADMIN).json() == {"shared": True, "generation": 0}
    alice, first = account(client, "Alice")
    _, second = account(client, "Bob")
    _, viewer = account(client, "Reader", ["inventory.read"])
    push(client, first, "shared-part", 7)
    for headers in (ADMIN, first, second, viewer):
        assert ids(client, headers) == {"shared-part"}
        assert client.get("/admin-api/components/shared-part", headers=headers).json()["quantity"] == 7
    assert client.put(PATH, headers=first, json={"shared": False}).status_code == 403
    assert client.get(PATH, headers=viewer).status_code == 403
    assert client.post("/sync/push", headers=viewer, json={"device_id": "forbidden"}).status_code == 403
    assert client.get("/sync/pull", headers=first | {"X-Component-Vault-Account-Id": "admin"}).status_code == 403
    assert client.delete("/admin-api/accounts/" + alice["account_id"], headers=ADMIN).status_code == 200
    assert ids(client, second) == {"shared-part"}


def test_switch_preserves_independent_warehouses_sessions_and_persists(client):
    _, first = account(client, "Alice")
    _, second = account(client, "Bob")
    push(client, ADMIN, "shared")
    assert client.put(PATH, headers=ADMIN, json={"shared": False}).status_code == 200
    push(client, first, "alice-only")
    push(client, second, "bob-only")
    assert ids(client, first) == {"alice-only"}
    assert ids(client, second) == {"bob-only"}
    assert ids(client, ADMIN) == {"shared"}
    assert client.post("/auth/session", json={"api_key": first["Authorization"].removeprefix("Bearer ")}).status_code == 200
    assert client.get("/admin-api/components/alice-only").status_code == 200
    assert client.put(PATH, headers=ADMIN, json={"shared": True}).status_code == 200
    assert client.get("/admin-api/components/shared").status_code == 200
    assert client.get("/admin-api/components/alice-only").status_code == 404
    assert ids(client, first) == ids(client, second) == {"shared"}
    assert client.put(PATH, headers=ADMIN, json={"shared": False}).status_code == 200
    with TestClient(create_app()) as restarted:
        assert restarted.get(PATH, headers=ADMIN).json()["shared"] is False
        assert ids(restarted, first) == {"alice-only"}
        assert ids(restarted, second) == {"bob-only"}


def test_switch_invalidates_pending_upload_even_after_return_to_same_mode(client):
    _, headers = account(client, "Alice")
    revision = client.get("/sync/inventory/state", headers=headers).json()["revision"]
    scope = client.get("/auth/me", headers=headers).json()["inventory_scope"]
    snapshot = client.get("/sync/inventory/snapshot", headers=headers).content
    with ZipFile(BytesIO(snapshot)) as archive:
        assert "manifest.json" in archive.namelist()
    for shared in (False, True):
        assert client.put(PATH, headers=ADMIN, json={"shared": shared}).status_code == 200
    result = client.post("/sync/inventory/snapshot?mode=merge&expected_revision=" + revision,
                         headers=headers, files={"file": ("stock.pack", snapshot)})
    assert result.status_code == 409, result.text
    assert client.get("/sync/inventory/snapshot", params={"expected_scope": scope}, headers=headers).status_code == 409
    assert ids(client, headers) == set()


def test_shared_photos_are_not_removed_with_account(client):
    from hashlib import sha256
    alice, headers = account(client, "Alice")
    payload = b"\x89PNG\r\n\x1a\nshared-photo"
    key = sha256(payload).hexdigest() + ".png"
    result = client.post("/sync/push", headers=headers, json={"device_id": "parts", "typed_inventory_protocol": 1,
        "misc_inventory": [{"id": "part", "name": "Part", "image_url": "本地图片：" + key,
                            "unit": "pcs", "quantity": 1, "min_stock": 0, "updated_at": "2026-12-01T00:00:00Z"}]})
    assert result.status_code == 200, result.text
    assert client.put("/sync/photos/" + key, headers=headers | {"Content-Type": "image/png"}, content=payload).status_code == 200
    assert client.delete("/admin-api/accounts/" + alice["account_id"], headers=ADMIN).status_code == 200
    assert client.get("/admin-api/component-photos/" + key, headers=ADMIN).content == payload


@pytest.mark.parametrize("shared", [True, False])
def test_switch_during_upload_rejects_stale_authenticated_destination(client, shared):
    from app.accounts import authenticate, set_warehouse_access
    from app.auth import require_token
    assert client.put(PATH, headers=ADMIN, json={"shared": shared}).status_code == 200
    _, headers = account(client, "Alice", ["inventory.read", "inventory.write", "inventory.delete"])
    push(client, headers, "keep")
    revision = client.get("/sync/inventory/state", headers=headers).json()["revision"]
    payload = client.get("/sync/inventory/snapshot", headers=headers).content
    stale = authenticate(get_settings(), headers["Authorization"].removeprefix("Bearer "))
    # Simulate authentication before an administrator switches the mode while
    # this request is still reading its uploaded body.
    set_warehouse_access(get_settings(), not shared)
    client.app.dependency_overrides[require_token] = lambda: stale
    try:
        result = client.post("/sync/inventory/snapshot?mode=replace&expected_revision=" + revision,
                             headers=headers, files={"file": ("stale.pack", payload)})
        assert result.status_code == 409, result.text
    finally:
        client.app.dependency_overrides.pop(require_token)
    assert client.put(PATH, headers=ADMIN, json={"shared": shared}).status_code == 200
    assert ids(client, headers) == {"keep"}
