from __future__ import annotations

from collections.abc import Generator
from pathlib import Path
import sqlite3

from fastapi import Depends, HTTPException

from .config import Settings, get_settings
from .auth import require_token
from .accounts import Account


SCHEMA_STATEMENTS = (
    """
    CREATE TABLE IF NOT EXISTS bom_presets (
        id TEXT PRIMARY KEY,
        name TEXT NOT NULL,
        updated_at TEXT NOT NULL,
        deleted INTEGER NOT NULL DEFAULT 0,
        content_json TEXT
    )
    """,
    """
    CREATE TABLE IF NOT EXISTS components (
        id TEXT PRIMARY KEY,
        sku TEXT NOT NULL,
        name TEXT NOT NULL,
        category TEXT NOT NULL,
        package_name TEXT NOT NULL,
        location TEXT NOT NULL,
        description TEXT,
        quantity INTEGER NOT NULL CHECK (quantity >= 0),
        min_stock INTEGER NOT NULL CHECK (min_stock >= 0),
        updated_at TEXT NOT NULL,
        deleted INTEGER NOT NULL DEFAULT 0,
        sync_revision INTEGER NOT NULL DEFAULT 0
    )
    """,
    "CREATE INDEX IF NOT EXISTS idx_components_updated_at ON components(updated_at)",
    """
    CREATE UNIQUE INDEX IF NOT EXISTS idx_components_sku_active
    ON components(sku)
    WHERE deleted = 0
    """,
    """
    CREATE TABLE IF NOT EXISTS stock_movements (
        id TEXT PRIMARY KEY,
        component_id TEXT NOT NULL,
        movement_type TEXT NOT NULL,
        quantity INTEGER NOT NULL,
        reason TEXT NOT NULL,
        note TEXT,
        happened_at TEXT NOT NULL,
        updated_at TEXT NOT NULL,
        deleted INTEGER NOT NULL DEFAULT 0,
        sync_revision INTEGER NOT NULL DEFAULT 0,
        FOREIGN KEY (component_id) REFERENCES components(id)
    )
    """,
    """
    CREATE INDEX IF NOT EXISTS idx_stock_movements_updated_at
    ON stock_movements(updated_at)
    """,
    """
    CREATE TABLE IF NOT EXISTS sync_state (
        id INTEGER PRIMARY KEY CHECK (id = 1),
        current_revision INTEGER NOT NULL CHECK (current_revision >= 0)
    )
    """,
    """
    CREATE TABLE IF NOT EXISTS mqtt_outbox (
        event_id TEXT PRIMARY KEY,
        component_id TEXT NOT NULL,
        sync_revision INTEGER NOT NULL UNIQUE,
        topic TEXT NOT NULL,
        payload TEXT NOT NULL,
        created_at TEXT NOT NULL
    )
    """,
    """
    CREATE TABLE IF NOT EXISTS mqtt_state (
        id INTEGER PRIMARY KEY CHECK (id = 1),
        snapshot_seeded INTEGER NOT NULL DEFAULT 0,
        snapshot_key TEXT NOT NULL DEFAULT ''
    )
    """,
    """
    CREATE TABLE IF NOT EXISTS mqtt_configuration (
        id INTEGER PRIMARY KEY CHECK (id = 1),
        enabled INTEGER NOT NULL,
        host TEXT NOT NULL,
        port INTEGER NOT NULL,
        tls INTEGER NOT NULL,
        username TEXT NOT NULL,
        password TEXT NOT NULL,
        topic_prefix TEXT NOT NULL,
        client_id TEXT NOT NULL,
        updated_at TEXT NOT NULL
    )
    """,
    """
    CREATE TABLE IF NOT EXISTS admin_operation_receipts (
        request_id TEXT PRIMARY KEY,
        operation TEXT NOT NULL,
        target_id TEXT NOT NULL,
        payload_json TEXT NOT NULL,
        created_at TEXT NOT NULL
    )
    """,
    """
    CREATE TABLE IF NOT EXISTS sync_devices (
        device_id TEXT PRIMARY KEY,
        first_seen_at TEXT NOT NULL,
        last_seen_at TEXT NOT NULL,
        last_push_at TEXT,
        last_pull_at TEXT,
        push_count INTEGER NOT NULL DEFAULT 0,
        pull_count INTEGER NOT NULL DEFAULT 0
    )
    """,
    """
    CREATE TABLE IF NOT EXISTS sync_audit (
        id INTEGER PRIMARY KEY AUTOINCREMENT,
        device_id TEXT,
        direction TEXT NOT NULL,
        status TEXT NOT NULL DEFAULT 'success',
        observed_at TEXT NOT NULL,
        accepted_components INTEGER NOT NULL DEFAULT 0,
        accepted_stock_movements INTEGER NOT NULL DEFAULT 0,
        cursor INTEGER
    )
    """,
    """
    CREATE TABLE IF NOT EXISTS sync_conflicts (
        id INTEGER PRIMARY KEY AUTOINCREMENT,
        entity_type TEXT NOT NULL,
        entity_id TEXT NOT NULL,
        device_id TEXT,
        server_device_id TEXT,
        kind TEXT NOT NULL,
        winner TEXT NOT NULL,
        server_value TEXT NOT NULL,
        incoming_value TEXT NOT NULL,
        detected_at TEXT NOT NULL
    )
    """,
    """
    CREATE TABLE IF NOT EXISTS sync_entity_sources (
        entity_type TEXT NOT NULL,
        entity_id TEXT NOT NULL,
        device_id TEXT,
        updated_at TEXT NOT NULL,
        PRIMARY KEY(entity_type, entity_id)
    )
    """,
    """
    CREATE TABLE IF NOT EXISTS sync_conflict_resolutions (
        id INTEGER PRIMARY KEY AUTOINCREMENT,
        conflict_id INTEGER NOT NULL,
        resolution TEXT NOT NULL,
        actor_account_id TEXT,
        note TEXT,
        created_at TEXT NOT NULL,
        FOREIGN KEY (conflict_id) REFERENCES sync_conflicts(id)
    )
    """,
)


