from __future__ import annotations

from contextlib import nullcontext
from datetime import datetime, timezone
from hashlib import sha256
from io import BytesIO
import json
import os
from pathlib import Path
import re
import sqlite3
import tempfile
from zipfile import ZIP_DEFLATED, ZipFile, BadZipFile

from fastapi import APIRouter, Depends, File, HTTPException, Query, UploadFile
from fastapi.responses import Response

from .auth import require_token
from .build_info import BUILD_VERSION
from .config import Settings, get_settings
from .sync_deletions import preserve_active_rows
from .storage import sync_timestamp
from .database import get_db

router = APIRouter(prefix="/admin-api/backup", tags=["inventory-backup"], dependencies=[Depends(require_token)])
FORMAT_ID = "component-vault-pack"
FORMAT_VERSION = 1
PHOTO_KEY = re.compile(r"[0-9a-f]{64}\.(?:png|jpg)")
PHOTO_MARKER = re.compile(r"本地图片：[ \t]*([0-9a-f]{64}\.(?:png|jpg))(?=$|[\s；;])")
MAX_UPLOAD_BYTES = 128 * 1024 * 1024
MAX_UNCOMPRESSED_BYTES = 256 * 1024 * 1024

TABLES = (
    "bom_presets", "components", "storage_locations", "component_allocations", "stock_movements",
    "inventory_groups", "inventory_group_rules", "component_group_assignments",
    "filament_inventory", "misc_inventory", "typed_inventory_movements",
)
PRIMARY_KEYS = {
    "bom_presets": ("id",), "components": ("id",), "storage_locations": ("id",),
    "component_allocations": ("component_id", "location_id"), "stock_movements": ("id",),
    "inventory_groups": ("id",), "inventory_group_rules": ("id",),
    "component_group_assignments": ("component_id",), "filament_inventory": ("id",),
    "misc_inventory": ("id",), "typed_inventory_movements": ("id",),
}
SOFT_DELETE_TABLES = {
    "bom_presets": "id", "components": "id", "storage_locations": "id",
    "stock_movements": "id", "inventory_groups": "id", "inventory_group_rules": "id",
    "component_group_assignments": "component_id", "filament_inventory": "id",
    "misc_inventory": "id", "typed_inventory_movements": "id",
}
REVISION_TABLES = {
    "components", "stock_movements", "inventory_groups", "inventory_group_rules",
    "component_group_assignments", "filament_inventory", "misc_inventory", "typed_inventory_movements",
}



def _enabled(settings: Settings) -> None:
    if not settings.web_inventory_enabled:
        raise HTTPException(status_code=403, detail="Web inventory editing is disabled.")


def _table_columns(db: sqlite3.Connection, table: str) -> set[str]:
    return {row["name"] for row in db.execute(f"PRAGMA table_info({table})")}


def build_pack(db: sqlite3.Connection, *, inventory_only: bool = False) -> bytes:
    data: dict[str, list[dict[str, object]]] = {}
    file_hashes: dict[str, str] = {}
    photo_payloads: dict[str, bytes] = {}
    database_path = str(db.execute("PRAGMA database_list").fetchone()[2])
    photo_root = Path(database_path + ".photos")
    for table in TABLES:
        rows = [] if inventory_only and table == "bom_presets" else [dict(row) for row in db.execute(f"SELECT * FROM {table}").fetchall()]
        encoded = json.dumps(rows, ensure_ascii=False, separators=(",", ":"), sort_keys=True).encode("utf-8")
        name = f"data/{table}.json"
        file_hashes[name] = sha256(encoded).hexdigest()
        data[table] = rows
    photo_keys = {
        match.group(1)
        for field in [row.get("description") for row in data["components"]] + [row.get("image_url") for row in data["misc_inventory"]]
        for match in [PHOTO_MARKER.search(str(field or ""))]
        if match
    }
    photo_manifest = []
    for key in sorted(photo_keys):
        path = photo_root / key
        if path.is_file():
            payload = path.read_bytes()
            if _valid_photo(key, payload):
                photo_payloads[key] = payload
                photo_manifest.append({"key": key, "size_bytes": len(payload), "sha256": sha256(payload).hexdigest()})
            else:
                photo_manifest.append({"key": key, "missing": True})
        else:
            photo_manifest.append({"key": key, "missing": True})
    manifest = {
        "format": FORMAT_ID,
        "format_version": FORMAT_VERSION,
        "application_version": BUILD_VERSION,
        "created_at": datetime.now(timezone.utc).isoformat(),
        "photos": photo_manifest,
        "tables": {table: {"count": len(rows), "sha256": file_hashes[f"data/{table}.json"]} for table, rows in data.items()},
    }
    stream = BytesIO()
    with ZipFile(stream, "w", compression=ZIP_DEFLATED, compresslevel=6) as archive:
        archive.writestr("manifest.json", json.dumps(manifest, ensure_ascii=False, indent=2).encode("utf-8"))
        for table, rows in data.items():
            archive.writestr(f"data/{table}.json", json.dumps(rows, ensure_ascii=False, separators=(",", ":"), sort_keys=True).encode("utf-8"))
        for key, payload in photo_payloads.items():
            archive.writestr(f"resources/photos/{key}", payload)
    return stream.getvalue()


