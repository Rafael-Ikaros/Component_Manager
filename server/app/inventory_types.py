from __future__ import annotations

from datetime import datetime, timezone
from decimal import Decimal, InvalidOperation
import hashlib
import json
import re
import sqlite3
from typing import Literal
from uuid import uuid4

from fastapi import APIRouter, Depends, HTTPException, Query, status
from pydantic import BaseModel, Field, field_validator, model_validator

from .auth import require_token
from .config import Settings, get_settings
from .database import get_db

router = APIRouter(prefix="/admin-api/inventory", tags=["typed-inventory"], dependencies=[Depends(require_token)])


def _now() -> str:
    return datetime.now(timezone.utc).isoformat()


def _revision(db: sqlite3.Connection) -> int:
    db.execute("INSERT OR IGNORE INTO sync_state(id,current_revision) VALUES(1,0)")
    value = int(db.execute("SELECT current_revision FROM sync_state WHERE id=1").fetchone()[0]) + 1
    db.execute("UPDATE sync_state SET current_revision=? WHERE id=1", (value,))
    return value


def _write_enabled(settings: Settings) -> None:
    if not settings.web_inventory_enabled:
        raise HTTPException(status_code=403, detail="Web inventory editing is disabled.")


def _decimal(value: str | int | float, *, signed: bool = False) -> Decimal:
    try:
        result = Decimal(str(value))
    except (InvalidOperation, ValueError):
        raise HTTPException(status_code=422, detail="Invalid decimal quantity.")
    if not result.is_finite() or (not signed and result <= 0):
        raise HTTPException(status_code=422, detail="Quantity must be a positive finite number.")
    if abs(result) > Decimal("1000000000"):
        raise HTTPException(status_code=422, detail="Quantity exceeds the supported range.")
    return result


def _row(row: sqlite3.Row | None):
    return dict(row) if row is not None else None


COMPONENT_LIBRARY_ROOT_ID = "lcsc-component-library"  # Stable sync identifier retained for installed clients.
FILAMENT_WAREHOUSE_ROOT_ID = "filament-warehouse-root"
MISC_WAREHOUSE_ROOT_ID = "misc-warehouse-root"
WAREHOUSE_ROOT_IDS = {COMPONENT_LIBRARY_ROOT_ID, FILAMENT_WAREHOUSE_ROOT_ID, MISC_WAREHOUSE_ROOT_ID}


def _warehouse_root(db: sqlite3.Connection, group_id: str | None) -> tuple[str | None, int | None]:
    current = group_id
    depth = 0
    seen: set[str] = set()
    while current:
        if current in seen:
            return None, None
        seen.add(current)
        row = db.execute("SELECT parent_id,deleted FROM inventory_groups WHERE id=?", (current,)).fetchone()
        if row is None or row["deleted"]:
            return None, None
        if current in (FILAMENT_WAREHOUSE_ROOT_ID, MISC_WAREHOUSE_ROOT_ID):
            return current, depth
        current = row["parent_id"]
        depth += 1
    return None, None


def _require_leaf_group(db: sqlite3.Connection, group_id: str | None, root_id: str, label: str) -> None:
    root, depth = _warehouse_root(db, group_id)
    if root == root_id == MISC_WAREHOUSE_ROOT_ID and depth == 1:
        if db.execute(
            "SELECT 1 FROM inventory_groups WHERE id=? AND inventory_type='misc' AND source_key LIKE 'parts-location:%'",
            (group_id,),
        ).fetchone():
            return
    if root != root_id or depth != 2:
        message = "零件必须选择对应仓库下的零件仓位或二级分类。" if root_id == MISC_WAREHOUSE_ROOT_ID else f"{label}必须选择对应仓库下的二级分类。"
        raise HTTPException(422, message)


def _component_group_depth(db: sqlite3.Connection, group_id: str | None) -> int | None:
    if not group_id:
        return None
    depth = 0
    current_id = group_id
    seen: set[str] = set()
    while current_id:
        if current_id in seen:
            return None
        seen.add(current_id)
        if current_id == COMPONENT_LIBRARY_ROOT_ID:
            return depth
        row = db.execute(
            "SELECT parent_id,inventory_type,deleted FROM inventory_groups WHERE id=?",
            (current_id,),
        ).fetchone()
        if row is None or row["deleted"] or row["inventory_type"] != "component":
            return None
        current_id = row["parent_id"]
        depth += 1
    return None


def _group_subtree_height(db: sqlite3.Connection, group_id: str) -> int:
    maximum = 0
    pending = [(group_id, 0)]
    while pending:
        parent_id, depth = pending.pop()
        maximum = max(maximum, depth)
        children = db.execute(
            "SELECT id FROM inventory_groups WHERE parent_id=? AND deleted=0",
            (parent_id,),
        ).fetchall()
        pending.extend((str(child["id"]), depth + 1) for child in children)
    return maximum


class GroupDraft(BaseModel):
    id: str = Field(min_length=1, max_length=120)
    inventory_type: Literal["component", "misc"]
    parent_id: str | None = Field(default=None, max_length=120)
    name: str = Field(min_length=1, max_length=200)
    source: Literal["custom"] = "custom"
    source_key: str | None = Field(default=None, max_length=240)
    sort_order: int = Field(default=0, ge=-100000, le=100000)

    @field_validator("name")
    @classmethod
    def trim_name(cls, value: str):
        value = value.strip()
        if not value:
            raise ValueError("Group name must not be blank.")
        return value


class GroupUpdate(BaseModel):
    parent_id: str | None = Field(default=None, max_length=120)
    name: str = Field(min_length=1, max_length=200)
    sort_order: int = Field(default=0, ge=-100000, le=100000)
    expected_updated_at: str


class RuleDraft(BaseModel):
    id: str = Field(default_factory=lambda: str(uuid4()))
    group_id: str
    priority: int = Field(default=100, ge=0, le=100000)
    matcher: dict[str, list[str]]
    enabled: bool = True

    @model_validator(mode="after")
    def matcher_not_empty(self):
        allowed = {"category_contains", "package_contains", "name_contains", "sku_prefix"}
        if not self.matcher or any(key not in allowed for key in self.matcher):
            raise ValueError("Matcher supports category_contains, package_contains, name_contains and sku_prefix.")
        if any(not isinstance(values, list) or len(values) > 100 for values in self.matcher.values()):
            raise ValueError("Each matcher field must contain at most 100 values.")
        return self


