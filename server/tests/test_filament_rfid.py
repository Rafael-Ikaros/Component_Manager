import json
import pytest
from app.filament_rfid import normalize_tags
from test_typed_inventory import _client, HEADERS


def deliver(client, items, scope=None):
    if scope is None:
        scope = client.get("/auth/me", headers=HEADERS).json()["inventory_scope"]
    return client.post("/sync/inventory/rfid-bindings", headers=HEADERS,
                       json={"inventory_scope": scope, "items": items})


def test_upgrade_delivery_is_additive_idempotent_and_never_replays_weights(tmp_path, monkeypatch):
    with _client(tmp_path, monkeypatch) as client:
        assert client.get("/health").json()["filament_rfid_protocol"] == 1
        assert client.post("/auth/ping", headers=HEADERS).json()["filament_rfid_protocol"] == 1
        body = draft(client, ["AABBCCDD"])
        body.pop("rfid_tag_uids_json")
        body["remaining_weight_g"] = "500"
        assert client.post("/admin-api/inventory/filaments", json=body, headers=HEADERS).status_code == 201
        items = [{"id": body["id"], "rfid_tag_uids_json": '["AABBCCDD","11223344"]'}]
        first = deliver(client, items)
        assert first.status_code == 200, first.text
        row = client.get("/admin-api/inventory/filaments/by-rfid/11223344", headers=HEADERS).json()
        assert row["remaining_weight_g"] == "500"
        revision = client.get("/sync/inventory/state", headers=HEADERS).json()["revision"]
        second = deliver(client, items)
        assert second.json()["accepted_ids"] == [body["id"]]
        assert client.get("/sync/inventory/state", headers=HEADERS).json()["revision"] == revision
        assert deliver(client, items, "wrong-scope").status_code == 409
        assert client.post("/sync/inventory/rfid-bindings", json={"inventory_scope": "admin:0", "items": items}).status_code == 401


def test_upgrade_conflict_rolls_back_batch_and_missing_spool_is_not_created(tmp_path, monkeypatch):
    with _client(tmp_path, monkeypatch) as client:
        for uid, item_id in [("AABBCCDD", "one"), ("55667788", "two")]:
            assert client.post("/admin-api/inventory/filaments", json=draft(client, [uid], item_id), headers=HEADERS).status_code == 201
        items = [{"id": "one", "rfid_tag_uids_json": '["AABBCCDD","11223344"]'},
                 {"id": "two", "rfid_tag_uids_json": '["55667788","11223344"]'}]
        before = client.get("/sync/inventory/state", headers=HEADERS).json()["revision"]
        assert deliver(client, items).status_code == 409
        assert client.get("/sync/inventory/state", headers=HEADERS).json()["revision"] == before
        assert client.get("/admin-api/inventory/filaments/by-rfid/11223344", headers=HEADERS).status_code == 404
        assert deliver(client, items[:1]).status_code == 200
        assert deliver(client, [{"id": "one", "rfid_tag_uids_json": '["AABBCCDD","99AABBCC"]'}]).status_code == 409
        assert deliver(client, [{"id": "absent", "rfid_tag_uids_json": '["AABBCCDD","11223344"]'}]).json()["accepted_ids"] == []


def test_binding_delivery_respects_account_permissions_and_warehouse_isolation(tmp_path, monkeypatch):
    with _client(tmp_path, monkeypatch) as client:
        assert client.put("/admin-api/accounts/warehouse-access", headers=HEADERS, json={"shared": False}).status_code == 200
        body = draft(client, ["AABBCCDD"])
        assert client.post("/admin-api/inventory/filaments", json=body, headers=HEADERS).status_code == 201
        item = {"id": body["id"], "rfid_tag_uids_json": '["AABBCCDD","11223344"]'}
        for permissions, expected in [(["inventory.read"], 403), (["inventory.read", "inventory.write"], 200)]:
            user = client.post("/admin-api/accounts", headers=HEADERS, json={"name": str(expected), "permissions": permissions}).json()
            headers = {"Authorization": "Bearer " + user["api_token"], "X-Component-Vault-Account-Id": user["account_id"]}
            scope = client.get("/auth/me", headers=headers).json()["inventory_scope"]
            response = client.post("/sync/inventory/rfid-bindings", headers=headers, json={"inventory_scope": scope, "items": [item]})
            assert response.status_code == expected, response.text
            if expected == 200:
                assert response.json()["accepted_ids"] == []
        assert client.get("/admin-api/inventory/filaments/by-rfid/11223344", headers=HEADERS).status_code == 404


def draft(client, tags, item_id="rfid-spool"):
    groups = client.get("/admin-api/inventory/groups?inventory_type=misc", headers=HEADERS).json()["items"]
    parent = next(g for g in groups if g["name"] == "Bambu Lab")
    leaf = next(g for g in groups if g["parent_id"] == parent["id"] and g["name"] == "PLA Basic")
    return dict(id=item_id, group_id=leaf["id"], brand="Bambu Lab", material="PLA Basic",
                color_name="Black", color_hex="#000000", initial_weight_g="1000", remaining_weight_g="1000",
                sku="RFID:" + tags[0], rfid_tag_uids_json=json.dumps(tags))


@pytest.mark.parametrize("value", ['["AABBCCDD","aabbccdd"]', '["ZZZZZZZZ"]', '["123"]',
                                  '["AABBCCDD","11223344","55667788"]', '{}'])
