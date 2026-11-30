from __future__ import annotations

import hashlib
import re
import sqlite3
from datetime import datetime, timezone

COMPONENT_ROOT = "lcsc-component-library"
FILAMENT_ROOT = "filament-warehouse-root"
MISC_ROOT = "misc-warehouse-root"

_COMPONENT_TYPES = (
    ("resistor", "电阻", ("电阻", "resistor")),
    ("capacitor", "电容", ("电容", "capacitor")),
    ("inductor", "电感", ("电感", "inductor")),
    ("diode", "二极管", ("二极管", "diode")),
    ("transistor", "晶体管", ("晶体管", "transistor", "mosfet", "三极管")),
    ("ic", "集成电路", ("集成电路", "芯片", "integrated circuit")),
    ("connector", "连接器", ("连接器", "connector", "插座", "端子")),
    ("sensor", "传感器", ("传感器", "sensor")),
    ("switch", "开关", ("开关", "switch")),
    ("power", "电源管理", ("电源管理", "稳压", "power management")),
    ("protection", "保护器件", ("保护器件", "保护", "保险丝", "protection")),
    ("other", "其他元件", ("其他", "other", "miscellaneous")),
)

_FILAMENT_PRESETS: tuple[tuple[str, tuple[str, ...]], ...] = (
    ('Bambu Lab', (
        'ABS', 'ABS-GF', 'ASA', 'ASA-Aero',
        'ASA-CF', 'PA-CF', 'PA6-CF', 'PA6-GF',
        'PAHT-CF', 'PC', 'PC FR', 'PET-CF',
        'PETG Basic', 'PETG HF', 'PETG Translucent', 'PETG-CF',
        'PLA Aero', 'PLA Basic', 'PLA Dynamic', 'PLA Galaxy',
        'PLA Glow', 'PLA Impact', 'PLA Lite', 'PLA Marble',
        'PLA Matte', 'PLA Metal', 'PLA Silk', 'PLA Silk+',
        'PLA Sparkle', 'PLA Tough', 'PLA Tough+', 'PLA Translucent',
        'PLA Wood', 'PLA-CF', 'PLA Pure', 'PPA-CF',
        'PPA-GF', 'PPS-CF', 'PVA', 'Support for ABS',
        'Support For PA PET', 'Support For PLA', 'Support For PLA-PETG', 'Support G',
        'Support W', 'TPU 85A', 'TPU 90A', 'TPU 95A',
        'TPU 95A HF', 'TPU for AMS'
    )),
    ('Creality', (
        'PETG', 'PLA', 'PA-CF', 'PETG-GF',
        'PETG-CF', 'PC', 'ASA', 'TPU',
        'PLA-CF', 'PA', 'ABS'
    )),
    ('Generic', (
        'PCTG', 'PP-CF', 'PP-GF', 'PA-GF',
        'PETG-GF', 'ASA-CF', 'TPU', 'PA-CF',
        'PLA', 'PA', 'PETG-CF', 'ASA',
        'PC', 'PET', 'PP', 'PPS-CF',
        'PPS', 'PET-CF', 'HIPS', 'PVA',
        'BVOH', 'PLA-CF', 'ABS', 'PETG'
    )),
    ('Polymaker', (
        'PLA',
    )),
    ('eSUN', (
        'ASA', 'ABS', 'PET', 'PETG',
        'PLA-CF', 'PLA'
    )),
    ('Snapmaker', (
        'PLA', 'PLA Basic', 'PLA Matte', 'PLA SnapSpeed',
        'PLA Silk', 'PETG', 'PETG Basic', 'PETG Matte',
        'PETG SnapSpeed', 'PETG HF', 'ABS', 'TPU',
        'TPU 95A', 'TPU 95A HF', 'PVA', 'PVA Support'
    )),
)


def _now() -> str:
    return datetime.now(timezone.utc).isoformat()


def _slug(value: str) -> str:
    normalized = re.sub(r"[^a-zA-Z0-9_-]+", "-", value.strip()).strip("-").lower()
    return normalized[:48] or "item"


def _stable_id(prefix: str, *parts: str) -> str:
    digest = hashlib.sha256("\0".join(parts).encode("utf-8")).hexdigest()[:24]
    return f"{prefix}-{digest}"