class FilamentDraft(BaseModel):
    id: str | None = None
    group_id: str = Field(min_length=1, max_length=120)
    material: str = Field(min_length=1, max_length=80)
    brand: str = Field(min_length=1, max_length=120)
    color_name: str = Field(min_length=1, max_length=120)
    color_hex: str | None = Field(default=None, pattern=r"^#[0-9a-fA-F]{6}$")
    color_stops_json: str | None = None
    rfid_tag_uids_json: str | None = None
    min_stock_g: str = "0"
    diameter_mm: str = "1.75"
    initial_weight_g: str
    remaining_weight_g: str
    spool_weight_g: str | None = None
    sku: str | None = Field(default=None, max_length=120)
    note: str | None = None

    @field_validator("material", "brand", "color_name")
    @classmethod
    def required_text(cls, value: str):
        value = value.strip()
        if not value:
            raise ValueError("This field is required.")
        return value

    @field_validator("rfid_tag_uids_json")
    @classmethod
    def validate_rfid_tags(cls, value):
        from .filament_rfid import normalize_tags
        return normalize_tags(value)

    @field_validator("color_stops_json")
    @classmethod
    def validate_color_stops(cls, value: str | None):
        if value is None or not value.strip():
            return None
        try:
            stops = json.loads(value)
        except (TypeError, json.JSONDecodeError) as exc:
            raise ValueError("Invalid filament color stops.") from exc
        if not isinstance(stops, list) or not 2 <= len(stops) <= 16 or any(
            not isinstance(stop, str) or re.fullmatch(r"#[0-9a-fA-F]{6}", stop) is None for stop in stops
        ):
            raise ValueError("Filament gradients require 2 to 16 HEX color stops.")
        return json.dumps([stop.upper() for stop in stops], separators=(",", ":"))

    @field_validator("diameter_mm", "initial_weight_g", "remaining_weight_g", "spool_weight_g", "min_stock_g")
    @classmethod
    def nonnegative_decimal(cls, value):
        if value is None:
            return value
        try:
            parsed = Decimal(str(value))
        except InvalidOperation as exc:
            raise ValueError("Invalid numeric value.") from exc
        if not parsed.is_finite() or parsed < 0 or parsed > Decimal("1000000"):
            raise ValueError("Numeric value is out of range.")
        return format(parsed.normalize(), "f")

    @model_validator(mode="after")
    def valid_weights(self):
        if Decimal(self.initial_weight_g) <= 0:
            raise ValueError("Initial weight must be greater than zero.")
        if Decimal(self.remaining_weight_g) > Decimal(self.initial_weight_g):
            raise ValueError("Remaining weight cannot exceed initial weight.")
        if Decimal(self.diameter_mm) <= 0:
            raise ValueError("Diameter must be greater than zero.")
        if Decimal(self.min_stock_g) < 0:
            raise ValueError("Minimum stock cannot be negative.")
        return self


class MiscDraft(BaseModel):
    id: str | None = None
    sku: str | None = Field(default=None, max_length=120)
    name: str = Field(min_length=1, max_length=300)
    description: str | None = None
    image_url: str | None = Field(default=None, max_length=2048)
    group_id: str = Field(min_length=1, max_length=120)
    unit: str = Field(default="件", min_length=1, max_length=30)
    quantity: int = Field(default=0, ge=0, le=2147483647)
    min_stock: int = Field(default=0, ge=0, le=2147483647)

    @field_validator("image_url")
    @classmethod
    def validate_image_url(cls, value: str | None):
        if value is None or not value.strip():
            return None
        value = value.strip()
        if re.fullmatch(r"本地图片：[0-9a-f]{64}\.(?:png|jpg)", value):
            return value
        if not value.startswith(("https://", "http://")):
            raise ValueError("图片地址必须使用 HTTP 或 HTTPS，或使用本地图片标识。")
        return value


class TypedMovementDraft(BaseModel):
    movement_type: Literal["inbound", "outbound", "adjustment"]
    quantity: str
    reason: str = Field(min_length=1, max_length=160)
    note: str | None = None
    destination_group_id: str | None = None




@router.get("/groups")
def get_groups(inventory_type: Literal["component", "misc"] = Query("component"), db: sqlite3.Connection = Depends(get_db)):
    rows = db.execute("""SELECT g.*, (SELECT COUNT(*) FROM component_group_assignments a JOIN components c ON c.id=a.component_id WHERE a.group_id=g.id AND a.deleted=0 AND c.deleted=0) AS assigned_components,
        (SELECT COUNT(*) FROM misc_inventory m WHERE m.group_id=g.id AND m.deleted=0) AS item_count
        FROM inventory_groups g WHERE inventory_type=? AND deleted=0 ORDER BY sort_order,name COLLATE NOCASE,id""", (inventory_type,)).fetchall()
    return {"items": [_row(row) for row in rows]}


@router.post("/groups", status_code=status.HTTP_201_CREATED)
def post_group(draft: GroupDraft, settings: Settings = Depends(get_settings), db: sqlite3.Connection = Depends(get_db)):
    _write_enabled(settings)
    now = _now()
    with db:
        parent_id = draft.parent_id
        if draft.inventory_type == "misc" and parent_id is None:
            parent_id = MISC_WAREHOUSE_ROOT_ID
        if draft.parent_id or draft.inventory_type == "misc":
            parent = db.execute("SELECT inventory_type,deleted,source_key FROM inventory_groups WHERE id=?", (parent_id,)).fetchone()
            if parent is None or parent["deleted"] or parent["inventory_type"] != draft.inventory_type:
                raise HTTPException(422, "Parent group is missing or belongs to another inventory tree.")
            if (parent["source_key"] or "").startswith("parts-location:"):
                raise HTTPException(422, "零件仓位下不能再创建子分类。")
        if draft.inventory_type == "component":
            parent_depth = _component_group_depth(db, draft.parent_id)
            if parent_depth is None or parent_depth >= 2:
                raise HTTPException(422, "元件分类最多三级：元件仓库 → 元件类型 → 元件封装。")
        else:
            root_id, parent_depth = _warehouse_root(db, parent_id)
            if root_id not in (FILAMENT_WAREHOUSE_ROOT_ID, MISC_WAREHOUSE_ROOT_ID) or parent_depth is None or parent_depth >= 2:
                raise HTTPException(422, "耗材或其他零件分类最多三级，且必须归属对应仓库。")
        if db.execute("SELECT 1 FROM inventory_groups WHERE id=?", (draft.id,)).fetchone():
            raise HTTPException(409, "Group ID already exists.")
        rev = _revision(db)
        db.execute("""INSERT INTO inventory_groups(id,inventory_type,parent_id,name,source,source_key,sort_order,updated_at,sync_revision)
            VALUES(?,?,?,?,?,?,?,?,?)""", (draft.id,draft.inventory_type,parent_id,draft.name,draft.source,draft.source_key,draft.sort_order,now,rev))
        if draft.inventory_type == "component" and _component_group_depth(db, draft.id) == 2:
            parent_name = db.execute("SELECT name FROM inventory_groups WHERE id=?", (parent_id,)).fetchone()[0]
            db.execute(
                "INSERT INTO storage_locations(id,name,updated_at,deleted) VALUES(?,?,?,0) "
                "ON CONFLICT(id) DO UPDATE SET name=excluded.name,updated_at=excluded.updated_at,deleted=0",
                (draft.id, f"{parent_name} / {draft.name}", now),
            )
    return _row(db.execute("SELECT * FROM inventory_groups WHERE id=?", (draft.id,)).fetchone())


