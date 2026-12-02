from __future__ import annotations

from pathlib import Path
import sqlite3

from fastapi.testclient import TestClient

from app.config import get_settings
from app.accounts import ALL_PERMISSIONS, authenticate
from app.database import init_db
from app.main import create_app


ADMIN = {"Authorization": "Bearer account-admin-test"}


def _headers(token: str, account_id: str | None = None) -> dict[str, str]:
    headers = {"Authorization": f"Bearer {token}"}
    if account_id:
        headers["X-Component-Vault-Account-Id"] = account_id
    return headers


def _component(quantity: int) -> dict[str, object]:
    return {
        "id": "same-id", "sku": "SAME-SKU", "name": "Part", "category": "Test",
        "package_name": "SMD", "location": "Shelf", "quantity": quantity,
        "min_stock": 1, "updated_at": "2026-05-07T06:00:00Z", "deleted": False,
    }


def test_accounts_isolate_sync_and_web_inventory(tmp_path: Path, monkeypatch) -> None:
    monkeypatch.setenv("API_TOKEN", "account-admin-test")
    monkeypatch.setenv("DATABASE_PATH", str(tmp_path / "inventory.db"))
    monkeypatch.setenv("WEB_INVENTORY_ENABLED", "true")
    monkeypatch.setenv("MQTT_ENABLED", "false")
    get_settings.cache_clear()
    with TestClient(create_app()) as client:
        assert client.put("/admin-api/accounts/warehouse-access", headers=ADMIN, json={"shared": False}).status_code == 200
        admin_identity = client.get("/auth/me", headers=ADMIN).json()
        assert admin_identity["account_id"] == "admin"
        first = client.post("/admin-api/accounts", headers=ADMIN, json={"name": "Alice"})
        second = client.post("/admin-api/accounts", headers=ADMIN, json={
            "name": "Bob", "permissions": ["inventory.read", "inventory.write", "inventory.delete"],
        })
        assert first.status_code == second.status_code == 201
        alice, bob = first.json(), second.json()
        assert alice["account_id"] != bob["account_id"]
        alice_identity = client.get("/auth/me", headers=_headers(alice["api_token"])).json()
        assert alice_identity["server_id"] == admin_identity["server_id"]
        assert alice_identity["account_id"] == alice["account_id"]
        assert alice_identity["name"] == "Alice"
        assert alice_identity["username"] == "Alice"
        assert alice_identity["role"] == "user"
        assert "inventory.read" in alice_identity["permissions"]
        assert client.get("/admin-api/accounts", headers=_headers(alice["api_token"])).status_code == 403
        assert client.post("/admin-api/accounts", headers=_headers(alice["api_token"]), json={"name": "Eve"}).status_code == 403
        assert client.patch(f"/admin-api/accounts/{bob['account_id']}", headers=_headers(alice["api_token"]), json={"active": False}).status_code == 403
        assert client.get("/setup/config", headers=_headers(alice["api_token"])).status_code == 401
        assert client.get("/setup/logs", headers=_headers(alice["api_token"])).status_code == 401
        assert client.get("/admin-api/mqtt/config", headers=_headers(alice["api_token"])).status_code == 403
        assert client.get("/sync/pull", headers=_headers(alice["api_token"])).status_code == 409
        assert client.post("/sync/push", headers=_headers(alice["api_token"]), json={"device_id": "test"}).status_code == 409
        assert client.get("/sync/pull", headers=_headers(alice["api_token"], bob["account_id"])).status_code == 403

        for account, quantity in ((alice, 2), (bob, 9)):
            response = client.post(
                "/sync/push", headers=_headers(account["api_token"], account["account_id"]),
                json={"device_id": "test", "components": [_component(quantity)]},
            )
            assert response.status_code == 200, response.text
        for account, quantity in ((alice, 2), (bob, 9)):
            headers = _headers(account["api_token"], account["account_id"])
            pulled = client.get("/sync/pull", headers=headers).json()
            assert pulled["components"][0]["quantity"] == quantity
            assert pulled["sync_cursor"] == 1
            detail = client.get("/admin-api/components/same-id", headers=headers).json()
            assert detail["quantity"] == quantity
            dashboard = client.get("/admin-api/dashboard", headers=headers).json()
            assert dashboard["metrics"]["total_units"] == quantity
            settings = client.get("/admin-api/settings", headers=headers).json()
            assert "Database path" not in str(settings)
            location = client.post(
                "/admin-api/storage-locations", headers=headers,
                json={"request_id": "same-location-request", "id": "A", "name": "Shelf A"},
            )
            assert location.status_code == 201, location.text
            created = client.post(
                "/admin-api/components", headers=headers,
                json={
                    "request_id": "same-component-request", "sku": "WEB-SKU",
                    "name": "Web part", "category": "Test", "package_name": "SMD",
                    "min_stock": 1, "location_id": "A",
                },
            )
            assert created.status_code == 201, created.text
        alice_headers = _headers(alice["api_token"], alice["account_id"])
        bob_headers = _headers(bob["api_token"], bob["account_id"])
        unique = _component(7) | {"id": "alice-only", "sku": "ALICE-ONLY"}
        assert client.post(
            "/sync/push", headers=alice_headers,
            json={"device_id": "test", "components": [unique]},
        ).status_code == 200
        assert client.get("/admin-api/components/alice-only", headers=bob_headers).status_code == 404
        guessed_update = {
            "request_id": "guess-alice-id", "expected_updated_at": unique["updated_at"],
            "sku": "ALICE-ONLY", "name": "Changed", "category": "Test",
            "package_name": "SMD", "description": "", "min_stock": 1,
        }
        assert client.put(
            "/admin-api/components/alice-only", headers=bob_headers, json=guessed_update,
        ).status_code == 404
        assert client.request(
            "DELETE", "/admin-api/components/alice-only", headers=bob_headers,
            json={
                "request_id": "guess-delete-id",
                "expected_updated_at": unique["updated_at"],
            },
        ).status_code == 404
        assert client.get("/admin-api/components/alice-only", headers=alice_headers).json()["name"] == "Part"
        assert client.get("/sync/pull", headers=ADMIN).json()["components"] == []
        assert client.get("/admin-api/components/same-id", headers=ADMIN).status_code == 404

        rotated = client.post(f"/admin-api/accounts/{alice['account_id']}/rotate-key", headers=ADMIN)
        assert rotated.status_code == 200
        assert client.get("/auth/me", headers=_headers(alice["api_token"])).status_code == 401
        new_token = rotated.json()["api_token"]
        assert client.get("/auth/me", headers=_headers(new_token)).status_code == 200
        disabled = client.patch(
            f"/admin-api/accounts/{alice['account_id']}", headers=ADMIN, json={"active": False},
        )
        assert disabled.status_code == 200
        assert client.get("/auth/me", headers=_headers(new_token)).status_code == 401
        assert client.get("/auth/me", headers=ADMIN).status_code == 200
    with TestClient(create_app()) as restarted:
        assert restarted.get("/auth/me", headers=_headers(bob["api_token"])).status_code == 200
        pulled = restarted.get(
            "/sync/pull", headers=_headers(bob["api_token"], bob["account_id"]),
        ).json()
        native_component = next(item for item in pulled["components"] if item["id"] == "same-id")
        assert (native_component["quantity"], native_component["location"], native_component["allocations"]) == (
            9, "Shelf", None,
        )
        web_component = next(item for item in pulled["components"] if item["sku"] == "WEB-SKU")
        assert web_component["location"] == "A"
        assert web_component["allocations"] == [{"location_id": "A", "quantity": 0}]
        assert restarted.get("/auth/me", headers=_headers(new_token)).status_code == 401
    get_settings.cache_clear()


