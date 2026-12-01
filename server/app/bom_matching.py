"""Exact Web BOM matching; keep behavior in sync with Android BomInventoryMatcher."""
from collections import defaultdict
import re
import sqlite3


def _identity(value: str | None) -> str:
    # Kotlin trim() recognizes Unicode spaces, but its Regex("\\s+") uses ASCII.
    return re.sub(r"[ \t\r\n\f\v]+", " ", (value or "").strip()).upper()


def _component_model(description: str | None) -> str:
    model = ""
    for line in re.split(r"\r\n|\r|\n", description or ""):
        line = line.strip()
        for prefix in ("Model: ", "型号："):
            if line.startswith(prefix):
                model = line[len(prefix):].strip()
                break
    return model


class InventoryMatcher:
    def __init__(self, rows) -> None:
        self.by_id: dict[str, sqlite3.Row] = {}
        self.by_sku: dict[str, list[sqlite3.Row]] = defaultdict(list)
        self.by_model: dict[str, list[sqlite3.Row]] = defaultdict(list)
        self.search_fields: dict[str, tuple[str, ...]] = {}
        for row in rows:
            row_id = row["id"]
            self.by_id[row_id] = row
            sku = _identity(row["sku"])
            model = _identity(_component_model(row["description"]))
            self.by_sku[sku].append(row)
            if model:
                self.by_model[model].append(row)
            self.search_fields[row_id] = (sku, model, _identity(row["package_name"]), _identity(row["name"]))

    def exact(self, sku: str | None, model: str | None, package: str | None):
        if key := _identity(sku):
            return "exact_sku", self.by_sku.get(key, [])
        if key := _identity(model):
            rows = self.by_model.get(key, [])
            if package_key := _identity(package):
                return "exact_model_and_package", [
                    row for row in rows if self.search_fields[row["id"]][2] == package_key
                ]
            return "exact_model", rows
        return "none", []

    def search(self, query: str, limit: int = 50):
        key = _identity(query)
        if not key:
            return []
        ranked = []
        for row_id, fields in self.search_fields.items():
            if key in fields:
                rank = 0
            elif any(field.startswith(key) for field in fields):
                rank = 1
            elif any(key in field for field in fields):
                rank = 2
            else:
                continue
            ranked.append((rank, fields[0], row_id))
        return [self.by_id[row_id] for _, _, row_id in sorted(ranked)[:limit]]


def load_inventory_matcher(db: sqlite3.Connection) -> InventoryMatcher:
    return InventoryMatcher(db.execute("""
        SELECT id, sku, name, category, description, package_name, location,
               quantity, updated_at, inventory_managed
          FROM components WHERE deleted=0
         ORDER BY id
    """))


def candidate_summary(row: sqlite3.Row) -> dict[str, object]:
    return {
        "id": row["id"], "sku": row["sku"], "name": row["name"],
        "model": _component_model(row["description"]), "package_name": row["package_name"],
        "quantity": row["quantity"], "location": row["location"],
    }