@router.put("/groups/{group_id}")
def put_group(group_id: str, draft: GroupUpdate, settings: Settings = Depends(get_settings), db: sqlite3.Connection = Depends(get_db)):
    _write_enabled(settings)
    with db:
        current = db.execute("SELECT * FROM inventory_groups WHERE id=? AND deleted=0", (group_id,)).fetchone()
        if current is None:
            raise HTTPException(404, "Group not found.")
        if group_id in WAREHOUSE_ROOT_IDS:
            raise HTTPException(422, "仓库根节点固定保留，不能重命名或移动。")
        if current["updated_at"] != draft.expected_updated_at:
            raise HTTPException(409, "Group changed on another device.")
        if draft.parent_id == group_id:
            raise HTTPException(422, "A group cannot be its own parent.")
        if draft.parent_id:
            parent = db.execute("SELECT inventory_type,deleted,source_key FROM inventory_groups WHERE id=?", (draft.parent_id,)).fetchone()
            if parent is None or parent["deleted"] or parent["inventory_type"] != current["inventory_type"]:
                raise HTTPException(422, "Invalid parent group.")
            if (parent["source_key"] or "").startswith("parts-location:"):
                raise HTTPException(422, "零件仓位下不能再创建子分类。")
        if (current["source_key"] or "").startswith("parts-location:") and draft.parent_id != MISC_WAREHOUSE_ROOT_ID:
            raise HTTPException(422, "零件仓位必须直接位于零件仓库下。")
        descendants = {group_id}
        pending = [group_id]
        while pending:
            children = [str(x[0]) for x in db.execute(
                "SELECT id FROM inventory_groups WHERE parent_id=? AND deleted=0", (pending.pop(),)
            )]
            if descendants.intersection(children):
                raise HTTPException(422, "Invalid category cycle.")
            descendants.update(children)
            pending.extend(children)
        if draft.parent_id in descendants:
            raise HTTPException(422, "A group cannot be moved beneath its descendant.")
        if current["inventory_type"] == "component":
            parent_depth = _component_group_depth(db, draft.parent_id)
            subtree_height = _group_subtree_height(db, group_id)
            if parent_depth is None or parent_depth + 1 + subtree_height > 2:
                raise HTTPException(422, "元件分类最多三级：元件仓库 → 元件类型 → 元件封装。")
        else:
            current_root, _ = _warehouse_root(db, group_id)
            parent_root, parent_depth = _warehouse_root(db, draft.parent_id)
            subtree_height = _group_subtree_height(db, group_id)
            if current_root not in (FILAMENT_WAREHOUSE_ROOT_ID, MISC_WAREHOUSE_ROOT_ID) or parent_root != current_root or parent_depth is None or parent_depth + 1 + subtree_height > 2:
                raise HTTPException(422, "分类必须留在原仓库分支内，且最多三级。")
        now = _now()
        rev = _revision(db)
        db.execute("UPDATE inventory_groups SET parent_id=?,name=?,sort_order=?,updated_at=?,sync_revision=? WHERE id=?",
            (draft.parent_id,draft.name.strip(),draft.sort_order,now,rev,group_id))
        if current["inventory_type"] == "component":
            depth = _component_group_depth(db, group_id)
            if depth == 1:
                # A first-level component type rename must update both the legacy
                # component.category field and every child package's location label.
                db.execute(
                    "UPDATE components SET category=?,updated_at=?,sync_revision=? WHERE deleted=0 AND "
                    "(id IN (SELECT a.component_id FROM component_group_assignments a "
                    "JOIN inventory_groups leaf ON leaf.id=a.group_id AND leaf.deleted=0 "
                    "WHERE a.deleted=0 AND leaf.parent_id=?) OR (category=? AND NOT EXISTS "
                    "(SELECT 1 FROM component_group_assignments active WHERE active.component_id=components.id AND active.deleted=0)))",
                    (draft.name.strip(), now, rev, group_id, current["name"]),
                )
                package_locations = db.execute(
                    "SELECT package.id,package.name FROM inventory_groups package "
                    "JOIN inventory_groups kind ON kind.id=package.parent_id AND kind.deleted=0 "
                    "WHERE package.parent_id=? AND package.deleted=0", (group_id,),
                ).fetchall()
                for package in package_locations:
                    db.execute(
                        "UPDATE storage_locations SET name=?,updated_at=? WHERE id=? AND name=? AND deleted=0",
                        (f"{draft.name.strip()} / {package['name']}", now, package["id"], f"{current['name']} / {package['name']}"),
                    )
            elif depth == 2:
                parent_name = db.execute("SELECT name FROM inventory_groups WHERE id=?", (draft.parent_id,)).fetchone()[0]
                old_parent = db.execute("SELECT name FROM inventory_groups WHERE id=?", (current["parent_id"],)).fetchone()
                db.execute(
                    "UPDATE components SET package_name=?,updated_at=?,sync_revision=? WHERE deleted=0 AND "
                    "(id IN (SELECT component_id FROM component_group_assignments WHERE group_id=? AND deleted=0) "
                    "OR (category=? AND package_name=? AND NOT EXISTS "
                    "(SELECT 1 FROM component_group_assignments active WHERE active.component_id=components.id AND active.deleted=0)))",
                    (draft.name.strip(), now, rev, group_id, parent_name, current["name"]),
                )
                db.execute(
                    "UPDATE storage_locations SET name=?,updated_at=? WHERE id=? AND name=? AND deleted=0",
                    (f"{parent_name} / {draft.name.strip()}", now, group_id,
                     f"{old_parent[0]} / {current['name']}" if old_parent else None),
                )
        else:
            root_id, depth = _warehouse_root(db, group_id)
            if root_id == FILAMENT_WAREHOUSE_ROOT_ID and depth == 1:
                # Brand is the first-level grouping key; stock rows mirror its name.
                db.execute(
                    "UPDATE filament_inventory SET brand=?,updated_at=?,sync_revision=? WHERE deleted=0 AND group_id IN "
                    "(SELECT id FROM inventory_groups WHERE parent_id=? AND deleted=0)",
                    (draft.name.strip(), now, rev, group_id),
                )
            elif root_id == FILAMENT_WAREHOUSE_ROOT_ID and depth == 2:
                # Material is a shared second-level value, independent of brand.
                db.execute(
                    "UPDATE filament_inventory SET material=?,updated_at=?,sync_revision=? WHERE deleted=0 AND group_id=?",
                    (draft.name.strip(), now, rev, group_id),
                )
    return _row(db.execute("SELECT * FROM inventory_groups WHERE id=?", (group_id,)).fetchone())


