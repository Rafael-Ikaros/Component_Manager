"""Additive RFID delivery without replaying an old inventory/weight snapshot."""
from datetime import datetime, timedelta, timezone
import json
import sqlite3
from pathlib import Path

from fastapi import APIRouter, Depends, HTTPException
from pydantic import BaseModel, Field, field_validator

from .accounts import Account
from .auth import require_sync_account
from .database import get_db
from .config import Settings, get_settings
from .filament_rfid import normalize_tags, tag_uids, validate_bindings
from .typed_inventory_sync import _next_revision

router = APIRouter(prefix="/sync/inventory", tags=["filament-rfid"])


class Binding(BaseModel):
    id: str = Field(min_length=1, max_length=120)
    rfid_tag_uids_json: str

    @field_validator("rfid_tag_uids_json")
    @classmethod
    def validate_tags(cls, value):
        result = normalize_tags(value)
        if result is None:
            raise ValueError("RFID delivery cannot clear bindings.")
        return result


class Bindings(BaseModel):
    inventory_scope: str
    items: list[Binding] = Field(max_length=200)


@router.post("/rfid-bindings")
def deliver_bindings(payload: Bindings, account: Account = Depends(require_sync_account),
                     db: sqlite3.Connection = Depends(get_db), settings: Settings = Depends(get_settings)):
    if payload.inventory_scope != account.inventory_scope:
        raise HTTPException(409, "Warehouse access changed; retry synchronization.")
    accepted = []
    registry = "main"
    if Path(account.database_path).resolve() != Path(settings.database_path).resolve():
        db.execute("ATTACH DATABASE ? AS warehouse_registry", (settings.database_path,))
        registry = "warehouse_registry"
    try:
        with db:
            db.execute("BEGIN IMMEDIATE")
            access = db.execute(f"SELECT shared,generation FROM {registry}.warehouse_access WHERE id=1").fetchone()
            current_scope = f"{'shared' if access['shared'] else account.account_id}:{access['generation']}"
            if current_scope != payload.inventory_scope:
                raise ValueError("Warehouse access changed; retry synchronization.")
            for item in payload.items:
                row = db.execute("SELECT * FROM filament_inventory WHERE id=? AND deleted=0", (item.id,)).fetchone()
                # A missing/deleted spool must never be recreated by metadata delivery.
                if row is None:
                    continue
                incoming = json.loads(item.rfid_tag_uids_json)
                existing = tag_uids(row)
                # Refuse unrelated identities and replacement of an existing B side.
                if existing and (incoming[0] not in existing or not existing.issubset(set(incoming))):
                    raise ValueError("RFID binding conflicts with the existing spool identity.")
                if normalize_tags(row["rfid_tag_uids_json"]) != item.rfid_tag_uids_json:
                    previous = datetime.fromisoformat(row["updated_at"].replace("Z", "+00:00"))
                    if previous.tzinfo is None:
                        previous = previous.replace(tzinfo=timezone.utc)
                    updated = max(datetime.now(timezone.utc), previous + timedelta(microseconds=1))
                    db.execute("UPDATE filament_inventory SET rfid_tag_uids_json=?,updated_at=?,sync_revision=? WHERE id=?",
                               (item.rfid_tag_uids_json, updated.isoformat(), _next_revision(db), item.id))
                accepted.append(item.id)
            validate_bindings(db)
    except ValueError as error:
        raise HTTPException(409, str(error)) from error
    return {"accepted_ids": accepted}