def test_invalid_or_repeated_tag_rejected(value):
    with pytest.raises(ValueError):
        normalize_tags(value)


def test_both_tags_resolve_to_one_spool_and_duplicate_binding_rolls_back(tmp_path, monkeypatch):
    with _client(tmp_path, monkeypatch) as client:
        body = draft(client, ["AABBCCDD", "11223344"])
        saved = client.post("/admin-api/inventory/filaments", json=body, headers=HEADERS)
        assert saved.status_code == 201, saved.text
        for uid in ["aabbccdd", "11223344"]:
            found = client.get("/admin-api/inventory/filaments/by-rfid/" + uid, headers=HEADERS)
            assert found.status_code == 200, found.text
            assert found.json()["id"] == "rfid-spool"
        duplicate = draft(client, ["55667788", "11223344"], "another-spool")
        failed = client.post("/admin-api/inventory/filaments", json=duplicate, headers=HEADERS)
        assert failed.status_code == 409, failed.text
        assert client.get("/admin-api/inventory/filaments/by-rfid/55667788", headers=HEADERS).status_code == 404
        # An older Web client edits weights without knowing the new field.
        body.pop("rfid_tag_uids_json")
        body["remaining_weight_g"] = "900"
        updated = client.put("/admin-api/inventory/filaments/rfid-spool", json=body, headers=HEADERS)
        assert updated.status_code == 200, updated.text
        assert json.loads(updated.json()["rfid_tag_uids_json"]) == ["AABBCCDD", "11223344"]
        assert updated.json()["remaining_weight_g"] == "900"


def test_sync_and_snapshot_keep_both_aliases_and_legacy_updates_preserve_them(tmp_path, monkeypatch):
    with _client(tmp_path, monkeypatch) as client:
        body = draft(client, ["AABBCCDD", "11223344"])
        assert client.post("/admin-api/inventory/filaments", json=body, headers=HEADERS).status_code == 201
        pulled = client.get("/sync/pull", headers=HEADERS)
        assert pulled.status_code == 200, pulled.text
        row = next(r for r in pulled.json()["filament_inventory"] if r["id"] == body["id"])
        assert json.loads(row["rfid_tag_uids_json"]) == ["AABBCCDD", "11223344"]
        row.pop("rfid_tag_uids_json")
        row["updated_at"] = "2099-01-01T00:00:00Z"
        pushed = client.post("/sync/push", headers=HEADERS, json={
            "device_id": "legacy-client", "typed_inventory_protocol": 1, "filament_inventory": [row]})
        assert pushed.status_code == 200, pushed.text
        assert client.get("/admin-api/inventory/filaments/by-rfid/11223344", headers=HEADERS).json()["id"] == body["id"]
        duplicate = {**row, "id": "duplicate-spool", "sku": "RFID:55667788",
                     "rfid_tag_uids_json": '["55667788","11223344"]'}
        refused = client.post("/sync/push", headers=HEADERS, json={
            "device_id": "new-client", "typed_inventory_protocol": 1, "filament_inventory": [duplicate]})
        assert refused.status_code in (409, 422), refused.text
        assert client.get("/admin-api/inventory/filaments/by-rfid/55667788", headers=HEADERS).status_code == 404
        from app.pack_backup import parse_pack
        response = client.get("/sync/inventory/snapshot", headers=HEADERS)
        assert response.status_code == 200
        _, tables, _ = parse_pack(response.content)
        assert json.loads(tables["filament_inventory"][0]["rfid_tag_uids_json"]) == ["AABBCCDD", "11223344"]


def test_snapshot_duplicate_alias_rolls_back_the_whole_import(tmp_path, monkeypatch):
    import hashlib
    import io
    import zipfile
    with _client(tmp_path, monkeypatch) as client:
        body = draft(client, ["AABBCCDD", "11223344"])
        assert client.post("/admin-api/inventory/filaments", json=body, headers=HEADERS).status_code == 201
        state = client.get("/sync/inventory/state", headers=HEADERS).json()
        snapshot = client.get("/sync/inventory/snapshot", headers=HEADERS).content
        with zipfile.ZipFile(io.BytesIO(snapshot)) as archive:
            files = {name: archive.read(name) for name in archive.namelist()}
        rows = json.loads(files["data/filament_inventory.json"])
        rows.append({**rows[0], "id": "duplicate-spool", "sku": "RFID:55667788",
                     "rfid_tag_uids_json": '["55667788","11223344"]'})
        raw = json.dumps(rows).encode()
        files["data/filament_inventory.json"] = raw
        manifest = json.loads(files["manifest.json"])
        manifest["tables"]["filament_inventory"] = {"count": len(rows), "sha256": hashlib.sha256(raw).hexdigest()}
        files["manifest.json"] = json.dumps(manifest).encode()
        output = io.BytesIO()
        with zipfile.ZipFile(output, "w") as archive:
            for name, content in files.items():
                archive.writestr(name, content)
        response = client.post("/sync/inventory/snapshot?mode=merge&expected_revision=" + state["revision"],
                               headers=HEADERS, files={"file": ("test.pack", output.getvalue(), "application/zip")})
        assert response.status_code == 422, response.text
        assert client.get("/sync/inventory/state", headers=HEADERS).json()["revision"] == state["revision"]