@router.delete("/groups/{group_id}")
def delete_group(group_id: str, settings: Settings = Depends(get_settings), db: sqlite3.Connection = Depends(get_db)):
    _write_enabled(settings)
    with db:
        row = db.execute("SELECT * FROM inventory_groups WHERE id=? AND deleted=0", (group_id,)).fetchone()
        if row is None: raise HTTPException(404, "Group not found.")
        if group_id in WAREHOUSE_ROOT_IDS:
            raise HTTPException(422, "仓库根节点固定保留，不能删除。")
        children = db.execute("SELECT COUNT(*) FROM inventory_groups WHERE parent_id=? AND deleted=0", (group_id,)).fetchone()[0]
        assigned = db.execute("SELECT COUNT(*) FROM component_group_assignments a JOIN components c ON c.id=a.component_id WHERE a.group_id=? AND a.deleted=0 AND c.deleted=0", (group_id,)).fetchone()[0]
        items = db.execute("SELECT (SELECT COUNT(*) FROM misc_inventory WHERE group_id=? AND deleted=0) + (SELECT COUNT(*) FROM filament_inventory WHERE group_id=? AND deleted=0)", (group_id, group_id)).fetchone()[0]
        if children or assigned or items: raise HTTPException(409, "Move child groups and inventory items before deleting this group.")
        now = _now(); rev = _revision(db)
        db.execute("UPDATE inventory_groups SET deleted=1,updated_at=?,sync_revision=? WHERE id=?", (now,rev,group_id))
    return {"id": group_id, "deleted": True, "updated_at": now}


def _component_suggested_group(db: sqlite3.Connection, component_id: str, *, create_missing: bool = False):
    component = db.execute("SELECT id,sku,name,category,package_name FROM components WHERE id=? AND deleted=0", (component_id,)).fetchone()
    if component is None:
        raise HTTPException(404, "Component not found.")

    type_group = None
    method = "automatic"
    confidence = 85
    rules = db.execute("SELECT * FROM inventory_group_rules WHERE enabled=1 AND deleted=0 ORDER BY priority,id").fetchall()
    fields = {
        "category_contains": str(component["category"] or "").casefold(),
        "package_contains": str(component["package_name"] or "").casefold(),
        "name_contains": str(component["name"] or "").casefold(),
        "sku_prefix": str(component["sku"] or "").casefold(),
    }
    for rule in rules:
        matcher = json.loads(rule["matcher_json"])
        if not all(any((fields[key].startswith(v.casefold()) if key == "sku_prefix" else v.casefold() in fields[key]) for v in values) for key, values in matcher.items()):
            continue
        target_id = str(rule["group_id"])
        target_depth = _component_group_depth(db, target_id)
        if target_depth == 2:
            return {"group_id": target_id, "method": "rule", "confidence": 100}
        if target_depth == 1:
            type_group = db.execute("SELECT * FROM inventory_groups WHERE id=? AND deleted=0", (target_id,)).fetchone()
            method = "rule"
            confidence = 100
            break

    if type_group is None:
        category = str(component["category"] or "").casefold()
        roots = db.execute("SELECT * FROM inventory_groups WHERE inventory_type='component' AND parent_id='lcsc-component-library' AND deleted=0 ORDER BY sort_order").fetchall()
        keywords = {
            "resistor": ("resistor", "电阻"), "capacitor": ("capacitor", "电容"),
            "inductor": ("inductor", "电感"), "diode": ("diode", "二极管"),
            "transistor": ("transistor", "mosfet", "三极管", "晶体管"),
            "ic": ("integrated circuit", "集成电路", "芯片"),
            "connector": ("connector", "连接器", "插座", "端子"),
            "sensor": ("sensor", "传感器"), "switch": ("switch", "开关"),
            "power": ("power", "电源管理", "稳压"),
            "protection": ("protection", "保护器件", "保险丝", "过压保护"),
            "other": ("其他", "other", "miscellaneous"),
        }
        chosen = None
        for key, tokens in keywords.items():
            matched = any(token in category for token in tokens)
            if key == "ic" and re.search(r"\bic(?:s)?\b", category):
                matched = True
            if matched:
                chosen = next((row for row in roots if row["source_key"] == key or row["id"] == f"lcsc-root-{key}"), None)
                break
        if chosen is None:
            category_label = str(component["category"] or "").strip()
            chosen = next((row for row in roots if str(row["name"]).casefold() == category_label.casefold()), None)
        if chosen is None:
            return None
        type_group = chosen

    package_name = str(component["package_name"] or "").strip()
    if not package_name:
        return None
    digest = hashlib.sha256(package_name.casefold().encode("utf-8")).hexdigest()[:24]
    package_id = f"auto-package-{type_group['id']}-{digest}"
    package = db.execute("SELECT * FROM inventory_groups WHERE id=? AND deleted=0", (package_id,)).fetchone()
    if package is None and create_missing:
        now = _now()
        revision = _revision(db)
        db.execute(
            "INSERT INTO inventory_groups(id,inventory_type,parent_id,name,source,source_key,sort_order,updated_at,deleted,sync_revision) "
            "VALUES(?,?,?,?,?,?,0,?,0,?)",
            (package_id, "component", type_group["id"], package_name, "custom", f"package:{package_name}", now, revision),
        )
        parent_name = str(type_group["name"])
        db.execute(
            "INSERT INTO storage_locations(id,name,updated_at,deleted) VALUES(?,?,?,0) "
            "ON CONFLICT(id) DO UPDATE SET name=excluded.name,updated_at=excluded.updated_at,deleted=0",
            (package_id, f"{parent_name} / {package_name}", now),
        )
        package = db.execute("SELECT * FROM inventory_groups WHERE id=? AND deleted=0", (package_id,)).fetchone()
    if package is None:
        return None
    return {"group_id": package_id, "method": method, "confidence": confidence}