def test_non_ascii_token_returns_unauthorized_not_server_error(tmp_path: Path, monkeypatch) -> None:
    monkeypatch.setenv("API_TOKEN", "account-admin-test")
    monkeypatch.setenv("DATABASE_PATH", str(tmp_path / "inventory.db"))
    get_settings.cache_clear()
    with TestClient(create_app()) as client:
        assert authenticate(get_settings(), "é") is None
    get_settings.cache_clear()


def test_missing_account_database_never_recreated(tmp_path: Path, monkeypatch) -> None:
    monkeypatch.setenv("API_TOKEN", "account-admin-test")
    monkeypatch.setenv("DATABASE_PATH", str(tmp_path / "inventory.db"))
    get_settings.cache_clear()
    with TestClient(create_app()) as client:
        assert client.put("/admin-api/accounts/warehouse-access", headers=ADMIN, json={"shared": False}).status_code == 200
        created = client.post("/admin-api/accounts", headers=ADMIN, json={"name": "Alice"}).json()
    user_path = tmp_path / "users" / f"{created['account_id']}.db"
    user_path.unlink()
    with TestClient(create_app()) as restarted:
        assert restarted.get("/auth/me", headers=ADMIN).status_code == 200
        response = restarted.get("/auth/me", headers=_headers(created["api_token"]))
        assert response.status_code == 503
        assert "restore" in response.json()["detail"]
        assert not user_path.exists()
    get_settings.cache_clear()