def _connect(database_path: str, *, existing_only: bool = False) -> sqlite3.Connection:
    target = Path(database_path).resolve().as_uri() + "?mode=rw" if existing_only else database_path
    connection = sqlite3.connect(target, check_same_thread=False, uri=existing_only)
    connection.row_factory = sqlite3.Row
    connection.execute("PRAGMA foreign_keys = ON")
    return connection


def init_db(settings: Settings, *, initialize_accounts: bool = True) -> None:
    database_path = Path(settings.database_path)
    database_path.parent.mkdir(parents=True, exist_ok=True)

    connection = _connect(str(database_path))
    try:
        connection.execute("PRAGMA journal_mode = WAL")
        columns = {row["name"] for row in connection.execute("PRAGMA table_info(components)")}
        backup_path = database_path.with_name(database_path.name + ".pre-inventory-v1.bak")
        if columns and "inventory_managed" not in columns and not backup_path.exists():
            backup = sqlite3.connect(str(backup_path))
            try:
                connection.backup(backup)
            finally:
                backup.close()
        connection.execute("BEGIN IMMEDIATE")
        for statement in SCHEMA_STATEMENTS:
            connection.execute(statement)
        _migrate_costs(connection)
        _migrate_order_source(connection)
        _migrate_storage(connection)
        _migrate_typed_inventory(connection)
        _migrate_sync_revisions(connection)
        from .warehouse_tree import normalize_warehouse_tree
        normalize_warehouse_tree(connection)
        _migrate_sync_observability(connection)
        connection.execute(
            "INSERT OR IGNORE INTO mqtt_state (id, snapshot_seeded) VALUES (1, 0)"
        )
        mqtt_state_columns = {
            row["name"]
            for row in connection.execute("PRAGMA table_info(mqtt_state)").fetchall()
        }
        if "snapshot_key" not in mqtt_state_columns:
            connection.execute(
                "ALTER TABLE mqtt_state ADD COLUMN snapshot_key TEXT NOT NULL DEFAULT ''"
            )
        connection.execute(
            "CREATE INDEX IF NOT EXISTS idx_mqtt_outbox_revision "
            "ON mqtt_outbox(sync_revision)"
        )
        for table in ("components", "stock_movements"):
            connection.execute(
                f"CREATE INDEX IF NOT EXISTS idx_{table}_sync_revision "
                f"ON {table}(sync_revision)"
            )
        connection.commit()
    finally:
        connection.close()
    if initialize_accounts:
        from dataclasses import replace
        from .accounts import init_registry, user_database_paths

        init_registry(settings)
        for user_path in user_database_paths(settings):
            if Path(user_path).is_file():
                init_db(replace(settings, database_path=user_path), initialize_accounts=False)