def classify_missing_components(db: sqlite3.Connection, component_ids: list[str]) -> int:
    """Classify newly synced components while preserving every existing/manual assignment."""
    created = 0
    for component_id in dict.fromkeys(component_ids):
        component = db.execute("SELECT 1 FROM components WHERE id=? AND deleted=0", (component_id,)).fetchone()
        if component is None:
            continue
        existing = db.execute("SELECT 1 FROM component_group_assignments WHERE component_id=? AND deleted=0", (component_id,)).fetchone()
        if existing is not None:
            continue
        suggestion = _component_suggested_group(db, component_id, create_missing=True)
        if suggestion is None:
            continue
        now = _now()
        revision = _revision(db)
        db.execute("""INSERT INTO component_group_assignments(
            component_id,group_id,classification_method,confidence,updated_at,deleted,sync_revision
        ) VALUES(?,?,?,?,?,0,?) ON CONFLICT(component_id) DO UPDATE SET
            group_id=excluded.group_id,classification_method=excluded.classification_method,
            confidence=excluded.confidence,updated_at=excluded.updated_at,deleted=0,
            sync_revision=excluded.sync_revision""",
            (component_id, suggestion["group_id"], suggestion["method"], suggestion["confidence"], now, revision))
        created += 1
    return created


@router.get("/components/{component_id}/assignment")
def get_component_assignment(component_id: str, db: sqlite3.Connection = Depends(get_db)):
    if db.execute("SELECT 1 FROM components WHERE id=? AND deleted=0", (component_id,)).fetchone() is None:
        raise HTTPException(404, "Component not found.")
    assignment = db.execute("SELECT * FROM component_group_assignments WHERE component_id=? AND deleted=0", (component_id,)).fetchone()
    suggestion = _component_suggested_group(db, component_id, create_missing=False) if assignment is None else None
    return {"assignment": _row(assignment), "suggestion": suggestion}


@router.post("/components/{component_id}/classify")
def classify_component(component_id: str, apply: bool = False, settings: Settings = Depends(get_settings), db: sqlite3.Connection = Depends(get_db)):
    if apply:
        _write_enabled(settings)
    suggestion = _component_suggested_group(db, component_id, create_missing=apply)
    if suggestion is None: raise HTTPException(422, "No classification candidate is available.")
    group = db.execute("SELECT * FROM inventory_groups WHERE id=?", (suggestion["group_id"],)).fetchone()
    result = {**suggestion, "group": _row(group)}
    if apply:
        _write_enabled(settings)
        now = _now()
        with db:
            rev = _revision(db)
            db.execute("INSERT INTO component_group_assignments(component_id,group_id,classification_method,confidence,updated_at,deleted,sync_revision) VALUES(?,?,?,?,?,0,?) ON CONFLICT(component_id) DO UPDATE SET group_id=excluded.group_id,classification_method=excluded.classification_method,confidence=excluded.confidence,updated_at=excluded.updated_at,deleted=0,sync_revision=excluded.sync_revision",
                (component_id,suggestion["group_id"],suggestion["method"],suggestion["confidence"],now,rev))
            # The assignment table is a normalized projection and is exported in PACK.
        result["applied"] = True
    else: result["applied"] = False
    return result


@router.get("/classification-migration/preview")
def classification_migration_preview(db: sqlite3.Connection = Depends(get_db)):
    total = int(db.execute("SELECT COUNT(*) FROM components WHERE deleted=0").fetchone()[0])
    rows = db.execute(
        "SELECT c.id FROM components c LEFT JOIN component_group_assignments a "
        "ON a.component_id=c.id AND a.deleted=0 "
        "WHERE c.deleted=0 AND a.component_id IS NULL ORDER BY c.id"
    ).fetchall()
    pending = len(rows)
    counts: dict[str, int] = {}
    unclassified = 0
    for row in rows:
        suggestion = _component_suggested_group(db, row["id"], create_missing=False)
        if suggestion is None:
            unclassified += 1
            continue
        group = db.execute("SELECT name FROM inventory_groups WHERE id=?", (suggestion["group_id"],)).fetchone()
        name = str(group["name"]) if group else "未知分类"
        counts[name] = counts.get(name, 0) + 1
    return {"total_components": total, "pending_components": pending, "already_classified": total - pending, "unclassified": unclassified, "suggested_groups": counts}


@router.post("/classification-migration/apply")
def apply_classification_migration(settings: Settings = Depends(get_settings), db: sqlite3.Connection = Depends(get_db)):
    _write_enabled(settings)
    now = _now()
    migrated = 0
    skipped = 0
    with db:
        rows = db.execute("SELECT id FROM components WHERE deleted=0 ORDER BY id").fetchall()
        for row in rows:
            existing = db.execute("SELECT classification_method FROM component_group_assignments WHERE component_id=?", (row["id"],)).fetchone()
            if existing is not None and existing["classification_method"] == "manual":
                skipped += 1
                continue
            suggestion = _component_suggested_group(db, row["id"], create_missing=True)
            if suggestion is None:
                skipped += 1
                continue
            revision = _revision(db)
            db.execute("INSERT INTO component_group_assignments(component_id,group_id,classification_method,confidence,updated_at,sync_revision) VALUES(?,?,?,?,?,?) ON CONFLICT(component_id) DO UPDATE SET group_id=excluded.group_id,classification_method=excluded.classification_method,confidence=excluded.confidence,updated_at=excluded.updated_at,sync_revision=excluded.sync_revision", (row["id"], suggestion["group_id"], suggestion["method"], suggestion["confidence"], now, revision))
            migrated += 1
    return {"migrated": migrated, "skipped": skipped, "completed_at": now}


class AssignmentDraft(BaseModel):
    group_id: str


@router.put("/components/{component_id}/assignment")
def assign_component(component_id: str, draft: AssignmentDraft, settings: Settings = Depends(get_settings), db: sqlite3.Connection = Depends(get_db)):
    _write_enabled(settings)
    if db.execute("SELECT 1 FROM components WHERE id=? AND deleted=0", (component_id,)).fetchone() is None:
        raise HTTPException(404, "Component not found.")
    if db.execute("SELECT 1 FROM inventory_groups WHERE id=? AND inventory_type='component' AND deleted=0", (draft.group_id,)).fetchone() is None:
        raise HTTPException(422, "封装必须选择有效的元件二级分类。")
    if _component_group_depth(db, draft.group_id) != 2:
        raise HTTPException(422, "封装必须位于元件种类下的二级分类。")
    now = _now()
    with db:
        parent = db.execute("SELECT parent_id,name FROM inventory_groups WHERE id=?", (draft.group_id,)).fetchone()
        type_name = db.execute("SELECT name FROM inventory_groups WHERE id=?", (parent["parent_id"],)).fetchone()[0]
        rev = _revision(db)
        db.execute("INSERT INTO component_group_assignments(component_id,group_id,classification_method,confidence,updated_at,deleted,sync_revision) VALUES(?,?,'manual',100,?,0,?) ON CONFLICT(component_id) DO UPDATE SET group_id=excluded.group_id,classification_method='manual',confidence=100,updated_at=excluded.updated_at,deleted=0,sync_revision=excluded.sync_revision",
            (component_id, draft.group_id, now, rev))
        db.execute(
            "UPDATE components SET category=?,package_name=?,updated_at=?,sync_revision=? "
            "WHERE id=? AND (category<>? OR package_name<>?)",
            (type_name, parent["name"], now, rev, component_id, type_name, parent["name"]),
        )
    return {"component_id": component_id, "group_id": draft.group_id, "classification_method": "manual", "confidence": 100, "updated_at": now}