def _next_sync_revision(db: sqlite3.Connection) -> int:
    db.execute("INSERT OR IGNORE INTO sync_state(id,current_revision) VALUES(1,0)")
    current = int(db.execute("SELECT current_revision FROM sync_state WHERE id=1").fetchone()[0])
    revision = current + 1
    db.execute("UPDATE sync_state SET current_revision=? WHERE id=1", (revision,))
    return revision


def _ensure_group(db: sqlite3.Connection, *, group_id: str, inventory_type: str, parent_id: str | None,
                  name: str, source_key: str | None = None, source: str = "custom", sort_order: int = 0,
                  now: str, sync_on_create: bool = True) -> None:
    existing = db.execute(
        "SELECT inventory_type,parent_id,name,source,source_key,sort_order,deleted FROM inventory_groups WHERE id=?",
        (group_id,),
    ).fetchone()
    if existing is None:
        # Seeded warehouse roots and fixed component-type nodes are available from
        # the groups endpoint on first startup. They must not advance the user-data
        # sync cursor in an otherwise empty database. Newly-created user categories
        # and package leaves continue to use the normal revisioned path.
        revision = _next_sync_revision(db) if sync_on_create else 0
        db.execute(
            "INSERT INTO inventory_groups(id,inventory_type,parent_id,name,source,source_key,sort_order,updated_at,deleted,sync_revision) "
            "VALUES(?,?,?,?,?,?,?,?,0,?)",
            (group_id, inventory_type, parent_id, name, source, source_key, sort_order, now, revision),
        )
        return
    changed = (
        existing["inventory_type"] != inventory_type
        or existing["parent_id"] != parent_id
        or existing["name"] != name
        or existing["source"] != source
        or existing["source_key"] != source_key
        or int(existing["sort_order"] or 0) != int(sort_order)
        or int(existing["deleted"] or 0) != 0
    )
    if changed:
        revision = _next_sync_revision(db)
        db.execute(
            "UPDATE inventory_groups SET inventory_type=?,parent_id=?,name=?,source=?,source_key=?,sort_order=?,updated_at=?,deleted=0,sync_revision=? WHERE id=?",
            (inventory_type, parent_id, name, source, source_key, sort_order, now, revision, group_id),
        )


def _component_type_key(category: str) -> str | None:
    text = (category or "").casefold().strip()
    for key, _name, aliases in _COMPONENT_TYPES:
        if any(
            (bool(re.search(r"\bic\b", text)) if alias.casefold() == "ic" else alias.casefold() in text)
            for alias in aliases
        ):
            return key
    return None


def _leave_component_unassigned(db: sqlite3.Connection, component_id: str, now: str) -> None:
    """Remove stale shelf bindings without changing the component's total quantity."""
    assignment = db.execute(
        "SELECT deleted FROM component_group_assignments WHERE component_id=?", (component_id,)
    ).fetchone()
    if assignment is not None and not int(assignment["deleted"] or 0):
        revision = _next_sync_revision(db)
        db.execute(
            "UPDATE component_group_assignments SET deleted=1,updated_at=?,sync_revision=? "
            "WHERE component_id=? AND deleted=0",
            (now, revision, component_id),
        )
    component = db.execute("SELECT location FROM components WHERE id=?", (component_id,)).fetchone()
    if component is not None and str(component["location"] or ""):
        revision = _next_sync_revision(db)
        db.execute("UPDATE components SET location='',updated_at=?,sync_revision=? WHERE id=?",
                   (now, revision, component_id))
    db.execute("DELETE FROM component_allocations WHERE component_id=?", (component_id,))
    movement_ids = db.execute(
        "SELECT id FROM stock_movements WHERE component_id=? "
        "AND (location_id IS NOT NULL OR destination_location_id IS NOT NULL)",
        (component_id,),
    ).fetchall()
    for movement in movement_ids:
        revision = _next_sync_revision(db)
        db.execute(
            "UPDATE stock_movements SET location_id=NULL,destination_location_id=NULL,updated_at=?,sync_revision=? WHERE id=?",
            (now, revision, movement["id"]),
        )


