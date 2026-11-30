"""Explicit, account-scoped inventory push/pull snapshots for native clients."""
from __future__ import annotations

from hashlib import sha256
import json
import sqlite3

from fastapi import APIRouter, Depends, File, HTTPException, Query, UploadFile
from fastapi.responses import Response

from .accounts import Account
from .auth import require_sync_account
from .database import get_db
from .pack_backup import (
    TABLES, MAX_UPLOAD_BYTES, build_pack, parse_pack, restore_pack, _restore_photos,
)

router = APIRouter(prefix="/sync/inventory", tags=["inventory-transfer"])
INVENTORY_TABLES = tuple(table for table in TABLES if table != "bom_presets")


def inventory_state(db: sqlite3.Connection) -> dict:
    digest = sha256()
    counts = {}
    for table in INVENTORY_TABLES:
        rows = [dict(row) for row in db.execute(f"SELECT * FROM {table} ORDER BY rowid")]
        # Order does not change the meaning of the destination snapshot.
        encoded = sorted(json.dumps(row, sort_keys=True, ensure_ascii=False) for row in rows)
        digest.update(table.encode())
        digest.update(json.dumps(encoded, ensure_ascii=False).encode())
        if table in {"components", "filament_inventory", "misc_inventory", "stock_movements", "typed_inventory_movements"}:
            counts[table] = sum(not row.get("deleted") for row in rows)
    return {"revision": digest.hexdigest(), "counts": counts,
            "has_data": any(counts.values()), "inventory_transfer_protocol": 1}


@router.get("/state")
def state(account: Account = Depends(require_sync_account), db: sqlite3.Connection = Depends(get_db)):
    return inventory_state(db)


@router.get("/snapshot")
def snapshot(account: Account = Depends(require_sync_account), db: sqlite3.Connection = Depends(get_db)):
    # Shared read transaction: metadata and every table belong to one snapshot.
    with db:
        db.execute("BEGIN")
        payload = build_pack(db, inventory_only=True)
    return Response(payload, media_type="application/vnd.component-vault.pack+zip",
                    headers={"Cache-Control": "no-store"})


@router.post("/snapshot")
async def receive_snapshot(
    file: UploadFile = File(...),
    mode: str = Query("merge", pattern="^(merge|replace)$"),
    expected_revision: str = Query(..., min_length=64, max_length=64),
    account: Account = Depends(require_sync_account),
    db: sqlite3.Connection = Depends(get_db),
):
    if account.role != "admin" and mode == "replace" and "inventory.delete" not in account.permissions:
        raise HTTPException(status_code=403, detail="Permission required: inventory.delete")
    content = await file.read(MAX_UPLOAD_BYTES + 1)
    try:
        _manifest, tables, photos = parse_pack(content)
        result = restore_pack(db, tables, mode, inventory_only=True, expected_revision=expected_revision)
        result["restored_photos"] = _restore_photos(db, photos)
        result["entity_versions"] = {
            table: {str(row["component_id"] if table == "component_group_assignments" else row["id"]): row["updated_at"]
                    for row in db.execute(f"SELECT * FROM {table}")}
            for table in INVENTORY_TABLES if table != "component_allocations"
        }
        result["component_versions"] = {
            row["id"]: row["updated_at"] for row in db.execute("SELECT id,updated_at FROM components")
        }
        return result
    except ValueError as error:
        if str(error) == "Inventory destination changed; review the transfer again.":
            raise HTTPException(status_code=409, detail=str(error)) from error
        raise HTTPException(status_code=422, detail=str(error)) from error