@router.get("/groups/{group_id}/components")
def get_group_components(group_id: str, db: sqlite3.Connection = Depends(get_db)):
    if db.execute("SELECT 1 FROM inventory_groups WHERE id=? AND inventory_type='component' AND deleted=0", (group_id,)).fetchone() is None:
        raise HTTPException(404, "Group not found.")
    rows = db.execute("SELECT c.id,c.sku,c.name,c.category,c.package_name,c.location,c.quantity,c.min_stock,c.updated_at,a.classification_method,a.confidence FROM component_group_assignments a JOIN components c ON c.id=a.component_id WHERE a.group_id=? AND a.deleted=0 AND c.deleted=0 ORDER BY c.name COLLATE NOCASE,c.sku", (group_id,)).fetchall()
    return {"items": [dict(row) for row in rows]}


@router.get("/rules")
def get_rules(db: sqlite3.Connection = Depends(get_db)):
    rows = db.execute("SELECT * FROM inventory_group_rules WHERE deleted=0 ORDER BY priority,id").fetchall()
    return {"items": [{**_row(r), "matcher": json.loads(r["matcher_json"])} for r in rows]}


@router.post("/rules", status_code=201)
def post_rule(draft: RuleDraft, settings: Settings = Depends(get_settings), db: sqlite3.Connection = Depends(get_db)):
    _write_enabled(settings)
    if db.execute("SELECT 1 FROM inventory_groups WHERE id=? AND inventory_type='component' AND deleted=0", (draft.group_id,)).fetchone() is None:
        raise HTTPException(422, "Rule target must be an active component group.")
    now = _now(); rev = _revision(db)
    with db:
        db.execute("INSERT INTO inventory_group_rules(id,group_id,priority,matcher_json,enabled,updated_at,sync_revision) VALUES(?,?,?,?,?,?,?) ON CONFLICT(id) DO UPDATE SET group_id=excluded.group_id,priority=excluded.priority,matcher_json=excluded.matcher_json,enabled=excluded.enabled,updated_at=excluded.updated_at,sync_revision=excluded.sync_revision",
            (draft.id,draft.group_id,draft.priority,json.dumps(draft.matcher,ensure_ascii=False,sort_keys=True),int(draft.enabled),now,rev))
    return {"id":draft.id,"group_id":draft.group_id,"priority":draft.priority,"matcher":draft.matcher,"enabled":draft.enabled,"updated_at":now}


@router.delete("/rules/{rule_id}")
def delete_rule(rule_id: str, settings: Settings = Depends(get_settings), db: sqlite3.Connection = Depends(get_db)):
    _write_enabled(settings)
    now = _now(); rev = _revision(db)
    with db:
        cur = db.execute("UPDATE inventory_group_rules SET deleted=1,updated_at=?,sync_revision=? WHERE id=? AND deleted=0", (now,rev,rule_id))
        if cur.rowcount == 0: raise HTTPException(404, "Rule not found.")
    return {"id":rule_id,"deleted":True}


@router.get("/filaments")
def get_filaments(q: str | None = None, db: sqlite3.Connection = Depends(get_db)):
    if q:
        rows = db.execute("SELECT * FROM filament_inventory WHERE deleted=0 AND (material LIKE ? OR brand LIKE ? OR color_name LIKE ? OR sku LIKE ?) ORDER BY updated_at DESC", tuple([f"%{q}%"]*4)).fetchall()
    else: rows = db.execute("SELECT * FROM filament_inventory WHERE deleted=0 ORDER BY brand,material,color_name,id").fetchall()
    return {"items": [_row(r) for r in rows]}


def _validate_filament_bindings(db):
    from .filament_rfid import validate_bindings
    try:
        validate_bindings(db)
    except ValueError as error:
        raise HTTPException(409, str(error)) from error


@router.get("/filaments/by-rfid/{uid}")
def filament_by_rfid(uid: str, db: sqlite3.Connection = Depends(get_db)):
    from .filament_rfid import normalize_tags, tag_uids
    try:
        normalized = json.loads(normalize_tags(json.dumps([uid])))[0]
    except ValueError as error:
        raise HTTPException(422, str(error)) from error
    for row in db.execute("SELECT * FROM filament_inventory WHERE deleted=0"):
        if normalized in tag_uids(row):
            return _row(row)
    raise HTTPException(404, "RFID tag is not registered.")


@router.post("/filaments", status_code=201)
def create_filament(draft: FilamentDraft, settings: Settings = Depends(get_settings), db: sqlite3.Connection = Depends(get_db)):
    """Create one independent spool. Adding filament stock always means importing a new spool."""
    _write_enabled(settings)
    item_id = draft.id or f"filament-{uuid4()}"; now = _now(); rev = _revision(db)
    with db:
        if db.execute("SELECT 1 FROM filament_inventory WHERE id=?", (item_id,)).fetchone(): raise HTTPException(409,"Filament ID already exists.")
        group_id = draft.group_id
        _require_leaf_group(db, group_id, FILAMENT_WAREHOUSE_ROOT_ID, "3D 耗材")
        db.execute("""INSERT INTO filament_inventory(id,material,brand,color_name,color_hex,color_stops_json,diameter_mm,initial_weight_g,remaining_weight_g,min_stock_g,spool_weight_g,sku,note,group_id,updated_at,sync_revision)
            VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)""", (item_id,draft.material,draft.brand,draft.color_name,draft.color_hex,draft.color_stops_json,draft.diameter_mm,draft.initial_weight_g,draft.remaining_weight_g,draft.min_stock_g,draft.spool_weight_g,draft.sku,draft.note,group_id,now,rev))
        db.execute("UPDATE filament_inventory SET rfid_tag_uids_json=? WHERE id=?", (draft.rfid_tag_uids_json, item_id))
        _validate_filament_bindings(db)
        movement_id = f"move-{uuid4()}"
        db.execute("INSERT INTO typed_inventory_movements(id,inventory_type,item_id,movement_type,quantity,unit,reason,happened_at,updated_at,sync_revision) VALUES(?,?,?,?,?,?,?,?,?,?)", (movement_id,"filament",item_id,"inbound",draft.remaining_weight_g,"g","导入耗材初始入库",now,now,rev))
    return _row(db.execute("SELECT * FROM filament_inventory WHERE id=?", (item_id,)).fetchone())