def test_legacy_admin_data_and_duplicate_name_preserve_user_data(tmp_path: Path, monkeypatch) -> None:
    monkeypatch.setenv("API_TOKEN", "account-admin-test")
    monkeypatch.setenv("DATABASE_PATH", str(tmp_path / "inventory.db"))
    get_settings.cache_clear()
    settings = get_settings()
    init_db(settings, initialize_accounts=False)
    with sqlite3.connect(settings.database_path) as connection:
        connection.execute(
            "INSERT INTO components(id, sku, name, category, package_name, location, "
            "quantity, min_stock, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
            ("legacy", "LEGACY", "Old stock", "Test", "SMD", "Shelf", 11, 1, "2026-05-07T06:00:00Z"),
        )
    with TestClient(create_app()) as client:
        assert client.get("/admin-api/components/legacy", headers=ADMIN).json()["quantity"] == 11
        created = client.post("/admin-api/accounts", headers=ADMIN, json={"name": "Alice"}).json()
        headers = _headers(created["api_token"], created["account_id"])
        assert client.post(
            "/sync/push", headers=headers,
            json={"device_id": "test", "components": [_component(5)]},
        ).status_code == 200
        duplicate = client.post("/admin-api/accounts", headers=ADMIN, json={"name": "ALICE"})
        assert duplicate.status_code == 409
        assert client.get("/admin-api/components/same-id", headers=headers).json()["quantity"] == 5
        user_path = tmp_path / "users" / f"{created['account_id']}.db"
        assert user_path.is_file()
    get_settings.cache_clear()


def test_ordinary_writes_never_enqueue_admin_mqtt(tmp_path: Path, monkeypatch) -> None:
    from app.mqtt import MqttPublisher

    monkeypatch.setenv("API_TOKEN", "account-admin-test")
    monkeypatch.setenv("DATABASE_PATH", str(tmp_path / "inventory.db"))
    monkeypatch.setenv("WEB_INVENTORY_ENABLED", "true")
    monkeypatch.setenv("MQTT_ENABLED", "true")
    monkeypatch.setenv("MQTT_HOST", "localhost")
    monkeypatch.setattr(MqttPublisher, "start", lambda self: None)
    monkeypatch.setattr(MqttPublisher, "stop", lambda self: None)
    get_settings.cache_clear()
    with TestClient(create_app()) as client:
        created = client.post("/admin-api/accounts", headers=ADMIN, json={"name": "Alice"}).json()
        headers = _headers(created["api_token"], created["account_id"])
        assert client.post(
            "/sync/push", headers=headers,
            json={"device_id": "test", "components": [_component(5)]},
        ).status_code == 200
        assert client.post(
            "/admin-api/storage-locations", headers=headers,
            json={"request_id": "location-mqtt-request", "id": "A", "name": "Shelf A"},
        ).status_code == 201
        assert client.post(
            "/admin-api/components", headers=headers,
            json={"request_id": "component-mqtt-request", "sku": "WEB", "name": "Web part", "category": "Test", "package_name": "SMD", "min_stock": 1, "location_id": "A"},
        ).status_code == 201
    for path in (tmp_path / "inventory.db", tmp_path / "users" / f"{created['account_id']}.db"):
        with sqlite3.connect(path) as connection:
            assert connection.execute("SELECT COUNT(*) FROM mqtt_outbox").fetchone()[0] == 0
    get_settings.cache_clear()


