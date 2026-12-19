from __future__ import annotations

from datetime import datetime
import sqlite3

from .schemas import (
    ComponentGroupAssignmentPayload, FilamentPayload, InventoryGroupPayload,
    InventoryGroupRulePayload, MiscInventoryPayload, PushRequest,
    TypedInventoryMovementPayload,
)


def _time(value):
    if isinstance(value, datetime):
        return value
    return datetime.fromisoformat(str(value).replace("Z", "+00:00"))


def _next_revision(db: sqlite3.Connection) -> int:
    db.execute("INSERT OR IGNORE INTO sync_state(id,current_revision) VALUES(1,0)")
    revision = int(db.execute("SELECT current_revision FROM sync_state WHERE id=1").fetchone()[0]) + 1
    db.execute("UPDATE sync_state SET current_revision=? WHERE id=1", (revision,))
    return revision


def _upsert(db: sqlite3.Connection, table: str, model, key_column: str, key_value: str) -> bool:
    values = model.model_dump(mode="json")
    existing_columns = (
        "updated_at,image_url" if table == "misc_inventory" else
        "updated_at,color_stops_json,min_stock_g,rfid_tag_uids_json" if table == "filament_inventory" else
        "updated_at"
    )
    existing = db.execute(f"SELECT {existing_columns} FROM {table} WHERE {key_column}=?", (key_value,)).fetchone()
    if existing is not None and _time(values["updated_at"]) < _time(existing["updated_at"]):
        return False
    # Older Android/Windows clients do not know about image_url yet. A missing
    # field means "not supplied"; preserve the server value. An explicit null
    # from a current client still clears the image as intended.
    if table == "misc_inventory" and "image_url" not in getattr(model, "model_fields_set", set()) and existing is not None:
        values["image_url"] = existing["image_url"]
    if table == "filament_inventory" and existing is not None:
        supplied_fields = getattr(model, "model_fields_set", set())
        for column in ("color_stops_json", "min_stock_g", "rfid_tag_uids_json"):
            if column not in supplied_fields:
                values[column] = existing[column]
    if "deleted" in values:
        values["deleted"] = int(bool(values["deleted"]))
    if "enabled" in values:
        values["enabled"] = int(bool(values["enabled"]))
    values["sync_revision"] = _next_revision(db)
    columns = list(values)
    updates = [column for column in columns if column != key_column]
    sql = (
        f"INSERT INTO {table} ({','.join(columns)}) VALUES ({','.join('?' for _ in columns)}) "
        f"ON CONFLICT({key_column}) DO UPDATE SET " + ",".join(f"{column}=excluded.{column}" for column in updates)
    )
    db.execute(sql, [values[column] for column in columns])
    return True


def save_typed_inventory_payload(db: sqlite3.Connection, payload: PushRequest) -> int:
    batches = (
        payload.inventory_groups, payload.inventory_group_rules,
        payload.component_group_assignments, payload.filament_inventory,
        payload.misc_inventory, payload.typed_inventory_movements,
    )
    if any(batches) and payload.typed_inventory_protocol != 1:
        raise ValueError("Typed inventory data requires typed_inventory_protocol=1.")
    accepted = 0

    pending = list(payload.inventory_groups)
    while pending:
        deferred = []
        changed = False
        for item in pending:
            if item.parent_id and db.execute("SELECT 1 FROM inventory_groups WHERE id=?", (item.parent_id,)).fetchone() is None:
                deferred.append(item)
                continue
            accepted += int(_upsert(db, "inventory_groups", item, "id", item.id))
            changed = True
        if deferred and not changed:
            raise ValueError("Inventory group tree contains a missing parent or a cycle.")
        pending = deferred

    for item in payload.inventory_group_rules:
        if db.execute("SELECT 1 FROM inventory_groups WHERE id=?", (item.group_id,)).fetchone() is None:
            raise ValueError("Inventory rule references a missing group.")
        accepted += int(_upsert(db, "inventory_group_rules", item, "id", item.id))
    for item in payload.component_group_assignments:
        if db.execute("SELECT 1 FROM components WHERE id=?", (item.component_id,)).fetchone() is None:
            raise ValueError("Category assignment references a missing component.")
        if db.execute("SELECT 1 FROM inventory_groups WHERE id=? AND inventory_type='component'", (item.group_id,)).fetchone() is None:
            raise ValueError("Category assignment references a missing component category.")
        accepted += int(_upsert(db, "component_group_assignments", item, "component_id", item.component_id))
    for item in payload.filament_inventory:
        if item.group_id and db.execute("SELECT 1 FROM inventory_groups WHERE id=? AND inventory_type='misc'", (item.group_id,)).fetchone() is None:
            raise ValueError("Filament inventory references a missing warehouse group.")
        accepted += int(_upsert(db, "filament_inventory", item, "id", item.id))
    for item in payload.misc_inventory:
        if item.group_id and db.execute("SELECT 1 FROM inventory_groups WHERE id=? AND inventory_type='misc'", (item.group_id,)).fetchone() is None:
            raise ValueError("Miscellaneous inventory references a missing storage group.")
        accepted += int(_upsert(db, "misc_inventory", item, "id", item.id))
    for item in payload.typed_inventory_movements:
        table = "filament_inventory" if item.inventory_type == "filament" else "misc_inventory"
        if db.execute(f"SELECT 1 FROM {table} WHERE id=?", (item.item_id,)).fetchone() is None:
            raise ValueError("Inventory movement references a missing item.")
        accepted += int(_upsert(db, "typed_inventory_movements", item, "id", item.id))
    from .filament_rfid import validate_bindings
    validate_bindings(db)
    return accepted


def pull_typed_inventory(db: sqlite3.Connection, cursor: int | None, snapshot_cursor: int) -> dict[str, list]:
    models = {
        "inventory_groups": InventoryGroupPayload,
        "inventory_group_rules": InventoryGroupRulePayload,
        "component_group_assignments": ComponentGroupAssignmentPayload,
        "filament_inventory": FilamentPayload,
        "misc_inventory": MiscInventoryPayload,
        "typed_inventory_movements": TypedInventoryMovementPayload,
    }
    result = {}
    for table, model in models.items():
        if cursor is None:
            rows = db.execute(f"SELECT * FROM {table} ORDER BY sync_revision,id" if table != "component_group_assignments" else "SELECT * FROM component_group_assignments ORDER BY sync_revision,component_id").fetchall()
        else:
            rows = db.execute(f"SELECT * FROM {table} WHERE sync_revision>? AND sync_revision<=? ORDER BY sync_revision", (cursor, snapshot_cursor)).fetchall()
        output = []
        for row in rows:
            values = dict(row)
            values.pop("sync_revision", None)
            for flag in ("deleted", "enabled"):
                if flag in values:
                    values[flag] = bool(values[flag])
            output.append(model.model_validate(values))
        result[table] = output
    return result