@router.put("/filaments/{item_id}")
def update_filament(item_id: str, draft: FilamentDraft, settings: Settings = Depends(get_settings), db: sqlite3.Connection = Depends(get_db)):
    _write_enabled(settings)
    now = _now(); rev = _revision(db)
    with db:
        existing = db.execute("SELECT * FROM filament_inventory WHERE id=? AND deleted=0",(item_id,)).fetchone()
        if existing is None: raise HTTPException(404,"Filament not found.")
        if Decimal(draft.remaining_weight_g) > Decimal(draft.initial_weight_g): raise HTTPException(422,"Remaining weight exceeds initial weight.")
        group_id = draft.group_id
        _require_leaf_group(db, group_id, FILAMENT_WAREHOUSE_ROOT_ID, "3D 耗材")
        old_remaining = Decimal(existing["remaining_weight_g"])
        new_remaining = Decimal(draft.remaining_weight_g)
        db.execute("""UPDATE filament_inventory SET material=?,brand=?,color_name=?,color_hex=?,color_stops_json=?,diameter_mm=?,initial_weight_g=?,remaining_weight_g=?,min_stock_g=?,spool_weight_g=?,sku=?,note=?,group_id=?,updated_at=?,sync_revision=? WHERE id=?""",
            (draft.material,draft.brand,draft.color_name,draft.color_hex,draft.color_stops_json,draft.diameter_mm,draft.initial_weight_g,draft.remaining_weight_g,draft.min_stock_g,draft.spool_weight_g,draft.sku,draft.note,group_id,now,rev,item_id))
        difference = new_remaining - old_remaining
        if "rfid_tag_uids_json" in draft.model_fields_set:
            db.execute("UPDATE filament_inventory SET rfid_tag_uids_json=? WHERE id=?", (draft.rfid_tag_uids_json, item_id))
        _validate_filament_bindings(db)
        if difference != 0:
            db.execute("INSERT INTO typed_inventory_movements(id,inventory_type,item_id,movement_type,quantity,unit,reason,happened_at,updated_at,sync_revision) VALUES(?,?,?,?,?,?,?,?,?,?)",
                (f"move-{uuid4()}","filament",item_id,"adjustment",format(difference.normalize(),"f"),"g","编辑耗材时调整余量",now,now,rev))
    return _row(db.execute("SELECT * FROM filament_inventory WHERE id=?",(item_id,)).fetchone())


@router.post("/filaments/{item_id}/movements", status_code=201)
def filament_movement(item_id: str, draft: TypedMovementDraft, settings: Settings = Depends(get_settings), db: sqlite3.Connection = Depends(get_db)):
    _write_enabled(settings)
    if draft.movement_type == "inbound":
        raise HTTPException(422, "Filament can only be added by importing a new spool; inbound replenishment is disabled.")
    qty = _decimal(draft.quantity, signed=draft.movement_type == "adjustment")
    now = _now(); movement_id = f"move-{uuid4()}"
    with db:
        item = db.execute("SELECT * FROM filament_inventory WHERE id=? AND deleted=0",(item_id,)).fetchone()
        if item is None: raise HTTPException(404,"Filament not found.")
        delta = -qty if draft.movement_type == "outbound" else qty
        remaining = Decimal(item["remaining_weight_g"]) + delta
        if remaining < 0: raise HTTPException(409,"Insufficient filament remaining weight.")
        if remaining > Decimal(item["initial_weight_g"]): raise HTTPException(422,"Remaining weight cannot exceed initial weight.")
        rev = _revision(db)
        db.execute("UPDATE filament_inventory SET remaining_weight_g=?,updated_at=?,sync_revision=? WHERE id=?",(format(remaining.normalize(),"f"),now,rev,item_id))
        db.execute("INSERT INTO typed_inventory_movements(id,inventory_type,item_id,movement_type,quantity,unit,reason,note,happened_at,updated_at,sync_revision) VALUES(?,?,?,?,?,?,?,?,?,?,?)",
            (movement_id,"filament",item_id,draft.movement_type,format(qty.normalize(),"f"),"g",draft.reason,draft.note,now,now,rev))
    return {"id":movement_id,"item_id":item_id,"movement_type":draft.movement_type,"quantity":format(qty.normalize(),"f"),"remaining_weight_g":format(remaining.normalize(),"f"),"updated_at":now}


@router.delete("/filaments/{item_id}")
def delete_filament(item_id: str, settings: Settings = Depends(get_settings), db: sqlite3.Connection = Depends(get_db)):
    _write_enabled(settings); now=_now(); rev=_revision(db)
    with db:
        cur=db.execute("UPDATE filament_inventory SET deleted=1,updated_at=?,sync_revision=? WHERE id=? AND deleted=0",(now,rev,item_id))
        if not cur.rowcount: raise HTTPException(404,"Filament not found.")
    return {"id":item_id,"deleted":True,"updated_at":now}


@router.get("/misc")
def get_misc(q: str | None = None, group_id: str | None = None, db: sqlite3.Connection = Depends(get_db)):
    where=["m.deleted=0"]; args=[]
    if q: where.append("(m.name LIKE ? OR m.sku LIKE ? OR m.description LIKE ?)"); args.extend([f"%{q}%"]*3)
    if group_id: where.append("m.group_id=?"); args.append(group_id)
    rows=db.execute("SELECT m.*,g.name AS group_name FROM misc_inventory m LEFT JOIN inventory_groups g ON g.id=m.group_id WHERE "+" AND ".join(where)+" ORDER BY m.name COLLATE NOCASE,m.id",args).fetchall()
    return {"items":[_row(r) for r in rows]}