def test_account_password_login_issues_revocable_device_token(tmp_path: Path, monkeypatch) -> None:
    monkeypatch.setenv("API_TOKEN", "account-admin-test")
    monkeypatch.setenv("DATABASE_PATH", str(tmp_path / "inventory.db"))
    monkeypatch.setenv("WEB_INVENTORY_ENABLED", "true")
    get_settings.cache_clear()
    password = "correct-horse-battery-staple"
    with TestClient(create_app()) as client:
        created = client.post("/admin-api/accounts", headers=ADMIN, json={
            "name": "Alice", "username": "alice", "password": password,
            "role": "operator", "permissions": ["inventory.read", "inventory.write"],
        })
        assert created.status_code == 201, created.text
        account = created.json()
        login = client.post("/auth/session", json={"username": "alice", "password": password})
        assert login.status_code == 200, login.text
        assert login.json()["identity"]["username"] == "alice"
        assert login.json()["identity"]["role"] == "operator"
        restored = client.get("/auth/session")
        assert restored.status_code == 200, restored.text
        assert restored.json()["identity"] == login.json()["identity"]
        assert restored.json()["identity"]["permissions"] == ["inventory.read", "inventory.write"]
        assert client.get("/admin-api/accounts").status_code == 403
        issued = client.post("/auth/device-token", json={
            "username": "alice", "password": password, "device_name": "Android test",
        })
        assert issued.status_code == 200, issued.text
        token = issued.json()["api_token"]
        assert token != account["api_token"]
        assert client.get("/auth/me", headers=_headers(token)).json()["username"] == "alice"
        reset = client.post(f"/admin-api/accounts/{account['account_id']}/reset-password", headers=ADMIN,
                            json={"password": "new-account-password-123"})
        assert reset.status_code == 200
        assert client.get("/auth/me", headers=_headers(token)).status_code == 401
        new_login = client.post("/auth/session", json={
            "username": "alice", "password": "new-account-password-123",
        })
        assert new_login.status_code == 200
    get_settings.cache_clear()


def test_account_permissions_are_enforced_and_deactivation_revokes_devices(tmp_path: Path, monkeypatch) -> None:
    monkeypatch.setenv("API_TOKEN", "account-admin-test")
    monkeypatch.setenv("DATABASE_PATH", str(tmp_path / "inventory.db"))
    monkeypatch.setenv("WEB_INVENTORY_ENABLED", "true")
    get_settings.cache_clear()
    password = "read-only-user-password"
    with TestClient(create_app()) as client:
        created = client.post("/admin-api/accounts", headers=ADMIN, json={
            "name": "Read Only", "username": "read_only", "password": password,
            "role": "viewer", "permissions": ["inventory.read"],
        })
        assert created.status_code == 201, created.text
        issued = client.post("/auth/device-token", json={
            "username": "read_only", "password": password, "device_name": "Read-only phone",
        })
        assert issued.status_code == 200, issued.text
        token = issued.json()["api_token"]
        headers = _headers(token)
        assert client.get("/admin-api/inventory/groups?inventory_type=component", headers=headers).status_code == 200
        forbidden = client.post("/admin-api/inventory/groups", headers=headers, json={
            "id": "unauthorized-group", "inventory_type": "component", "name": "Should not exist",
        })
        assert forbidden.status_code == 403
        assert client.get("/admin-api/accounts", headers=headers).status_code == 403
        account_id = created.json()["account_id"]
        disabled = client.patch(f"/admin-api/accounts/{account_id}", headers=ADMIN, json={"active": False})
        assert disabled.status_code == 200, disabled.text
        assert client.get("/auth/me", headers=headers).status_code == 401
        tokens = client.get(f"/admin-api/accounts/{account_id}/tokens", headers=ADMIN)
        assert tokens.status_code == 200
        assert all(item["active"] is False for item in tokens.json())
    get_settings.cache_clear()