def _ensure_component_tree(db: sqlite3.Connection, now: str, *, sync_builtin_groups: bool) -> None:
    _ensure_group(db, group_id=COMPONENT_ROOT, inventory_type="component", parent_id=None,
                  name="元件仓库", source_key="component-library-root", source="builtin", sort_order=-1000,
                  now=now, sync_on_create=sync_builtin_groups)
    for order, (key, name, _aliases) in enumerate(_COMPONENT_TYPES):
        _ensure_group(db, group_id=f"lcsc-root-{key}", inventory_type="component", parent_id=COMPONENT_ROOT,
                      name=name, source_key=key, source="builtin", sort_order=order, now=now, sync_on_create=sync_builtin_groups)

    # Legacy top-level component groups become the type level of the new tree.
    legacy_roots = db.execute(
        "SELECT id FROM inventory_groups WHERE inventory_type='component' AND parent_id IS NULL AND id<>? AND deleted=0",
        (COMPONENT_ROOT,),
    ).fetchall()
    for legacy_root in legacy_roots:
        revision = _next_sync_revision(db)
        db.execute("UPDATE inventory_groups SET parent_id=?,updated_at=?,sync_revision=? WHERE id=?",
                   (COMPONENT_ROOT, now, revision, legacy_root["id"]))

    rows = db.execute(
        "SELECT c.id,c.category,c.package_name,c.location,c.quantity,c.inventory_managed,"
        "a.group_id AS assigned_group_id,a.classification_method,"
        "assigned.parent_id AS assigned_parent_id,type_group.parent_id AS assigned_type_parent "
        "FROM components c "
        "LEFT JOIN component_group_assignments a ON a.component_id=c.id AND a.deleted=0 "
        "LEFT JOIN inventory_groups assigned ON assigned.id=a.group_id AND assigned.deleted=0 "
        "LEFT JOIN inventory_groups type_group ON type_group.id=assigned.parent_id AND type_group.deleted=0 "
        "WHERE c.deleted=0"
    ).fetchall()
    package_location_ids: set[str] = set()
    for row in rows:
        assigned_group_id = str(row["assigned_group_id"] or "")
        if row["assigned_parent_id"] == COMPONENT_ROOT:
            # A manually selected type can be retained, but only when the real
            # package has been supplied. Never synthesize an unspecified leaf.
            type_id = assigned_group_id
            package_name = str(row["package_name"] or "").strip()
            if not package_name:
                _leave_component_unassigned(db, str(row["id"]), now)
                continue
            package_id = _stable_id(f"auto-package-{type_id}", package_name.casefold())
            _ensure_group(db, group_id=package_id, inventory_type="component", parent_id=type_id,
                          name=package_name, source_key=f"package:{package_name}", now=now)
            classification_method = "manual"
        elif row["assigned_parent_id"] and row["assigned_type_parent"] == COMPONENT_ROOT:
            # An existing package leaf remains the user's explicitly selected node.
            package_id = assigned_group_id
            type_id = str(row["assigned_parent_id"])
            classification_method = str(row["classification_method"] or "manual")
        else:
            category = str(row["category"] or "").strip()
            key = _component_type_key(category)
            package_name = str(row["package_name"] or "").strip()
            if not package_name:
                _leave_component_unassigned(db, str(row["id"]), now)
                continue
            if key is not None:
                type_id = f"lcsc-root-{key}"
            else:
                custom_type = db.execute(
                    "SELECT id FROM inventory_groups WHERE inventory_type='component' "
                    "AND parent_id=? AND deleted=0 AND name=? COLLATE NOCASE ORDER BY sort_order,id LIMIT 1",
                    (COMPONENT_ROOT, category),
                ).fetchone()
                if custom_type is None:
                    _leave_component_unassigned(db, str(row["id"]), now)
                    continue
                type_id = str(custom_type["id"])
            package_id = _stable_id(f"auto-package-{type_id}", package_name.casefold())
            _ensure_group(db, group_id=package_id, inventory_type="component", parent_id=type_id,
                          name=package_name, source_key=f"package:{package_name}", now=now)
            classification_method = "automatic"

        current = db.execute(
            "SELECT group_id,deleted FROM component_group_assignments WHERE component_id=?", (row["id"],)
        ).fetchone()
        if current is None or current["group_id"] != package_id or int(current["deleted"] or 0) != 0:
            revision = _next_sync_revision(db)
            db.execute(
                "INSERT INTO component_group_assignments(component_id,group_id,classification_method,confidence,updated_at,deleted,sync_revision) "
                "VALUES(?,?,?,?,?,0,?) ON CONFLICT(component_id) DO UPDATE SET group_id=excluded.group_id,"
                "classification_method=excluded.classification_method,confidence=excluded.confidence,updated_at=excluded.updated_at,deleted=0,sync_revision=excluded.sync_revision",
                (row["id"], package_id, classification_method, 100 if classification_method == "manual" else 85, now, revision),
            )

        package_location_ids.add(package_id)
        package = db.execute("SELECT name FROM inventory_groups WHERE id=?", (package_id,)).fetchone()
        type_group = db.execute("SELECT name FROM inventory_groups WHERE id=?", (type_id,)).fetchone()
        location_name = f"{type_group['name'] if type_group else '元件'} / {package['name'] if package else ''}"
        db.execute(
            "INSERT INTO storage_locations(id,name,updated_at,deleted) VALUES(?,?,?,0) "
            "ON CONFLICT(id) DO UPDATE SET name=excluded.name,updated_at=excluded.updated_at,deleted=0",
            (package_id, location_name, now),
        )

        # Convert legacy physical-location allocations into one package allocation.
        allocations = db.execute(
            "SELECT COALESCE(SUM(quantity),0) AS total,COUNT(*) AS row_count FROM component_allocations WHERE component_id=?",
            (row["id"],),
        ).fetchone()
        if int(allocations["row_count"] or 0) > 0:
            total = int(allocations["total"] or 0)
            current_package = db.execute(
                "SELECT quantity FROM component_allocations WHERE component_id=? AND location_id=?",
                (row["id"], package_id),
            ).fetchone()
            if current_package is None or int(current_package["quantity"]) != total or int(allocations["row_count"]) > 1:
                db.execute("DELETE FROM component_allocations WHERE component_id=?", (row["id"],))
                db.execute("INSERT INTO component_allocations(component_id,location_id,quantity) VALUES(?,?,?)",
                           (row["id"], package_id, total))
        elif int(row["inventory_managed"] or 0) and int(row["quantity"] or 0) > 0:
            db.execute("INSERT OR IGNORE INTO component_allocations(component_id,location_id,quantity) VALUES(?,?,?)",
                       (row["id"], package_id, int(row["quantity"])))

        if row["location"] != package_id:
            revision = _next_sync_revision(db)
            db.execute("UPDATE components SET location=?,updated_at=?,sync_revision=? WHERE id=?",
                       (package_id, now, revision, row["id"]))

        movement_rows = db.execute(
            "SELECT id,location_id,destination_location_id FROM stock_movements WHERE component_id=?",
            (row["id"],),
        ).fetchall()
        for movement in movement_rows:
            source = movement["location_id"]
            destination = movement["destination_location_id"]
            next_source = package_id if source else None
            next_destination = package_id if destination else None
            if source != next_source or destination != next_destination:
                revision = _next_sync_revision(db)
                db.execute(
                    "UPDATE stock_movements SET location_id=?,destination_location_id=?,updated_at=?,sync_revision=? WHERE id=?",
                    (next_source, next_destination, now, revision, movement["id"]),
                )

    # Retire the former physical-location choices. Historical references remain
    # available through the retained rows, while active choices are package leaves.
    if package_location_ids:
        placeholders = ",".join("?" for _ in package_location_ids)
        db.execute(
            f"UPDATE storage_locations SET deleted=1,updated_at=? WHERE deleted=0 AND id NOT IN ({placeholders})",
            (now, *sorted(package_location_ids)),
        )
    else:
        db.execute("UPDATE storage_locations SET deleted=1,updated_at=? WHERE deleted=0", (now,))