def parse_pack(content: bytes) -> tuple[dict[str, object], dict[str, list[dict[str, object]]], dict[str, bytes]]:
    if not content or len(content) > MAX_UPLOAD_BYTES:
        raise ValueError("PACK file is empty or exceeds the 128 MiB upload limit.")
    try:
        with ZipFile(BytesIO(content), "r") as archive:
            names = set(archive.namelist())
            if "manifest.json" not in names:
                raise ValueError("PACK manifest is missing.")
            if any(name.startswith("/") or ".." in name.split("/") for name in names):
                raise ValueError("PACK contains an unsafe path.")
            if sum(item.file_size for item in archive.infolist()) > MAX_UNCOMPRESSED_BYTES:
                raise ValueError("PACK expands beyond the 256 MiB safety limit.")
            manifest = json.loads(archive.read("manifest.json"))
            if manifest.get("format") != FORMAT_ID or manifest.get("format_version") != FORMAT_VERSION:
                raise ValueError("Unsupported PACK format or version.")
            tables = manifest.get("tables")
            if not isinstance(tables, dict): raise ValueError("PACK table manifest is invalid.")
            result: dict[str, list[dict[str, object]]] = {}
            for table in TABLES:
                path = f"data/{table}.json"
                if table == "component_allocations" and path not in names and table not in tables:
                    continue  # Legacy PACK: omission is different from an empty allocation snapshot.
                if path not in names or not isinstance(tables.get(table), dict):
                    raise ValueError(f"PACK is missing {table}.")
                raw = archive.read(path)
                expected = tables[table].get("sha256")
                if sha256(raw).hexdigest() != expected: raise ValueError(f"PACK integrity check failed for {table}.")
                rows = json.loads(raw)
                if not isinstance(rows, list) or len(rows) > 200_000 or len(rows) != tables[table].get("count"):
                    raise ValueError(f"PACK table {table} has an invalid row count.")
                if any(not isinstance(row, dict) for row in rows): raise ValueError(f"PACK table {table} contains an invalid row.")
                result[table] = rows
            photos: dict[str, bytes] = {}
            photo_entries = manifest.get("photos", [])
            if not isinstance(photo_entries, list) or len(photo_entries) > 50_000:
                raise ValueError("PACK photo manifest is invalid.")
            for photo in photo_entries:
                if not isinstance(photo, dict) or not isinstance(photo.get("key"), str) or PHOTO_KEY.fullmatch(photo["key"]) is None:
                    raise ValueError("PACK contains an invalid photo key.")
                if photo.get("missing") is True:
                    continue
                path = f"resources/photos/{photo['key']}"
                if path not in names:
                    raise ValueError("PACK photo resource is missing.")
                payload = archive.read(path)
                if len(payload) != photo.get("size_bytes") or photo.get("sha256") != photo["key"].split(".", 1)[0] or not _valid_photo(photo["key"], payload):
                    raise ValueError("PACK photo integrity check failed.")
                photos[photo["key"]] = payload
            return manifest, result, photos
    except (BadZipFile, json.JSONDecodeError, KeyError, TypeError) as error:
        raise ValueError("PACK file is corrupt or malformed.") from error