def test_admin_password_login_and_setup_cookie_csrf(tmp_path: Path, monkeypatch) -> None:
    monkeypatch.setenv("DATABASE_PATH", str(tmp_path / "inventory.db"))
    monkeypatch.setenv("MQTT_ENABLED", "false")
    get_settings.cache_clear()
    with TestClient(create_app()) as client:
        configured = client.post("/setup/config", json={
            "api_token": "account-admin-test", "admin_username": "vaultadmin",
            "admin_password": "correct-horse-battery-staple",
            "admin_web_origins": [], "web_inventory_enabled": True,
        })
        assert configured.status_code == 200, configured.text
        login = client.post("/auth/session", json={
            "username": "vaultadmin", "password": "correct-horse-battery-staple",
        })
        assert login.status_code == 200, login.text
        identity = login.json()["identity"]
        assert identity["permissions"] == list(ALL_PERMISSIONS)
        restored = client.get("/auth/session")
        assert restored.status_code == 200, restored.text
        assert restored.json()["identity"] == identity
        assert client.get("/auth/me").json()["permissions"] == list(ALL_PERMISSIONS)
        csrf = login.json()["csrf_token"]
        assert client.get("/setup/config").status_code == 200
        changed = client.post("/setup/config", headers={"X-CSRF-Token": csrf}, json={
            "api_token": "", "admin_username": "vaultadmin",
            "admin_password": "another-admin-password-123",
            "admin_web_origins": [], "web_inventory_enabled": True,
        })
        assert changed.status_code == 200, changed.text
        assert client.get("/setup/config").status_code == 401
        assert client.post("/auth/session", json={
            "username": "vaultadmin", "password": "correct-horse-battery-staple",
        }).status_code == 401
        assert client.post("/auth/session", json={
            "username": "vaultadmin", "password": "another-admin-password-123",
        }).status_code == 200
    get_settings.cache_clear()


def test_admin_password_login_issues_individual_revocable_device_token(tmp_path: Path, monkeypatch) -> None:
    monkeypatch.setenv("DATABASE_PATH", str(tmp_path / "inventory.db"))
    monkeypatch.setenv("MQTT_ENABLED", "false")
    get_settings.cache_clear()
    with TestClient(create_app()) as client:
        configured = client.post("/setup/config", json={
            "api_token": "account-admin-test", "admin_username": "vaultadmin",
            "admin_password": "correct-horse-battery-staple",
            "admin_web_origins": [], "web_inventory_enabled": True,
        })
        assert configured.status_code == 200, configured.text
        browser_login = client.post("/auth/session", json={
            "username": "vaultadmin", "password": "correct-horse-battery-staple",
        })
        assert browser_login.status_code == 200, browser_login.text
        csrf = browser_login.json()["csrf_token"]
        issued = client.post("/auth/device-token", json={
            "username": "vaultadmin", "password": "correct-horse-battery-staple",
            "device_name": "Android administrator phone",
        })
        assert issued.status_code == 200, issued.text
        token = issued.json()["api_token"]
        assert issued.json()["administrator"] is True
        assert token != "account-admin-test"
        assert client.get("/auth/me", headers=_headers(token)).json()["role"] == "admin"
        changed = client.post("/setup/config", headers={"X-CSRF-Token": csrf}, json={
            "api_token": "", "admin_username": "vaultadmin",
            "admin_password": "updated-admin-password-456",
            "admin_web_origins": [], "web_inventory_enabled": True,
        })
        assert changed.status_code == 200, changed.text
        assert client.get("/auth/me", headers=_headers(token)).status_code == 401
        assert client.get("/auth/session").status_code == 401
        login_again = client.post("/auth/session", json={
            "username": "vaultadmin", "password": "updated-admin-password-456",
        })
        assert login_again.status_code == 200
        listed = client.get("/admin-api/accounts/admin/tokens", headers=ADMIN)
        assert listed.status_code == 200, listed.text
        token_id = next(item["token_id"] for item in listed.json() if item["label"] == "Android administrator phone")
        assert next(item["active"] for item in listed.json() if item["token_id"] == token_id) is False
    get_settings.cache_clear()
