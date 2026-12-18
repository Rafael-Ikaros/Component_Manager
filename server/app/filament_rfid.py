"""Canonical, per-spool RFID aliases. Legacy SKU/note identities remain readable."""
import json
import re
import sqlite3


def normalize_tags(value: str | None) -> str | None:
    if value is None or not value.strip():
        return None
    tags = json.loads(value)
    if not isinstance(tags, list) or not 1 <= len(tags) <= 2:
        raise ValueError("A spool supports one or two RFID tags.")
    if any(not isinstance(uid, str) or re.fullmatch(r"(?:[0-9a-fA-F]{2}){4,16}", uid.strip()) is None for uid in tags):
        raise ValueError("RFID UIDs must contain 8 to 32 hexadecimal digits in byte pairs.")
    tags = [uid.strip().upper() for uid in tags]
    if len(set(tags)) != len(tags):
        raise ValueError("The two spool RFID tags must be different.")
    return json.dumps(tags, separators=(",", ":"))


def tag_uids(row) -> set[str]:
    row = dict(row)
    values = set(json.loads(normalize_tags(row.get("rfid_tag_uids_json")) or "[]"))
    sku = row.get("sku") or ""
    if sku.upper().startswith("RFID:"):
        values.add(sku[5:].strip().upper())
    values.update(uid.upper() for uid in re.findall(r"RFID UID:\s*([0-9a-fA-F]+)", row.get("note") or "", re.I))
    if len(values) > 2:
        raise ValueError("A spool supports at most two RFID tags, including legacy identities.")
    return values


def validate_bindings(db: sqlite3.Connection) -> None:
    owners = {}
    for row in db.execute("SELECT id,sku,note,rfid_tag_uids_json FROM filament_inventory WHERE deleted=0"):
        for uid in tag_uids(row):
            if uid in owners and owners[uid] != row["id"]:
                raise ValueError("An RFID tag is already bound to another spool.")
            owners[uid] = row["id"]