def _upsert_rows(
    db: sqlite3.Connection, table: str, rows: list[dict[str, object]], *,
    update_revision: bool, prefer_newer: bool,
) -> int:
    columns = _table_columns(db, table)
    primary = PRIMARY_KEYS[table]
    written = 0
    for row in rows:
        if not set(primary).issubset(row) or not set(row).issubset(columns):
            raise ValueError(f"PACK contains invalid columns or missing key in {table}.")
        values = dict(row)
        incoming_at = sync_timestamp(str(values["updated_at"])) if "updated_at" in values else None
        if prefer_newer and incoming_at is not None:
            existing = db.execute(f"SELECT updated_at FROM {table} WHERE " + " AND ".join(f"{key}=?" for key in primary), [values[key] for key in primary]).fetchone()
            if existing is not None and existing["updated_at"]:
                if sync_timestamp(existing["updated_at"]) > incoming_at:
                    continue
        if update_revision and "sync_revision" in columns:
            db.execute("INSERT OR IGNORE INTO sync_state(id,current_revision) VALUES(1,0)")
            rev = int(db.execute("SELECT current_revision FROM sync_state WHERE id=1").fetchone()[0]) + 1
            db.execute("UPDATE sync_state SET current_revision=? WHERE id=1", (rev,))
            values["sync_revision"] = rev
        names = list(values)
        placeholders = ",".join("?" for _ in names)
        conflict = ",".join(primary)
        update = [key for key in names if key not in primary]
        if update:
            action = " DO UPDATE SET " + ",".join(f"{key}=excluded.{key}" for key in update)
        else:
            action = " DO NOTHING"
        db.execute(f"INSERT INTO {table} ({','.join(names)}) VALUES ({placeholders}) ON CONFLICT({conflict}){action}", [values[key] for key in names])
        written += 1
    return written


def _mark_missing_rows_deleted(db: sqlite3.Connection, tables: dict[str, list[dict[str, object]]]) -> dict[str, int]:
    """Replace mode uses tombstones so deletion reaches every synchronized device."""
    changed: dict[str, int] = {}
    now = datetime.now(timezone.utc).isoformat()
    for table, key_column in SOFT_DELETE_TABLES.items():
        included = {str(row[key_column]) for row in tables[table] if key_column in row}
        existing = db.execute(f"SELECT {key_column} FROM {table} WHERE deleted=0").fetchall()
        missing = [str(row[0]) for row in existing if str(row[0]) not in included]
        for key in missing:
            assignments = ["deleted=1"]
            values: list[object] = []
            columns = _table_columns(db, table)
            if "updated_at" in columns:
                assignments.append("updated_at=?")
                values.append(now)
            if "sync_revision" in columns:
                db.execute("INSERT OR IGNORE INTO sync_state(id,current_revision) VALUES(1,0)")
                revision = int(db.execute("SELECT current_revision FROM sync_state WHERE id=1").fetchone()[0]) + 1
                db.execute("UPDATE sync_state SET current_revision=? WHERE id=1", (revision,))
                assignments.append("sync_revision=?")
                values.append(revision)
            values.append(key)
            db.execute(f"UPDATE {table} SET {','.join(assignments)} WHERE {key_column}=?", values)
        changed[table] = len(missing)
    return changed


def _prepare_components(
    db: sqlite3.Connection, tables: dict[str, list[dict[str, object]]], mode: str,
) -> dict[str, list[dict[str, object]]]:
    accepted: dict[str, dict[str, object]] = {}
    seen: set[str] = set()
    columns = _table_columns(db, "components")
    for row in tables["components"]:
        component_id = row.get("id")
        if not isinstance(component_id, str) or not component_id or not set(row).issubset(columns):
            raise ValueError("PACK contains invalid columns or missing key in components.")
        if component_id in seen:
            raise ValueError("PACK contains duplicate component IDs.")
        seen.add(component_id)
        existing = db.execute("SELECT updated_at,deleted FROM components WHERE id=?", (component_id,)).fetchone()
        if mode == "merge" and existing is not None and existing["updated_at"] and "updated_at" in row:
            if sync_timestamp(existing["updated_at"]) > sync_timestamp(str(row["updated_at"])):
                continue
        accepted[component_id] = row if existing is None else {"deleted": existing["deleted"], **row}

    # Retire accepted existing rows from the unique SKU index as a set. Final
    # inserts enforce uniqueness against retained rows and each other.
    db.executemany("UPDATE components SET deleted=1 WHERE id=? AND deleted=0", ((key,) for key in accepted))
    allocations = tables.get("component_allocations")
    if mode == "merge" and allocations is not None:
        # Allocations inherit the component version, including an empty allocation set.
        db.executemany("DELETE FROM component_allocations WHERE component_id=?", ((key,) for key in accepted))
        allocations = [row for row in allocations if row.get("component_id") in accepted]
    if allocations is not None:
        allocated_ids = {row["component_id"] for row in allocations if isinstance(row.get("component_id"), str)}
        for component_id, row in accepted.items():
            if component_id in allocated_ids and "inventory_managed" not in row:
                row["inventory_managed"] = 1  # Native PACKs only store the allocation rows.
    return {**tables, "components": list(accepted.values()), "component_allocations": allocations or []}