def _migrate_costs(connection: sqlite3.Connection) -> None:
    for table, column in (("components", "inventory_unit_cost"),
                          ("stock_movements", "purchase_amount"),
                          ("stock_movements", "cost_amount")):
        columns = {row["name"] for row in connection.execute(f"PRAGMA table_info({table})")}
        if column not in columns:
            connection.execute(f"ALTER TABLE {table} ADD COLUMN {column} TEXT")


def _migrate_order_source(connection: sqlite3.Connection) -> None:
    if not any(row["name"] == "source_ref" for row in connection.execute("PRAGMA table_info(stock_movements)")):
        connection.execute("ALTER TABLE stock_movements ADD COLUMN source_ref TEXT")
    connection.execute("CREATE UNIQUE INDEX IF NOT EXISTS idx_movement_source_ref "
                       "ON stock_movements(source_ref) WHERE source_ref IS NOT NULL")


def _migrate_storage(connection: sqlite3.Connection) -> None:
    connection.execute("""
        CREATE TABLE IF NOT EXISTS storage_locations (
            id TEXT PRIMARY KEY, name TEXT NOT NULL,
            updated_at TEXT NOT NULL, deleted INTEGER NOT NULL DEFAULT 0
        )
    """)
    connection.execute("""
        CREATE TABLE IF NOT EXISTS component_allocations (
            component_id TEXT NOT NULL REFERENCES components(id),
            location_id TEXT NOT NULL REFERENCES storage_locations(id),
            quantity INTEGER NOT NULL CHECK(quantity >= 0),
            PRIMARY KEY(component_id, location_id)
        )
    """)
    for table, column, definition in (
        ("components", "inventory_managed", "INTEGER NOT NULL DEFAULT 0"),
        ("stock_movements", "location_id", "TEXT"),
        ("stock_movements", "destination_location_id", "TEXT"),
    ):
        columns = {row["name"] for row in connection.execute(
            f"PRAGMA table_info({table})"
        )}
        if column not in columns:
            connection.execute(f"ALTER TABLE {table} ADD COLUMN {column} {definition}")


def _migrate_sync_revisions(connection: sqlite3.Connection) -> None:
    """Add and populate cursor metadata without rebuilding existing tables."""
    for table in ("components", "stock_movements", "inventory_groups", "inventory_group_rules", "component_group_assignments", "filament_inventory", "misc_inventory", "typed_inventory_movements"):
        columns = {
            row["name"]
            for row in connection.execute(f"PRAGMA table_info({table})").fetchall()
        }
        if "sync_revision" not in columns:
            connection.execute(
                f"ALTER TABLE {table} "
                "ADD COLUMN sync_revision INTEGER NOT NULL DEFAULT 0"
            )

    connection.execute(
        "INSERT OR IGNORE INTO sync_state (id, current_revision) VALUES (1, 0)"
    )
    stored_revision = int(
        connection.execute(
            "SELECT current_revision FROM sync_state WHERE id = 1"
        ).fetchone()[0]
    )
    current_revision = max(
        stored_revision,
        *(
            int(
                connection.execute(
                    f"SELECT COALESCE(MAX(sync_revision), 0) FROM {table}"
                ).fetchone()[0]
            )
            for table in ("components", "stock_movements", "inventory_groups", "inventory_group_rules", "component_group_assignments", "filament_inventory", "misc_inventory", "typed_inventory_movements")
        ),
    )
    for table in ("components", "stock_movements", "inventory_groups", "inventory_group_rules", "component_group_assignments", "filament_inventory", "misc_inventory", "typed_inventory_movements"):
        if table == "inventory_groups":
            # Built-in warehouse nodes are revisioned by normalize_warehouse_tree
            # when introduced into a database that already has sync history. On a
            # fresh install they are part of the initial full snapshot. Never
            # backfill these revision-zero rows on every later restart.
            rows = connection.execute(
                "SELECT rowid FROM inventory_groups WHERE sync_revision = 0 AND source <> 'builtin' ORDER BY rowid"
            ).fetchall()
        else:
            rows = connection.execute(
                f"SELECT rowid FROM {table} WHERE sync_revision = 0 ORDER BY rowid"
            ).fetchall()
        for row in rows:
            current_revision += 1
            connection.execute(
                f"UPDATE {table} SET sync_revision = ? WHERE rowid = ?",
                (current_revision, row["rowid"]),
            )
    connection.execute(
        "UPDATE sync_state SET current_revision = ? WHERE id = 1",
        (current_revision,),
    )