def _ensure_filament_tree(db: sqlite3.Connection, now: str, *, sync_builtin_groups: bool) -> None:
    _ensure_group(db, group_id=FILAMENT_ROOT, inventory_type="misc", parent_id=None,
                  name="耗材仓库", source_key="filament-warehouse-root", source="builtin", sort_order=-900,
                  now=now, sync_on_create=sync_builtin_groups)
    # Pre-seed the material taxonomy used by supported RFID brands. INSERT OR IGNORE
    # deliberately preserves user-renamed labels on later API requests.
    for brand_order, (brand, materials) in enumerate(_FILAMENT_PRESETS):
        brand_key = brand.casefold()
        brand_id = _stable_id("filament-brand", brand_key)
        db.execute(
            "INSERT OR IGNORE INTO inventory_groups "
            "(id,inventory_type,parent_id,name,source,source_key,sort_order,updated_at,deleted,sync_revision) "
            "VALUES(?, 'misc', ?, ?, 'builtin', ?, ?, ?, 0, 0)",
            (brand_id, FILAMENT_ROOT, brand, f"filament-brand:{brand_key}", brand_order, now),
        )
        for material_order, material in enumerate(materials):
            material_key = material.casefold()
            material_id = _stable_id("filament-kind", brand_key, material_key)
            db.execute(
                "INSERT OR IGNORE INTO inventory_groups "
                "(id,inventory_type,parent_id,name,source,source_key,sort_order,updated_at,deleted,sync_revision) "
                "VALUES(?, 'misc', ?, ?, 'builtin', ?, ?, ?, 0, 0)",
                (material_id, brand_id, material, f"filament-kind:{brand_key}:{material_key}", material_order, now),
            )
    # Assign only records with real brand and material values. Incomplete legacy
    # rows remain unassigned instead of creating visible placeholder branches.
    rows = db.execute(
        "SELECT id,brand,material,group_id FROM filament_inventory WHERE deleted=0"
    ).fetchall()
    for row in rows:
        brand = str(row["brand"] or "").strip()
        material = str(row["material"] or "").strip()
        if not brand or not material:
            if row["group_id"] is not None:
                revision = _next_sync_revision(db)
                db.execute("UPDATE filament_inventory SET group_id=NULL,updated_at=?,sync_revision=? WHERE id=?",
                           (now, revision, row["id"]))
            continue
        brand_id = _stable_id("filament-brand", brand.casefold())
        material_id = _stable_id("filament-kind", brand.casefold(), material.casefold())
        _ensure_group(db, group_id=brand_id, inventory_type="misc", parent_id=FILAMENT_ROOT,
                      name=brand, source_key=f"filament-brand:{brand.casefold()}", now=now)
        _ensure_group(db, group_id=material_id, inventory_type="misc", parent_id=brand_id,
                      name=material, source_key=f"filament-kind:{brand.casefold()}:{material.casefold()}", now=now)
        if row["group_id"] != material_id:
            revision = _next_sync_revision(db)
            db.execute("UPDATE filament_inventory SET group_id=?,updated_at=?,sync_revision=? WHERE id=?",
                       (material_id, now, revision, row["id"]))

    placeholders = db.execute(
        "SELECT id,parent_id FROM inventory_groups WHERE inventory_type='misc' AND deleted=0 "
        "AND name IN ('未指定品牌','未指定种类')"
    ).fetchall()
    placeholder_ids = {str(row["id"]) for row in placeholders}
    for row in placeholders:
        if row["parent_id"] == FILAMENT_ROOT:
            children = db.execute(
                "SELECT id FROM inventory_groups WHERE inventory_type='misc' AND parent_id=? AND deleted=0",
                (row["id"],),
            ).fetchall()
            placeholder_ids.update(str(child["id"]) for child in children)
    if placeholder_ids:
        marks = ",".join("?" for _ in placeholder_ids)
        db.execute(f"UPDATE filament_inventory SET group_id=NULL,updated_at=? WHERE group_id IN ({marks})", (now, *sorted(placeholder_ids)))
        for group_id in sorted(placeholder_ids):
            revision = _next_sync_revision(db)
            db.execute("UPDATE inventory_groups SET deleted=1,updated_at=?,sync_revision=? WHERE id=? AND deleted=0",
                       (now, revision, group_id))