def _validate_managed_allocations(db: sqlite3.Connection, components: list[dict[str, object]], has_allocations: bool) -> None:
    for component in components:
        checked = db.execute(
            """SELECT c.sku, c.quantity, c.location, count(a.location_id) AS locations,
                      coalesce(sum(a.quantity),0) AS allocated
                 FROM components c LEFT JOIN component_allocations a ON a.component_id=c.id
                WHERE c.id=? AND c.inventory_managed=1 AND c.deleted=0
                GROUP BY c.id""",
            (component["id"],),
        ).fetchone()
        # Unassigned components can hold stock without an allocation. An explicit
        # allocation set, or a managed component with an assigned location, must agree.
        if checked and (checked["locations"] or (has_allocations and checked["location"])) and checked["quantity"] != checked["allocated"]:
            raise ValueError(f"PACK allocations do not match the quantity for SKU {checked['sku']}.")


def restore_pack(db: sqlite3.Connection, tables: dict[str, list[dict[str, object]]], mode: str, *, inventory_only: bool = False, expected_revision: str | None = None, scope: str = "", scope_registry: str | None = None, scope_account_id: str = "", photos: dict[str, bytes] | None = None, allow_delete: bool = True) -> dict[str, object]:
    if mode not in {"merge", "replace"}: raise ValueError("Restore mode must be merge or replace.")
    has_allocations = "component_allocations" in tables
    if mode == "replace" and not has_allocations:
        raise ValueError("Replacing inventory requires a PACK with an allocation snapshot. Merge this legacy PACK instead.")
    totals: dict[str, int] = {}
    try:
        with db:
            db.execute("BEGIN IMMEDIATE")
            db.execute("PRAGMA defer_foreign_keys=ON")
            if scope_registry is not None:
                if scope_registry not in {"main", "warehouse_registry"}:
                    raise ValueError("Invalid warehouse registry.")
                access = db.execute(f"SELECT shared,generation FROM {scope_registry}.warehouse_access WHERE id=1").fetchone()
                current_scope = f"{'shared' if access['shared'] else scope_account_id}:{access['generation']}"
                if current_scope != scope:
                    raise ValueError("Inventory destination changed; review the transfer again.")
            if expected_revision is not None:
                from .inventory_transfer import inventory_state
                if inventory_state(db, scope)["revision"] != expected_revision:
                    raise ValueError("Inventory destination changed; review the transfer again.")
            if inventory_only:
                tables = {**tables, "bom_presets": [dict(row) for row in db.execute("SELECT * FROM bom_presets")]}
            # Both native backup and inventory snapshot may include Android's local push baseline.
            tables = {**tables, "components": [
                {key: value for key, value in row.items() if key != "base_updated_at"} for row in tables["components"]
            ]}
            if mode == "replace":
                # Tombstone omitted records, then replace allocation rows. This preserves
                # account/auth identity and propagates removals to offline clients.
                totals["tombstoned"] = sum(_mark_missing_rows_deleted(db, tables).values())
                db.execute("DELETE FROM component_allocations")
            with nullcontext() if allow_delete else preserve_active_rows(db, tables):
                tables = _prepare_components(db, tables, mode)
                order = (
                    "storage_locations", "inventory_groups", "components", "component_allocations",
                    "bom_presets", "stock_movements", "inventory_group_rules", "component_group_assignments",
                    "filament_inventory", "misc_inventory", "typed_inventory_movements",
                )
                for table in order:
                    if inventory_only and table == "bom_presets":
                        continue
                    rows = tables[table]
                    if mode == "replace":
                        # A restored snapshot must supersede stale records on connected devices.
                        # Keep happened_at intact for historical movements; only bump sync metadata.
                        restored_at = datetime.now(timezone.utc).isoformat()
                        rows = [{**row, "updated_at": restored_at} if "updated_at" in row else row for row in rows]
                    totals[table] = _upsert_rows(db, table, rows, update_revision=table in REVISION_TABLES, prefer_newer=mode == "merge" and table != "components")
                _validate_managed_allocations(db, tables["components"], has_allocations)
                from .filament_rfid import validate_bindings
                validate_bindings(db)
            # Rebuild the unified warehouse taxonomy after legacy PACK data has been restored.
            # This only adds grouping metadata and leaves quantities and movement history intact.
            from .database import _migrate_sync_revisions, _normalize_component_group_tree
            from .warehouse_tree import normalize_warehouse_tree
            restored_at = datetime.now(timezone.utc).isoformat()
            _normalize_component_group_tree(db, restored_at)
            normalize_warehouse_tree(db)
            # Both restore upserts and automatic taxonomy repairs must be visible
            # to clients that resume from an existing incremental sync cursor.
            _migrate_sync_revisions(db)
            # Publish immutable media before committing rows that reference it.
            # A rollback can leave an unreferenced blob, which normal pruning handles.
            try:
                restored_photos = _restore_photos(db, photos) if photos is not None else 0
            except OSError as error:
                raise HTTPException(status_code=507, detail="PACK photos could not be stored.") from error
    except sqlite3.IntegrityError as error:
        raise ValueError("PACK restore failed because inventory relationships or unique SKUs conflict.") from error
    return {"mode": mode, "restored": totals, "total_rows": sum(totals.values()), "restored_photos": restored_photos}