def _migrate_sync_observability(connection: sqlite3.Connection) -> None:
    for table, column, definition in (
        ("sync_audit", "status", "TEXT NOT NULL DEFAULT 'success'"),
        ("sync_conflict_resolutions", "actor_account_id", "TEXT"),
    ):
        columns = {row["name"] for row in connection.execute(f"PRAGMA table_info({table})")}
        if column not in columns:
            connection.execute(f"ALTER TABLE {table} ADD COLUMN {column} {definition}")



def _migrate_typed_inventory(connection: sqlite3.Connection) -> None:
    """Install the typed inventory model without rewriting existing component rows."""
    for statement in (
        "CREATE TABLE IF NOT EXISTS inventory_groups (\n            id TEXT PRIMARY KEY, inventory_type TEXT NOT NULL CHECK(inventory_type IN ('component','misc')),\n            parent_id TEXT REFERENCES inventory_groups(id), name TEXT NOT NULL,\n            source TEXT NOT NULL DEFAULT 'custom', source_key TEXT, sort_order INTEGER NOT NULL DEFAULT 0,\n            updated_at TEXT NOT NULL, deleted INTEGER NOT NULL DEFAULT 0, sync_revision INTEGER NOT NULL DEFAULT 0\n        )" ,
        'CREATE INDEX IF NOT EXISTS idx_inventory_groups_parent ON inventory_groups(inventory_type,parent_id,deleted,sort_order)' ,
        'CREATE TABLE IF NOT EXISTS inventory_group_rules (\n            id TEXT PRIMARY KEY, group_id TEXT NOT NULL REFERENCES inventory_groups(id),\n            priority INTEGER NOT NULL DEFAULT 100, matcher_json TEXT NOT NULL, enabled INTEGER NOT NULL DEFAULT 1,\n            updated_at TEXT NOT NULL, deleted INTEGER NOT NULL DEFAULT 0, sync_revision INTEGER NOT NULL DEFAULT 0\n        )' ,
        'CREATE INDEX IF NOT EXISTS idx_inventory_group_rules_priority ON inventory_group_rules(enabled,priority,deleted)' ,
        "CREATE TABLE IF NOT EXISTS component_group_assignments (\n            component_id TEXT PRIMARY KEY REFERENCES components(id), group_id TEXT NOT NULL REFERENCES inventory_groups(id),\n            classification_method TEXT NOT NULL DEFAULT 'manual', confidence INTEGER, updated_at TEXT NOT NULL\n        )" ,
        'CREATE INDEX IF NOT EXISTS idx_component_group_assignments_group ON component_group_assignments(group_id)' ,
        "CREATE TABLE IF NOT EXISTS filament_inventory (\n            id TEXT PRIMARY KEY, material TEXT NOT NULL, brand TEXT NOT NULL, color_name TEXT NOT NULL,\n            color_hex TEXT, diameter_mm TEXT NOT NULL DEFAULT '1.75', initial_weight_g TEXT NOT NULL,\n            remaining_weight_g TEXT NOT NULL, spool_weight_g TEXT, sku TEXT, note TEXT,\n            updated_at TEXT NOT NULL, deleted INTEGER NOT NULL DEFAULT 0, sync_revision INTEGER NOT NULL DEFAULT 0\n        )" ,
        'CREATE INDEX IF NOT EXISTS idx_filament_inventory_updated ON filament_inventory(updated_at)' ,
        "CREATE TABLE IF NOT EXISTS misc_inventory (\n            id TEXT PRIMARY KEY, sku TEXT, name TEXT NOT NULL, description TEXT, group_id TEXT, unit TEXT NOT NULL DEFAULT '件',\n            quantity INTEGER NOT NULL DEFAULT 0 CHECK(quantity >= 0), min_stock INTEGER NOT NULL DEFAULT 0 CHECK(min_stock >= 0),\n            updated_at TEXT NOT NULL, deleted INTEGER NOT NULL DEFAULT 0, sync_revision INTEGER NOT NULL DEFAULT 0,\n            FOREIGN KEY(group_id) REFERENCES inventory_groups(id)\n        )" ,
        'CREATE INDEX IF NOT EXISTS idx_misc_inventory_group ON misc_inventory(group_id,deleted)' ,
        "CREATE TABLE IF NOT EXISTS typed_inventory_movements (\n            id TEXT PRIMARY KEY, inventory_type TEXT NOT NULL CHECK(inventory_type IN ('filament','misc')),\n            item_id TEXT NOT NULL, movement_type TEXT NOT NULL, quantity TEXT NOT NULL, unit TEXT NOT NULL,\n            reason TEXT NOT NULL, note TEXT, source_group_id TEXT, destination_group_id TEXT,\n            happened_at TEXT NOT NULL, updated_at TEXT NOT NULL, deleted INTEGER NOT NULL DEFAULT 0, sync_revision INTEGER NOT NULL DEFAULT 0\n        )" ,
        'CREATE INDEX IF NOT EXISTS idx_typed_inventory_movements_item ON typed_inventory_movements(inventory_type,item_id,updated_at)' ,
    ):
        connection.execute(statement)
    filament_columns = {row["name"] for row in connection.execute("PRAGMA table_info(filament_inventory)")}
    if "rfid_tag_uids_json" not in filament_columns:
        connection.execute("ALTER TABLE filament_inventory ADD COLUMN rfid_tag_uids_json TEXT")
    if "group_id" not in filament_columns:
        connection.execute("ALTER TABLE filament_inventory ADD COLUMN group_id TEXT")
    if "color_stops_json" not in filament_columns:
        connection.execute("ALTER TABLE filament_inventory ADD COLUMN color_stops_json TEXT")
    if "min_stock_g" not in filament_columns:
        connection.execute("ALTER TABLE filament_inventory ADD COLUMN min_stock_g TEXT NOT NULL DEFAULT '0'")
    misc_columns = {row["name"] for row in connection.execute("PRAGMA table_info(misc_inventory)")}
    if "image_url" not in misc_columns:
        connection.execute("ALTER TABLE misc_inventory ADD COLUMN image_url TEXT")
    assignment_columns = {row["name"] for row in connection.execute("PRAGMA table_info(component_group_assignments)")}
    if "deleted" not in assignment_columns:
        connection.execute("ALTER TABLE component_group_assignments ADD COLUMN deleted INTEGER NOT NULL DEFAULT 0")
    if "sync_revision" not in assignment_columns:
        connection.execute("ALTER TABLE component_group_assignments ADD COLUMN sync_revision INTEGER NOT NULL DEFAULT 0")
    # Built-in local taxonomy: 元件库 -> 元件类型 -> 元件封装.
    # The taxonomy is managed locally and never requires external catalogue credentials.
    seeds = [
        ("resistor", "电阻"), ("capacitor", "电容"), ("inductor", "电感"),
        ("diode", "二极管"), ("transistor", "晶体管"), ("ic", "集成电路"),
        ("connector", "连接器"), ("sensor", "传感器"), ("switch", "开关"),
        ("power", "电源管理"), ("protection", "保护器件"), ("other", "其他元件"),
    ]
    from datetime import datetime, timezone
    now = datetime.now(timezone.utc).isoformat()
    connection.execute(
        "INSERT OR IGNORE INTO inventory_groups(id,inventory_type,parent_id,name,source,source_key,sort_order,updated_at) VALUES(?,?,?,?,?,?,?,?)",
        ("lcsc-component-library", "component", None, "元件仓库", "builtin", "component-library-root", -1000, now),
    )
    for order, (key, name) in enumerate(seeds):
        connection.execute(
            "INSERT OR IGNORE INTO inventory_groups(id,inventory_type,parent_id,name,source,source_key,sort_order,updated_at) VALUES(?,?,?,?,?,?,?,?)",
            (f"lcsc-root-{key}", "component", "lcsc-component-library", name, "builtin", key, order, now),
        )
        # Existing installations had the type nodes as roots. Reparent without
        # changing assignments, physical storage locations or component stock.
        connection.execute(
            "UPDATE inventory_groups SET parent_id=? WHERE id=? AND inventory_type='component' AND parent_id IS NULL",
            ("lcsc-component-library", f"lcsc-root-{key}"),
        )
    # Flatten the previous 封装分类 intermediate node so package nodes become
    # direct children of their component type (元件库 -> 类型 -> 封装).
    wrappers = connection.execute(
        "SELECT id,parent_id FROM inventory_groups WHERE inventory_type='component' AND name='封装分类' AND deleted=0"
    ).fetchall()
    for wrapper in wrappers:
        connection.execute("UPDATE inventory_groups SET parent_id=? WHERE parent_id=? AND deleted=0", (wrapper["parent_id"], wrapper["id"]))
        connection.execute("UPDATE inventory_groups SET deleted=1 WHERE id=?", (wrapper["id"],))
    _normalize_component_group_tree(connection, now)


