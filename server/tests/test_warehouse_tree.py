import sqlite3
import unittest

from app.warehouse_tree import COMPONENT_ROOT, FILAMENT_ROOT, MISC_ROOT, normalize_warehouse_tree


class WarehouseTreeMigrationTests(unittest.TestCase):
    def setUp(self):
        self.db = sqlite3.connect(":memory:")
        self.db.row_factory = sqlite3.Row
        self.db.executescript(
            """
            CREATE TABLE sync_state(id INTEGER PRIMARY KEY,current_revision INTEGER NOT NULL);
            INSERT INTO sync_state VALUES(1,0);
            CREATE TABLE inventory_groups(
                id TEXT PRIMARY KEY, inventory_type TEXT, parent_id TEXT, name TEXT,
                source TEXT, source_key TEXT, sort_order INTEGER, updated_at TEXT,
                deleted INTEGER DEFAULT 0, sync_revision INTEGER DEFAULT 0
            );
            CREATE TABLE components(
                id TEXT PRIMARY KEY, category TEXT, package_name TEXT, location TEXT,
                quantity INTEGER, inventory_managed INTEGER, deleted INTEGER DEFAULT 0,
                updated_at TEXT, sync_revision INTEGER DEFAULT 0
            );
            CREATE TABLE component_group_assignments(
                component_id TEXT PRIMARY KEY, group_id TEXT, classification_method TEXT,
                confidence INTEGER, updated_at TEXT, deleted INTEGER DEFAULT 0, sync_revision INTEGER DEFAULT 0
            );
            CREATE TABLE storage_locations(id TEXT PRIMARY KEY,name TEXT,updated_at TEXT,deleted INTEGER DEFAULT 0);
            CREATE TABLE component_allocations(
                component_id TEXT, location_id TEXT, quantity INTEGER,
                PRIMARY KEY(component_id,location_id)
            );
            CREATE TABLE stock_movements(
                id TEXT PRIMARY KEY, component_id TEXT, location_id TEXT,
                destination_location_id TEXT, updated_at TEXT, sync_revision INTEGER DEFAULT 0
            );
            CREATE TABLE filament_inventory(
                id TEXT PRIMARY KEY,brand TEXT,material TEXT,group_id TEXT,
                deleted INTEGER DEFAULT 0,updated_at TEXT,sync_revision INTEGER DEFAULT 0
            );
            CREATE TABLE misc_inventory(
                id TEXT PRIMARY KEY,group_id TEXT,deleted INTEGER DEFAULT 0,
                updated_at TEXT,sync_revision INTEGER DEFAULT 0
            );
            """
        )

    def tearDown(self):
        self.db.close()

    def test_legacy_records_are_moved_to_three_level_warehouse_tree(self):
        self.db.executescript(
            """
            INSERT INTO components VALUES('r1','电阻','0603','旧库位A',17,1,0,'2025-01-01',1);
            INSERT INTO components VALUES('c1','电容','贴片钽电容','旧库位B',8,1,0,'2025-01-01',2);
            INSERT INTO storage_locations VALUES('旧库位A','旧库位A','2025-01-01',0);
            INSERT INTO storage_locations VALUES('旧库位B','旧库位B','2025-01-01',0);
            INSERT INTO component_allocations VALUES('r1','旧库位A',10);
            INSERT INTO component_allocations VALUES('r1','旧库位B',7);
            INSERT INTO component_allocations VALUES('c1','旧库位B',8);
            INSERT INTO stock_movements VALUES('m1','r1','旧库位A','旧库位B','2025-01-01',1);
            INSERT INTO filament_inventory VALUES('f1','品牌A','PLA',NULL,0,'2025-01-01',1);
            INSERT INTO inventory_groups VALUES('old-tools','misc',NULL,'工具类','custom',NULL,0,'2025-01-01',0,1);
            INSERT INTO inventory_groups VALUES('old-tools-driver','misc','old-tools','螺丝刀','custom',NULL,0,'2025-01-01',0,2);
            INSERT INTO inventory_groups VALUES('old-tools-phillips','misc','old-tools-driver','十字螺丝刀','custom',NULL,0,'2025-01-01',0,3);
            INSERT INTO misc_inventory VALUES('x1','old-tools-phillips',0,'2025-01-01',1);
            INSERT INTO misc_inventory VALUES('x2','old-tools',0,'2025-01-01',1);
            INSERT INTO misc_inventory VALUES('x3',NULL,0,'2025-01-01',1);
            """
        )

        normalize_warehouse_tree(self.db)

        for component_id, quantity in (("r1", 17), ("c1", 8)):
            assignments = self.db.execute(
                "SELECT a.group_id,g.parent_id AS type_id,t.parent_id AS root_id "
                "FROM component_group_assignments a "
                "JOIN inventory_groups g ON g.id=a.group_id "
                "JOIN inventory_groups t ON t.id=g.parent_id WHERE a.component_id=?",
                (component_id,),
            ).fetchone()
            self.assertIsNotNone(assignments)
            self.assertEqual(assignments["root_id"], COMPONENT_ROOT)
            allocations = self.db.execute(
                "SELECT location_id,quantity FROM component_allocations WHERE component_id=?",
                (component_id,),
            ).fetchall()
            self.assertEqual(len(allocations), 1)
            self.assertEqual(allocations[0]["location_id"], assignments["group_id"])
            self.assertEqual(allocations[0]["quantity"], quantity)

        self.assertEqual(
            self.db.execute("SELECT deleted FROM storage_locations WHERE id='旧库位A'").fetchone()[0], 1
        )
        movement = self.db.execute(
            "SELECT location_id,destination_location_id FROM stock_movements WHERE id='m1'"
        ).fetchone()
        expected_package = self.db.execute(
            "SELECT group_id FROM component_group_assignments WHERE component_id='r1'"
        ).fetchone()[0]
        self.assertEqual(tuple(movement), (expected_package, expected_package))

        filament_leaf = self.db.execute(
            "SELECT parent_id FROM inventory_groups WHERE id=(SELECT group_id FROM filament_inventory WHERE id='f1')"
        ).fetchone()[0]
        self.assertNotEqual(filament_leaf, FILAMENT_ROOT)
        x1_group = self.db.execute("SELECT group_id FROM misc_inventory WHERE id='x1'").fetchone()[0]
        self.assertEqual(x1_group, "old-tools-phillips")
        self.assertEqual(
            self.db.execute("SELECT group_id FROM misc_inventory WHERE id='x2'").fetchone()[0], None
        )
        self.assertEqual(
            self.db.execute("SELECT group_id FROM misc_inventory WHERE id='x3'").fetchone()[0], None
        )

    def test_existing_type_selection_is_preserved_as_parent_of_package(self):
        self.db.executescript(
            """
            INSERT INTO inventory_groups VALUES('manual-type','component',NULL,'自定义电源类','custom',NULL,0,'2025-01-01',0,1);
            INSERT INTO components VALUES('p1','其他','SOT-23','旧库位',3,0,0,'2025-01-01',1);
            INSERT INTO component_group_assignments VALUES('p1','manual-type','manual',100,'2025-01-01',0,1);
            """
        )
        normalize_warehouse_tree(self.db)
        row = self.db.execute(
            "SELECT g.name,g.parent_id,t.parent_id AS root_id,a.classification_method "
            "FROM component_group_assignments a JOIN inventory_groups g ON g.id=a.group_id "
            "JOIN inventory_groups t ON t.id=g.parent_id WHERE a.component_id='p1'"
        ).fetchone()
        self.assertEqual(row["name"], "SOT-23")
        self.assertEqual(row["parent_id"], "manual-type")
        self.assertEqual(row["root_id"], COMPONENT_ROOT)
        self.assertEqual(row["classification_method"], "manual")

    def test_unknown_or_missing_component_taxonomy_stays_unassigned_without_placeholders(self):
        self.db.executescript(
            """
            INSERT INTO components VALUES('unknown-category','量子设备','', '旧默认库位', 6, 1, 0, '2025-01-01', 1);
            INSERT INTO components VALUES('missing-package','电阻','', '旧默认库位', 4, 1, 0, '2025-01-01', 2);
            INSERT INTO storage_locations VALUES('旧默认库位','默认库位','2025-01-01',0);
            INSERT INTO component_allocations VALUES('unknown-category','旧默认库位',6);
            INSERT INTO component_allocations VALUES('missing-package','旧默认库位',4);
            INSERT INTO stock_movements VALUES('m-unknown','unknown-category','旧默认库位','旧默认库位','2025-01-01',1);
            """
        )
        normalize_warehouse_tree(self.db)

        for component_id, quantity in (("unknown-category", 6), ("missing-package", 4)):
            row = self.db.execute(
                "SELECT location,quantity FROM components WHERE id=?", (component_id,)
            ).fetchone()
            self.assertEqual(row["location"], "")
            self.assertEqual(row["quantity"], quantity)
            self.assertIsNone(self.db.execute(
                "SELECT group_id FROM component_group_assignments WHERE component_id=? AND deleted=0",
                (component_id,),
            ).fetchone())
            self.assertEqual(self.db.execute(
                "SELECT COUNT(*) FROM component_allocations WHERE component_id=?", (component_id,)
            ).fetchone()[0], 0)
        self.assertEqual(self.db.execute(
            "SELECT COUNT(*) FROM inventory_groups WHERE name='未指定封装' AND deleted=0"
        ).fetchone()[0], 0)
        self.assertEqual(self.db.execute(
            "SELECT deleted FROM storage_locations WHERE id='旧默认库位'"
        ).fetchone()[0], 1)
        movement = self.db.execute(
            "SELECT location_id,destination_location_id FROM stock_movements WHERE id='m-unknown'"
        ).fetchone()
        self.assertEqual(tuple(movement), (None, None))

    def test_filament_without_brand_or_material_does_not_create_placeholder_groups(self):
        self.db.executescript(
            """
            INSERT INTO filament_inventory VALUES('f-missing-brand','','PLA','old-placeholder',0,'2025-01-01',1);
            INSERT INTO filament_inventory VALUES('f-missing-material','品牌B','','old-placeholder',0,'2025-01-01',2);
            INSERT INTO inventory_groups VALUES('old-placeholder','misc','filament-warehouse-root','未指定品牌','custom',NULL,0,'2025-01-01',0,1);
            """
        )
        normalize_warehouse_tree(self.db)
        self.assertIsNone(self.db.execute(
            "SELECT group_id FROM filament_inventory WHERE id='f-missing-brand'"
        ).fetchone()[0])
        self.assertIsNone(self.db.execute(
            "SELECT group_id FROM filament_inventory WHERE id='f-missing-material'"
        ).fetchone()[0])
        self.assertEqual(self.db.execute(
            "SELECT COUNT(*) FROM inventory_groups WHERE name IN ('未指定品牌','未指定种类') AND deleted=0"
        ).fetchone()[0], 0)

    def test_default_warehouse_bootstrap_does_not_advance_empty_sync_cursor(self):
        normalize_warehouse_tree(self.db)
        revision = self.db.execute("SELECT current_revision FROM sync_state WHERE id=1").fetchone()[0]
        self.assertEqual(revision, 0)
        roots = {
            row["id"]: row["name"]
            for row in self.db.execute(
                "SELECT id,name FROM inventory_groups WHERE parent_id IS NULL AND deleted=0"
            )
        }
        self.assertEqual(roots[COMPONENT_ROOT], "元件仓库")
        self.assertEqual(roots[FILAMENT_ROOT], "耗材仓库")
        self.assertEqual(roots[MISC_ROOT], "零件仓库")
        builtin_groups = self.db.execute(
            "SELECT COUNT(*) FROM inventory_groups WHERE source='builtin' AND sync_revision=0"
        ).fetchone()[0]
        self.assertGreaterEqual(builtin_groups, 3)
        normalize_warehouse_tree(self.db)
        self.assertEqual(
            self.db.execute("SELECT current_revision FROM sync_state WHERE id=1").fetchone()[0], 0
        )

    def test_existing_sync_history_versions_new_builtin_warehouse_nodes_once(self):
        self.db.execute("UPDATE sync_state SET current_revision=17 WHERE id=1")
        normalize_warehouse_tree(self.db)
        first_revision = self.db.execute(
            "SELECT current_revision FROM sync_state WHERE id=1"
        ).fetchone()[0]
        self.assertGreater(first_revision, 17)
        for group_id in (COMPONENT_ROOT, FILAMENT_ROOT, MISC_ROOT):
            revision = self.db.execute(
                "SELECT sync_revision FROM inventory_groups WHERE id=?", (group_id,)
            ).fetchone()[0]
            self.assertGreater(revision, 17)
        normalize_warehouse_tree(self.db)
        second_revision = self.db.execute(
            "SELECT current_revision FROM sync_state WHERE id=1"
        ).fetchone()[0]
        self.assertEqual(first_revision, second_revision)

    def test_rfid_brand_and_material_presets_are_preseeded_with_stable_ids(self):
        import hashlib

        normalize_warehouse_tree(self.db)

        def stable_id(prefix, *parts):
            digest = hashlib.sha256("\0".join(parts).encode("utf-8")).hexdigest()[:24]
            return f"{prefix}-{digest}"

        brand_specs = {
            "Bambu Lab": "PETG Basic",
            "Creality": "PLA",
            "Snapmaker": "PETG HF",
            "eSUN": "PETG",
            "Polymaker": "PLA",
        }
        for brand, material in brand_specs.items():
            brand_id = stable_id("filament-brand", brand.casefold())
            material_id = stable_id("filament-kind", brand.casefold(), material.casefold())
            brand_row = self.db.execute(
                "SELECT parent_id,name,source FROM inventory_groups WHERE id=? AND deleted=0",
                (brand_id,),
            ).fetchone()
            self.assertIsNotNone(brand_row, brand)
            self.assertEqual(tuple(brand_row), (FILAMENT_ROOT, brand, "builtin"))
            material_row = self.db.execute(
                "SELECT parent_id,name,source FROM inventory_groups WHERE id=? AND deleted=0",
                (material_id,),
            ).fetchone()
            self.assertIsNotNone(material_row, f"{brand}/{material}")
            self.assertEqual(tuple(material_row), (brand_id, material, "builtin"))

    def test_normalization_is_idempotent_and_advances_incremental_cursor(self):
        self.db.execute(
            "INSERT INTO components VALUES('r1','电阻','0603','旧库位',2,0,0,'2025-01-01',1)"
        )
        normalize_warehouse_tree(self.db)
        first_revision = self.db.execute("SELECT current_revision FROM sync_state").fetchone()[0]
        self.assertGreater(first_revision, 0)
        normalize_warehouse_tree(self.db)
        second_revision = self.db.execute("SELECT current_revision FROM sync_state").fetchone()[0]
        self.assertEqual(first_revision, second_revision)


if __name__ == "__main__":
    unittest.main()