@router.post("/misc", status_code=201)
def create_misc(draft: MiscDraft, settings: Settings=Depends(get_settings), db: sqlite3.Connection=Depends(get_db)):
    _write_enabled(settings)
    group_id = draft.group_id
    _require_leaf_group(db, group_id, MISC_WAREHOUSE_ROOT_ID, "零件")
    item_id=draft.id or f"misc-{uuid4()}"; now=_now(); rev=_revision(db)
    with db:
        db.execute("INSERT INTO misc_inventory(id,sku,name,description,image_url,group_id,unit,quantity,min_stock,updated_at,sync_revision) VALUES(?,?,?,?,?,?,?,?,?,?,?)",
            (item_id,draft.sku,draft.name.strip(),draft.description,draft.image_url,group_id,draft.unit,draft.quantity,draft.min_stock,now,rev))
        if draft.quantity > 0:
            db.execute("INSERT INTO typed_inventory_movements(id,inventory_type,item_id,movement_type,quantity,unit,reason,source_group_id,destination_group_id,happened_at,updated_at,sync_revision) VALUES(?,?,?,?,?,?,?,?,?,?,?,?)", (f"move-{uuid4()}","misc",item_id,"inbound",str(draft.quantity),draft.unit,"初始入库",None,draft.group_id,now,now,rev))
    return _row(db.execute("SELECT * FROM misc_inventory WHERE id=?",(item_id,)).fetchone())


@router.put("/misc/{item_id}")
def update_misc(item_id: str,draft: MiscDraft,settings: Settings=Depends(get_settings),db: sqlite3.Connection=Depends(get_db)):
    _write_enabled(settings)
    group_id = draft.group_id
    _require_leaf_group(db, group_id, MISC_WAREHOUSE_ROOT_ID, "零件")
    now=_now();rev=_revision(db)
    with db:
        existing = db.execute("SELECT * FROM misc_inventory WHERE id=? AND deleted=0",(item_id,)).fetchone()
        if existing is None: raise HTTPException(404,"Item not found.")
        if draft.quantity != int(existing["quantity"]):
            raise HTTPException(409,"Use the inbound/outbound movement endpoint to change stock quantity.")
        if existing["group_id"] is not None and group_id != existing["group_id"]:
            raise HTTPException(409,"Use an adjustment movement to move an item between storage groups.")
        db.execute("UPDATE misc_inventory SET sku=?,name=?,description=?,image_url=?,group_id=?,unit=?,quantity=?,min_stock=?,updated_at=?,sync_revision=? WHERE id=?",
            (draft.sku,draft.name.strip(),draft.description,draft.image_url,group_id,draft.unit,int(existing["quantity"]),draft.min_stock,now,rev,item_id))
    return _row(db.execute("SELECT * FROM misc_inventory WHERE id=?",(item_id,)).fetchone())


@router.post("/misc/{item_id}/movements",status_code=201)
def misc_movement(item_id:str,draft:TypedMovementDraft,settings:Settings=Depends(get_settings),db:sqlite3.Connection=Depends(get_db)):
    _write_enabled(settings)
    qty=_decimal(draft.quantity,signed=draft.movement_type=="adjustment")
    if qty != qty.to_integral_value(): raise HTTPException(422,"Miscellaneous item quantities must be whole numbers.")
    now=_now();movement_id=f"move-{uuid4()}"
    with db:
        item=db.execute("SELECT * FROM misc_inventory WHERE id=? AND deleted=0",(item_id,)).fetchone()
        if item is None: raise HTTPException(404,"Item not found.")
        delta=int(qty) if draft.movement_type!="outbound" else -int(qty)
        quantity=int(item["quantity"])+delta
        if quantity<0: raise HTTPException(409,"Insufficient stock.")
        group_id=draft.destination_group_id or item["group_id"]
        if group_id:
            _require_leaf_group(db, group_id, MISC_WAREHOUSE_ROOT_ID, "其他零件")
        rev=_revision(db)
        db.execute("UPDATE misc_inventory SET quantity=?,group_id=?,updated_at=?,sync_revision=? WHERE id=?",(quantity,group_id,now,rev,item_id))
        db.execute("INSERT INTO typed_inventory_movements(id,inventory_type,item_id,movement_type,quantity,unit,reason,note,source_group_id,destination_group_id,happened_at,updated_at,sync_revision) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)",
            (movement_id,"misc",item_id,draft.movement_type,str(qty),item["unit"],draft.reason,draft.note,item["group_id"],group_id,now,now,rev))
    return {"id":movement_id,"item_id":item_id,"quantity":quantity,"unit":item["unit"],"group_id":group_id,"updated_at":now}


@router.delete("/misc/{item_id}")
def delete_misc(item_id:str,settings:Settings=Depends(get_settings),db:sqlite3.Connection=Depends(get_db)):
    _write_enabled(settings);now=_now();rev=_revision(db)
    with db:
        cur=db.execute("UPDATE misc_inventory SET deleted=1,updated_at=?,sync_revision=? WHERE id=? AND deleted=0",(now,rev,item_id))
        if not cur.rowcount: raise HTTPException(404,"Item not found.")
    return {"id":item_id,"deleted":True,"updated_at":now}


@router.get("/movements")
def get_typed_movements(
    inventory_type: Literal["filament", "misc"] | None = None,
    item_id: str | None = None,
    limit: int = Query(100, ge=1, le=500),
    db: sqlite3.Connection = Depends(get_db),
):
    where = ["m.deleted=0"]
    args = []
    if inventory_type:
        where.append("m.inventory_type=?")
        args.append(inventory_type)
    if item_id:
        where.append("m.item_id=?")
        args.append(item_id)
    args.append(limit)
    # Archived stock rows still supply a name for their movement history.
    rows = db.execute(
        "SELECT m.*, p.name AS part_name, f.brand AS spool_brand, f.material AS spool_material, "
        "f.color_name AS spool_color, s.name AS source_location_name FROM typed_inventory_movements m "
        "LEFT JOIN misc_inventory p ON m.inventory_type='misc' AND p.id=m.item_id "
        "LEFT JOIN filament_inventory f ON m.inventory_type='filament' AND f.id=m.item_id "
        "LEFT JOIN storage_locations s ON m.inventory_type='misc' AND m.movement_type='adjustment' AND s.id=m.source_group_id "
        "WHERE " + " AND ".join(where) + " ORDER BY m.happened_at DESC, m.id DESC LIMIT ?",
        args,
    ).fetchall()
    items = []
    for row in rows:
        movement = dict(row)
        name = movement.pop("part_name")
        spool_labels = [movement.pop(key) for key in ("spool_brand", "spool_material", "spool_color")]
        source_location_name = movement.get("source_location_name")
        if (
            movement["inventory_type"] == "misc"
            and movement["movement_type"] == "adjustment"
            and source_location_name is not None
            and movement.get("source_group_id") != movement.get("destination_group_id")
            and int(_decimal(str(movement["quantity"]), signed=True)) > 0
        ):
            movement["display_movement_type"] = "transfer"
        movement["item_name"] = (name or "").strip() or " · ".join(label.strip() for label in spool_labels if label and label.strip()) or None
        items.append(movement)
    return {"items": items}