def _ensure_misc_tree(db: sqlite3.Connection, now: str, *, sync_builtin_groups: bool) -> None:
    _ensure_group(db, group_id=MISC_ROOT, inventory_type="misc", parent_id=None,
                  name="零件仓库", source_key="misc-warehouse-root", source="builtin", sort_order=-800,
                  now=now, sync_on_create=sync_builtin_groups)
    # Legacy loose-item category roots become first-level branches below 零件仓库.
    roots = db.execute(
        "SELECT id FROM inventory_groups WHERE inventory_type='misc' AND parent_id IS NULL "
        "AND id NOT IN (?,?) AND deleted=0",
        (FILAMENT_ROOT, MISC_ROOT),
    ).fetchall()
    for row in roots:
        revision = _next_sync_revision(db)
        db.execute("UPDATE inventory_groups SET parent_id=?,updated_at=?,sync_revision=? WHERE id=?",
                   (MISC_ROOT, now, revision, row["id"]))

    # Flatten any older deep hierarchy into level-two categories while retaining
    # every category ID, so old movement references and item associations remain valid.
    group_rows = db.execute(
        "SELECT id,parent_id FROM inventory_groups WHERE inventory_type='misc' AND deleted=0"
    ).fetchall()
    parent_by_id = {str(row["id"]): (str(row["parent_id"]) if row["parent_id"] else None) for row in group_rows}
    for group_id in parent_by_id:
        path: list[str] = []
        current: str | None = group_id
        seen: set[str] = set()
        while current and current not in seen:
            seen.add(current)
            path.append(current)
            if current == MISC_ROOT:
                break
            current = parent_by_id.get(current)
        if not path or path[-1] != MISC_ROOT or len(path) <= 3:
            continue
        # path is [leaf, ..., first_level, root], therefore path[-2] is
        # the first-level branch. Make each deeper node a second-level category.
        first_level = path[-2]
        current_parent = parent_by_id.get(group_id)
        if current_parent != first_level:
            revision = _next_sync_revision(db)
            db.execute("UPDATE inventory_groups SET parent_id=?,updated_at=?,sync_revision=? WHERE id=?",
                       (first_level, now, revision, group_id))

    # Keep old loose-part records that have no valid second-level category
    # unassigned. New records must choose a user-managed warehouse leaf.
    rows = db.execute("SELECT id,group_id FROM misc_inventory WHERE deleted=0").fetchall()
    for row in rows:
        group_id = str(row["group_id"] or "")
        current = group_id
        depth = 0
        seen: set[str] = set()
        root: str | None = None
        while current and current not in seen:
            seen.add(current)
            if current == MISC_ROOT:
                root = MISC_ROOT
                break
            group = db.execute("SELECT parent_id,deleted FROM inventory_groups WHERE id=?", (current,)).fetchone()
            if group is None or group["deleted"]:
                break
            current = str(group["parent_id"]) if group["parent_id"] else ""
            depth += 1
        if root == MISC_ROOT and depth == 2:
            target = group_id
        else:
            target = None
        if target != group_id:
            revision = _next_sync_revision(db)
            db.execute("UPDATE misc_inventory SET group_id=?,updated_at=?,sync_revision=? WHERE id=?",
                       (target, now, revision, row["id"]))


def normalize_warehouse_tree(db: sqlite3.Connection) -> None:
    """Upgrade old inventory taxonomies to the unified three-warehouse tree.

    IDs and existing movement/stock rows remain stable. The function is safe to
    call repeatedly during database startup and after PACK imports.
    """
    now = _now()
    columns = {row["name"] for row in db.execute("PRAGMA table_info(filament_inventory)")}
    if "group_id" not in columns:
        db.execute("ALTER TABLE filament_inventory ADD COLUMN group_id TEXT")
    db.execute("CREATE INDEX IF NOT EXISTS idx_filament_inventory_group ON filament_inventory(group_id,deleted)")
    sync_state = db.execute("SELECT current_revision FROM sync_state WHERE id=1").fetchone()
    sync_builtin_groups = bool(sync_state and int(sync_state["current_revision"] or 0) > 0)
    _ensure_component_tree(db, now, sync_builtin_groups=sync_builtin_groups)
    _ensure_filament_tree(db, now, sync_builtin_groups=sync_builtin_groups)
    _ensure_misc_tree(db, now, sync_builtin_groups=sync_builtin_groups)