def _normalize_component_group_tree(connection: sqlite3.Connection, now: str) -> None:
    """Normalize legacy/partner-imported trees into the local type/package tree.

    Legacy deep warehouse paths are retired. Components assigned to those paths
    are reclassified from their own category/package fields by normalize_warehouse_tree.
    """
    root_id = "lcsc-component-library"  # Stable historical sync ID; no external dependency.
    connection.execute(
        "UPDATE inventory_groups SET name='元件仓库',parent_id=NULL,source='builtin',source_key='component-library-root' "
        "WHERE id=? AND inventory_type='component' AND deleted=0",
        (root_id,),
    )
    type_keys = {
        "lcsc-root-resistor": "resistor", "lcsc-root-capacitor": "capacitor",
        "lcsc-root-inductor": "inductor", "lcsc-root-diode": "diode",
        "lcsc-root-transistor": "transistor", "lcsc-root-ic": "ic",
        "lcsc-root-connector": "connector", "lcsc-root-sensor": "sensor",
        "lcsc-root-switch": "switch", "lcsc-root-power": "power",
        "lcsc-root-protection": "protection", "lcsc-root-other": "other",
    }
    # The previous partner importer could create a second 元件库 node below the
    # local root. Collapse that wrapper, retaining its descendants and rules.
    duplicate_roots = connection.execute(
        "SELECT id FROM inventory_groups WHERE inventory_type='component' AND parent_id=? "
        "AND name='元件库' AND deleted=0",
        (root_id,),
    ).fetchall()
    fallback_type = "lcsc-root-other"
    for duplicate in duplicate_roots:
        duplicate_id = str(duplicate["id"])
        if duplicate_id == root_id:
            continue
        if connection.execute(
            "SELECT 1 FROM component_group_assignments WHERE group_id=? AND deleted=0 LIMIT 1",
            (duplicate_id,),
        ).fetchone():
            connection.execute(
                "UPDATE component_group_assignments SET group_id=?,updated_at=?,sync_revision=0 WHERE group_id=?",
                (fallback_type, now, duplicate_id),
            )
        if connection.execute(
            "SELECT 1 FROM inventory_group_rules WHERE group_id=? AND deleted=0 LIMIT 1",
            (duplicate_id,),
        ).fetchone():
            connection.execute(
                "UPDATE inventory_group_rules SET group_id=?,updated_at=?,sync_revision=0 WHERE group_id=?",
                (fallback_type, now, duplicate_id),
            )
        connection.execute(
            "UPDATE inventory_groups SET parent_id=?,updated_at=?,sync_revision=0 WHERE parent_id=? AND deleted=0",
            (root_id, now, duplicate_id),
        )
        connection.execute(
            "UPDATE inventory_groups SET deleted=1,updated_at=?,sync_revision=0 WHERE id=?",
            (now, duplicate_id),
        )

    # Ensure any user-created root-level component group is represented as a type.
    connection.execute(
        "UPDATE inventory_groups SET parent_id=?,updated_at=?,sync_revision=0 "
        "WHERE inventory_type='component' AND parent_id IS NULL AND id<>? AND deleted=0",
        (root_id, now, root_id),
    )
    rows = connection.execute(
        "SELECT id,parent_id,name,source,source_key FROM inventory_groups "
        "WHERE inventory_type='component' AND deleted=0 AND id<>?",
        (root_id,),
    ).fetchall()
    by_id = {str(row["id"]): row for row in rows}

    def chain_to_root(group_id: str) -> list[sqlite3.Row] | None:
        chain: list[sqlite3.Row] = []
        seen = {group_id}
        current = by_id.get(group_id)
        while current is not None:
            chain.append(current)
            parent_id = current["parent_id"]
            if parent_id == root_id:
                return list(reversed(chain))
            if parent_id is None or str(parent_id) in seen:
                return None
            seen.add(str(parent_id))
            current = by_id.get(str(parent_id))
        return None

    # Repair orphaned/cyclic custom nodes by preserving them as direct child types.
    chains: dict[str, list[sqlite3.Row]] = {}
    for group_id in by_id:
        chain = chain_to_root(group_id)
        if chain is None:
            connection.execute(
                "UPDATE inventory_groups SET parent_id=?,source='custom',source_key=NULL,updated_at=?,sync_revision=0 WHERE id=?",
                (root_id, now, group_id),
            )
            row = connection.execute("SELECT id,parent_id,name,source,source_key FROM inventory_groups WHERE id=?", (group_id,)).fetchone()
            chain = [row]
        chains[group_id] = chain

    # The current component tree is exactly: 元件仓库 -> 元件类型 -> 封装.
    # Older versions could insert one or more extra warehouse-name/category
    # levels between the type and package. Retire the entire obsolete branch
    # below the first-level type; normalize_warehouse_tree then rebuilds the
    # package leaf from each component's own category and package_name fields.
    retired_group_ids: set[str] = set()
    for chain in chains.values():
        if len(chain) <= 2:
            continue
        for legacy_node in chain[1:]:
            legacy_id = str(legacy_node["id"])
            if legacy_id in retired_group_ids:
                continue
            connection.execute(
                "UPDATE component_group_assignments SET deleted=1,updated_at=?,sync_revision=0 WHERE group_id=? AND deleted=0",
                (now, legacy_id),
            )
            connection.execute(
                "UPDATE inventory_group_rules SET deleted=1,updated_at=?,sync_revision=0 WHERE group_id=? AND deleted=0",
                (now, legacy_id),
            )
            connection.execute(
                "UPDATE inventory_groups SET deleted=1,updated_at=?,sync_revision=0 WHERE id=? AND deleted=0",
                (now, legacy_id),
            )
            retired_group_ids.add(legacy_id)

    for group_id, chain in chains.items():
        if group_id in retired_group_ids:
            continue
        if len(chain) == 1:
            row = chain[0]
            if group_id in type_keys:
                source, source_key = "builtin", type_keys[group_id]
            else:
                source, source_key = "custom", None
        elif len(chain) == 2:
            row = chain[1]
            source = "custom"
            old_key = str(row["source_key"] or "")
            source_key = old_key.removeprefix("lcsc:") if old_key.startswith("lcsc:") else old_key or None
            if source_key and source_key.isdigit():
                source_key = f"package:{row['name']}"
        else:
            continue
        if str(row["source"]) != source or row["source_key"] != source_key:
            connection.execute(
                "UPDATE inventory_groups SET source=?,source_key=?,updated_at=?,sync_revision=0 WHERE id=?",
                (source, source_key, now, group_id),
            )

def get_db(
    account: Account = Depends(require_token),
    settings: Settings = Depends(get_settings),
) -> Generator[sqlite3.Connection, None, None]:
    if account.role == "user":
        from .accounts import is_active_account

        if not is_active_account(settings, account.account_id):
            raise HTTPException(status_code=401, detail="Account is no longer active.")
    try:
        connection = _connect(account.database_path, existing_only=account.role == "user")
    except sqlite3.OperationalError as error:
        if account.role != "user":
            raise
        raise HTTPException(
            status_code=503,
            detail="Account database is unavailable; restore it before syncing.",
        ) from error
    try:
        yield connection
    finally:
        connection.close()
