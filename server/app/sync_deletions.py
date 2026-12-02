"""Check effective soft deletions inside a native sync write transaction."""
from collections.abc import Iterable, Iterator, Mapping
from contextlib import contextmanager
import sqlite3

from fastapi import HTTPException

# Table and primary-key names are server constants, never taken from the upload.
INVENTORY_KEYS = {
    "components": "id", "stock_movements": "id", "storage_locations": "id",
    "inventory_groups": "id", "inventory_group_rules": "id",
    "component_group_assignments": "component_id", "filament_inventory": "id",
    "misc_inventory": "id", "typed_inventory_movements": "id",
}


@contextmanager
def preserve_active_rows(
    db: sqlite3.Connection, tables: Mapping[str, Iterable[Mapping]],
) -> Iterator[None]:
    """Allow replayed or stale tombstones. Roll back new deletions without permission."""
    active = []
    for table, key in INVENTORY_KEYS.items():
        for row in tables.get(table, ()):
            if row.get("deleted"):
                query = f"SELECT deleted FROM {table} WHERE {key}=?"
                existing = db.execute(query, (row.get(key),)).fetchone()
                if existing is not None and not existing[0]:
                    active.append((query, row[key]))
    yield
    for query, identifier in active:
        final = db.execute(query, (identifier,)).fetchone()
        if final is None or final[0]:
            raise HTTPException(status_code=403, detail="Permission required: inventory.delete")