def _valid_photo(key: str, payload: bytes) -> bool:
    if PHOTO_KEY.fullmatch(key) is None or len(payload) > 5 * 1024 * 1024:
        return False
    signature = b"\x89PNG\r\n\x1a\n" if key.endswith(".png") else b"\xff\xd8\xff"
    return payload.startswith(signature) and sha256(payload).hexdigest() == key.split(".", 1)[0]


def _restore_photos(db: sqlite3.Connection, photos: dict[str, bytes]) -> int:
    database_path = str(db.execute("PRAGMA database_list").fetchone()[2])
    directory = Path(database_path + ".photos")
    written = 0
    for key, payload in photos.items():
        if not _valid_photo(key, payload):
            raise ValueError("PACK contains an invalid photo resource.")
        target = directory / key
        if target.is_file() and target.read_bytes() == payload:
            written += 1
            continue
        directory.mkdir(parents=True, exist_ok=True)
        descriptor, temporary = tempfile.mkstemp(prefix=".pack-restore-", dir=directory)
        try:
            with os.fdopen(descriptor, "wb") as output:
                output.write(payload)
            os.replace(temporary, target)
            written += 1
        finally:
            Path(temporary).unlink(missing_ok=True)
    return written


@router.get("/pack")
def export_pack(db: sqlite3.Connection = Depends(get_db)):
    payload = build_pack(db)
    stamp = datetime.now(timezone.utc).strftime("%Y%m%d-%H%M%S")
    return Response(
        content=payload,
        media_type="application/vnd.component-vault.pack+zip",
        headers={"Content-Disposition": f'attachment; filename="component-vault-{stamp}.pack"', "Cache-Control": "no-store"},
    )


@router.post("/pack/import")
async def import_pack(
    file: UploadFile = File(...),
    mode: str = Query("merge", pattern="^(merge|replace)$"),
    settings: Settings = Depends(get_settings),
    db: sqlite3.Connection = Depends(get_db),
):
    _enabled(settings)
    content = await file.read(MAX_UPLOAD_BYTES + 1)
    try:
        _manifest, tables, photos = parse_pack(content)
        return restore_pack(db, tables, mode, photos=photos)
    except ValueError as error:
        raise HTTPException(status_code=422, detail=str(error)) from error
