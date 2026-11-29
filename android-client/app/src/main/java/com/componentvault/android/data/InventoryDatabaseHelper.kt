package com.componentvault.android.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.File
import java.security.MessageDigest

class InventoryDatabaseHelper(private val appContext: Context) : SQLiteOpenHelper(
    appContext,
    DATABASE_NAME,
    null,
    DATABASE_VERSION,
) {
    init {
        createPreUpgradeSnapshotIfNeeded()
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE components (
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
                base_updated_at TEXT,
                inventory_unit_cost TEXT
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE UNIQUE INDEX idx_components_sku_active
            ON components(sku)
            WHERE deleted = 0
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE stock_movements (
                id TEXT PRIMARY KEY,
                component_id TEXT NOT NULL,
                movement_type TEXT NOT NULL,
                quantity INTEGER NOT NULL,
                reason TEXT NOT NULL,
                note TEXT,
                happened_at TEXT NOT NULL,
                updated_at TEXT NOT NULL,
                deleted INTEGER NOT NULL DEFAULT 0,
                location_id TEXT,
                destination_location_id TEXT,
                purchase_amount TEXT,
                cost_amount TEXT,
                source_ref TEXT
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE sync_queue (
                entity_type TEXT NOT NULL,
                entity_id TEXT NOT NULL,
                entity_updated_at TEXT NOT NULL,
                created_at TEXT NOT NULL,
                PRIMARY KEY (entity_type, entity_id)
            )
            """.trimIndent(),
        )
        createImportLearningTables(db)
        createBatchOperationTables(db)
        createMultiLocationTables(db)
        createTypedInventoryTables(db)
        normalizeWarehouseTree(db, enqueueChanges = false)
        createBackupTables(db)
        createBatchJlcTables(db)
        createInventoryReplayHistory(db)
        createOrderSourceIndex(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            createImportLearningTables(db)
        }
        if (oldVersion < 3) {
            createBatchOperationTables(db)
        }
        if (oldVersion < 4) {
            db.execSQL("ALTER TABLE components ADD COLUMN base_updated_at TEXT")
            db.execSQL("ALTER TABLE stock_movements ADD COLUMN location_id TEXT")
            db.execSQL("ALTER TABLE stock_movements ADD COLUMN destination_location_id TEXT")
            createMultiLocationTables(db)
            db.execSQL(
                """
                INSERT OR IGNORE INTO storage_locations(id, name, updated_at, deleted)
                SELECT CASE WHEN TRIM(location) = '' THEN '待整理' ELSE TRIM(location) END,
                       CASE WHEN TRIM(location) = '' THEN '待整理' ELSE TRIM(location) END,
                       MAX(updated_at), 0
                FROM components
                GROUP BY CASE WHEN TRIM(location) = '' THEN '待整理' ELSE TRIM(location) END
                """.trimIndent(),
            )
            db.execSQL(
                """
                INSERT OR REPLACE INTO component_allocations(component_id, location_id, quantity)
                SELECT id, CASE WHEN TRIM(location) = '' THEN '待整理' ELSE TRIM(location) END, quantity
                FROM components
                """.trimIndent(),
            )
            db.execSQL("UPDATE components SET base_updated_at = updated_at")
        }
        createBackupTables(db)
        if (oldVersion < 5) createBatchJlcTables(db)
        if (oldVersion < 6) {
            db.execSQL("ALTER TABLE components ADD COLUMN inventory_unit_cost TEXT")
            db.execSQL("ALTER TABLE stock_movements ADD COLUMN purchase_amount TEXT")
            db.execSQL("ALTER TABLE stock_movements ADD COLUMN cost_amount TEXT")
        }
        if (oldVersion < 7 && newVersion >= 7) createInventoryReplayHistory(db)
        if (oldVersion < 8 && newVersion >= 8) {
            db.execSQL("ALTER TABLE stock_movements ADD COLUMN source_ref TEXT")
            createOrderSourceIndex(db)
        }
        if (oldVersion < 9 && newVersion >= 9) {
            createTypedInventoryTables(db)
            appContext.getSharedPreferences("component_vault_inventory", Context.MODE_PRIVATE)
                .edit().putBoolean("legacy_classification_migration_pending", true).apply()
        }
        if (oldVersion < 10 && newVersion >= 10) {
            val assignmentColumns = db.rawQuery("PRAGMA table_info(component_group_assignments)", null).use { cursor ->
                buildSet { while (cursor.moveToNext()) add(cursor.getString(cursor.getColumnIndexOrThrow("name"))) }
            }
            if ("deleted" !in assignmentColumns) db.execSQL("ALTER TABLE component_group_assignments ADD COLUMN deleted INTEGER NOT NULL DEFAULT 0")
        }
        if (oldVersion < 11 && newVersion >= 11) {
            normalizeComponentCategoryTree(db, enqueueChanges = true)
        }
        if (oldVersion < 12 && newVersion >= 12) {
            val filamentColumns = db.rawQuery("PRAGMA table_info(filament_inventory)", null).use { cursor ->
                buildSet { while (cursor.moveToNext()) add(cursor.getString(cursor.getColumnIndexOrThrow("name"))) }
            }
            if ("group_id" !in filamentColumns) db.execSQL("ALTER TABLE filament_inventory ADD COLUMN group_id TEXT")
            normalizeWarehouseTree(db, enqueueChanges = true)
        }
    }

    private fun createOrderSourceIndex(db: SQLiteDatabase) {
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_movements_source_ref ON stock_movements(source_ref) WHERE source_ref IS NOT NULL")
    }

    private fun createInventoryReplayHistory(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS inventory_replay_history (
                id INTEGER PRIMARY KEY,
                component_id TEXT NOT NULL,
                created_at TEXT NOT NULL,
                local_snapshot TEXT NOT NULL
            )
            """.trimIndent(),
        )
    }

    private fun createImportLearningTables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS import_learning_mappings (
                id TEXT PRIMARY KEY,
                source_type TEXT NOT NULL,
                source_sku TEXT,
                source_mpn TEXT,
                resolved_name TEXT,
                resolved_category TEXT,
                resolved_package_name TEXT,
                resolved_model TEXT,
                resolved_brand TEXT,
                resolved_description TEXT,
                confidence INTEGER NOT NULL DEFAULT 100,
                last_used_at TEXT NOT NULL,
                created_at TEXT NOT NULL,
                updated_at TEXT NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE UNIQUE INDEX IF NOT EXISTS idx_import_learning_source_sku
            ON import_learning_mappings(source_sku)
            WHERE source_sku IS NOT NULL AND TRIM(source_sku) != ''
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE INDEX IF NOT EXISTS idx_import_learning_source_mpn
            ON import_learning_mappings(source_mpn)
            WHERE source_mpn IS NOT NULL AND TRIM(source_mpn) != ''
            """.trimIndent(),
        )
    }

    private fun createBatchOperationTables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS bom_releases (
                release_id TEXT PRIMARY KEY,
                batch_id TEXT NOT NULL,
                project_name TEXT NOT NULL,
                production_runs INTEGER NOT NULL CHECK (production_runs > 0),
                source_fingerprint TEXT NOT NULL,
                source_sheet TEXT NOT NULL,
                created_at TEXT NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE UNIQUE INDEX IF NOT EXISTS idx_bom_releases_batch_id
            ON bom_releases(batch_id)
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS component_hub_imports (
                source_fingerprint TEXT PRIMARY KEY,
                imported_count INTEGER NOT NULL CHECK (imported_count >= 0),
                skipped_count INTEGER NOT NULL CHECK (skipped_count >= 0),
                created_at TEXT NOT NULL
            )
            """.trimIndent(),
        )
    }

    private fun createMultiLocationTables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS storage_locations (
                id TEXT PRIMARY KEY CHECK (LENGTH(id) BETWEEN 1 AND 120),
                name TEXT NOT NULL CHECK (LENGTH(name) BETWEEN 1 AND 200),
                updated_at TEXT NOT NULL,
                deleted INTEGER NOT NULL DEFAULT 0 CHECK (deleted IN (0, 1))
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS component_allocations (
                component_id TEXT NOT NULL,
                location_id TEXT NOT NULL,
                quantity INTEGER NOT NULL CHECK (quantity >= 0),
                PRIMARY KEY (component_id, location_id),
                FOREIGN KEY (component_id) REFERENCES components(id),
                FOREIGN KEY (location_id) REFERENCES storage_locations(id)
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_allocations_location ON component_allocations(location_id)")
    }

    private fun createTypedInventoryTables(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS inventory_groups (
            id TEXT PRIMARY KEY, inventory_type TEXT NOT NULL CHECK(inventory_type IN ('component','misc')),
            parent_id TEXT, name TEXT NOT NULL, source TEXT NOT NULL DEFAULT 'custom', source_key TEXT,
            sort_order INTEGER NOT NULL DEFAULT 0, updated_at TEXT NOT NULL, deleted INTEGER NOT NULL DEFAULT 0
        )""".trimIndent())
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_local_inventory_groups_parent ON inventory_groups(inventory_type,parent_id,deleted,sort_order)")
        db.execSQL("""CREATE TABLE IF NOT EXISTS inventory_group_rules (
            id TEXT PRIMARY KEY, group_id TEXT NOT NULL, priority INTEGER NOT NULL DEFAULT 100,
            matcher_json TEXT NOT NULL, enabled INTEGER NOT NULL DEFAULT 1, updated_at TEXT NOT NULL, deleted INTEGER NOT NULL DEFAULT 0
        )""".trimIndent())
        db.execSQL("""CREATE TABLE IF NOT EXISTS component_group_assignments (
            component_id TEXT PRIMARY KEY, group_id TEXT NOT NULL, classification_method TEXT NOT NULL DEFAULT 'manual',
            confidence INTEGER, updated_at TEXT NOT NULL, deleted INTEGER NOT NULL DEFAULT 0
        )""".trimIndent())
        db.execSQL("""CREATE TABLE IF NOT EXISTS filament_inventory (
            id TEXT PRIMARY KEY, material TEXT NOT NULL, brand TEXT NOT NULL, color_name TEXT NOT NULL,
            color_hex TEXT, diameter_mm TEXT NOT NULL DEFAULT '1.75', initial_weight_g TEXT NOT NULL,
            remaining_weight_g TEXT NOT NULL, spool_weight_g TEXT, sku TEXT, note TEXT, group_id TEXT,
            updated_at TEXT NOT NULL, deleted INTEGER NOT NULL DEFAULT 0
        )""".trimIndent())
        db.execSQL("""CREATE TABLE IF NOT EXISTS misc_inventory (
            id TEXT PRIMARY KEY, sku TEXT, name TEXT NOT NULL, description TEXT, group_id TEXT, unit TEXT NOT NULL DEFAULT '件',
            quantity INTEGER NOT NULL DEFAULT 0 CHECK(quantity >= 0), min_stock INTEGER NOT NULL DEFAULT 0 CHECK(min_stock >= 0),
            updated_at TEXT NOT NULL, deleted INTEGER NOT NULL DEFAULT 0
        )""".trimIndent())
        db.execSQL("""CREATE TABLE IF NOT EXISTS typed_inventory_movements (
            id TEXT PRIMARY KEY, inventory_type TEXT NOT NULL CHECK(inventory_type IN ('filament','misc')),
            item_id TEXT NOT NULL, movement_type TEXT NOT NULL CHECK(movement_type IN ('inbound','outbound','adjustment')),
            quantity TEXT NOT NULL, unit TEXT NOT NULL, reason TEXT NOT NULL, note TEXT,
            source_group_id TEXT, destination_group_id TEXT, happened_at TEXT NOT NULL, updated_at TEXT NOT NULL,
            deleted INTEGER NOT NULL DEFAULT 0
        )""".trimIndent())
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_local_typed_movements_item ON typed_inventory_movements(inventory_type,item_id,updated_at)")
        val now = utcNow()
        db.execSQL(
            "INSERT OR IGNORE INTO inventory_groups(id,inventory_type,parent_id,name,source,source_key,sort_order,updated_at,deleted) VALUES('lcsc-component-library','component',NULL,'元件仓库','builtin','component-library-root',-1000,?,0)",
            arrayOf(now),
        )
        listOf(
            "resistor" to "电阻", "capacitor" to "电容", "inductor" to "电感", "diode" to "二极管",
            "transistor" to "晶体管", "ic" to "集成电路", "connector" to "连接器", "sensor" to "传感器",
            "switch" to "开关", "power" to "电源管理", "protection" to "保护器件", "other" to "其他元件",
        ).forEachIndexed { index, (key, name) ->
            db.execSQL(
                "INSERT OR IGNORE INTO inventory_groups(id,inventory_type,parent_id,name,source,source_key,sort_order,updated_at,deleted) VALUES(?, 'component', 'lcsc-component-library', ?, 'builtin', ?, ?, ?, 0)",
                arrayOf("lcsc-root-$key", name, key, index, now),
            )
        }
    }

    private fun normalizeWarehouseTree(db: SQLiteDatabase, enqueueChanges: Boolean) {
        val now = utcNow()
        val filamentColumns = db.rawQuery("PRAGMA table_info(filament_inventory)", null).use { cursor ->
            buildSet { while (cursor.moveToNext()) add(cursor.getString(cursor.getColumnIndexOrThrow("name"))) }
        }
        if ("group_id" !in filamentColumns) db.execSQL("ALTER TABLE filament_inventory ADD COLUMN group_id TEXT")
        db.execSQL("UPDATE inventory_groups SET name='元件仓库',parent_id=NULL,source='builtin',source_key='component-library-root',updated_at=? WHERE id='lcsc-component-library' AND deleted=0", arrayOf(now))
        db.execSQL("INSERT OR IGNORE INTO inventory_groups(id,inventory_type,parent_id,name,source,source_key,sort_order,updated_at,deleted) VALUES('filament-warehouse-root','misc',NULL,'耗材仓库','builtin','filament-warehouse-root',-900,?,0)", arrayOf(now))
        db.execSQL("INSERT OR IGNORE INTO inventory_groups(id,inventory_type,parent_id,name,source,source_key,sort_order,updated_at,deleted) VALUES('misc-warehouse-root','misc',NULL,'物品仓库','builtin','misc-warehouse-root',-800,?,0)", arrayOf(now))
        db.execSQL("UPDATE inventory_groups SET name='耗材仓库',parent_id=NULL,source='builtin',source_key='filament-warehouse-root',updated_at=?,deleted=0 WHERE id='filament-warehouse-root'", arrayOf(now))
        db.execSQL("UPDATE inventory_groups SET name='物品仓库',parent_id=NULL,source='builtin',source_key='misc-warehouse-root',updated_at=?,deleted=0 WHERE id='misc-warehouse-root'", arrayOf(now))
        db.execSQL("UPDATE inventory_groups SET parent_id='misc-warehouse-root',updated_at=? WHERE inventory_type='misc' AND parent_id IS NULL AND id NOT IN ('filament-warehouse-root','misc-warehouse-root') AND deleted=0", arrayOf(now))

        data class FilamentGroupSeed(val id: String, val brand: String, val material: String)
        val filamentRows = mutableListOf<FilamentGroupSeed>()
        db.rawQuery("SELECT id,brand,material FROM filament_inventory WHERE deleted=0", null).use { cursor ->
            while (cursor.moveToNext()) {
                val brand = cursor.getString(1)?.trim().orEmpty().ifBlank { "未指定品牌" }
                val material = cursor.getString(2)?.trim().orEmpty().ifBlank { "未指定种类" }
                filamentRows += FilamentGroupSeed(cursor.getString(0), brand, material)
            }
        }
        fun stableGroupId(prefix: String, parts: List<String>): String {
            val bytes = MessageDigest.getInstance("SHA-256").digest(parts.joinToString("\u0000").toByteArray(Charsets.UTF_8))
            return prefix + bytes.take(12).joinToString("") { "%02x".format(it.toInt() and 0xff) }
        }
        filamentRows.forEach { row ->
            val brandKey = row.brand.lowercase(java.util.Locale.ROOT)
            val materialKey = row.material.lowercase(java.util.Locale.ROOT)
            val brandId = stableGroupId("filament-brand-", listOf(brandKey))
            val materialId = stableGroupId("filament-kind-", listOf(brandKey, materialKey))
            db.execSQL("INSERT OR IGNORE INTO inventory_groups(id,inventory_type,parent_id,name,source,source_key,sort_order,updated_at,deleted) VALUES(?,'misc','filament-warehouse-root',?,'custom',?,0,?,0)", arrayOf(brandId,row.brand,"filament-brand:$brandKey",now))
            db.execSQL("INSERT OR IGNORE INTO inventory_groups(id,inventory_type,parent_id,name,source,source_key,sort_order,updated_at,deleted) VALUES(?,'misc',?,?, 'custom',?,0,?,0)", arrayOf(materialId,brandId,row.material,"filament-kind:$brandKey:$materialKey",now))
            db.execSQL("UPDATE filament_inventory SET group_id=? WHERE id=? AND (group_id IS NULL OR group_id='')", arrayOf(materialId,row.id))
            if (enqueueChanges) { enqueueEntity(db, "inventory_group", brandId, now); enqueueEntity(db, "inventory_group", materialId, now) }
        }

        // Keep the old miscellaneous branches but flatten anything deeper than
        // level two. Existing group IDs are retained for movement history references.
        fun loadMiscParents(): Map<String, String?> {
            val result = linkedMapOf<String, String?>()
            db.rawQuery("SELECT id,parent_id FROM inventory_groups WHERE inventory_type='misc' AND deleted=0", null).use { cursor ->
                while (cursor.moveToNext()) result[cursor.getString(0)] = if (cursor.isNull(1)) null else cursor.getString(1)
            }
            return result
        }
        fun pathToMiscRoot(id: String, parents: Map<String, String?>): List<String>? {
            val path = mutableListOf<String>()
            var current: String? = id
            val seen = mutableSetOf<String>()
            while (current != null && seen.add(current)) {
                path += current
                if (current == "misc-warehouse-root") return path
                current = parents[current]
            }
            return null
        }
        val oldParents = loadMiscParents()
        oldParents.keys.forEach { id ->
            val path = pathToMiscRoot(id, oldParents) ?: return@forEach
            if (path.size > 3) {
                val firstLevelId = path[path.lastIndex - 1]
                db.execSQL("UPDATE inventory_groups SET parent_id=?,updated_at=? WHERE id=?", arrayOf(firstLevelId, now, id))
            }
        }
        val currentParents = loadMiscParents()
        fun ensureDefaultLeaf(parentId: String): String {
            val leafId = if (parentId == "misc-default-category") "misc-default-kind" else stableGroupId("misc-default-kind-", listOf(parentId))
            db.execSQL(
                "INSERT OR IGNORE INTO inventory_groups(id,inventory_type,parent_id,name,source,source_key,sort_order,updated_at,deleted) VALUES(?,'misc',?,'默认分类','custom',?,0,?,0)",
                arrayOf(leafId, parentId, "misc-default-kind:$parentId", now),
            )
            if (enqueueChanges) enqueueEntity(db, "inventory_group", leafId, now)
            return leafId
        }
        db.execSQL(
            "INSERT OR IGNORE INTO inventory_groups(id,inventory_type,parent_id,name,source,source_key,sort_order,updated_at,deleted) VALUES('misc-default-category','misc','misc-warehouse-root','未分类','custom','misc-default-category',0,?,0)",
            arrayOf(now),
        )
        val fallbackLeafId = ensureDefaultLeaf("misc-default-category")
        val miscRows = mutableListOf<Pair<String, String?>>()
        db.rawQuery("SELECT id,group_id FROM misc_inventory WHERE deleted=0", null).use { cursor ->
            while (cursor.moveToNext()) miscRows += cursor.getString(0) to if (cursor.isNull(1)) null else cursor.getString(1)
        }
        miscRows.forEach { (itemId, originalGroupId) ->
            val path = originalGroupId?.let { pathToMiscRoot(it, currentParents) }
            val depth = path?.size?.minus(1)
            val targetGroupId = when {
                originalGroupId.isNullOrBlank() || path == null -> fallbackLeafId
                depth == 1 -> ensureDefaultLeaf(originalGroupId)
                depth == 2 -> originalGroupId
                else -> fallbackLeafId
            }
            if (targetGroupId != originalGroupId) {
                db.execSQL("UPDATE misc_inventory SET group_id=? WHERE id=?", arrayOf(targetGroupId, itemId))
                if (enqueueChanges) enqueueEntity(db, "misc_item", itemId, now)
            }
        }
        InventoryClassificationService.classifyUnassigned(db)
        normalizeComponentPackageLocations(db, now, enqueueChanges)
    }

    private fun normalizeComponentPackageLocations(db: SQLiteDatabase, now: String, enqueueChanges: Boolean) {
        val packages = mutableSetOf<String>()
        val components = mutableListOf<Triple<String, String, String>>()
        db.rawQuery(
            "SELECT c.id,a.group_id,kind.name || ' / ' || package.name " +
                "FROM components c JOIN component_group_assignments a ON a.component_id=c.id AND a.deleted=0 " +
                "JOIN inventory_groups package ON package.id=a.group_id AND package.deleted=0 " +
                "JOIN inventory_groups kind ON kind.id=package.parent_id AND kind.deleted=0 " +
                "WHERE c.deleted=0 AND package.inventory_type='component' AND kind.parent_id='lcsc-component-library'",
            null,
        ).use { cursor ->
            while (cursor.moveToNext()) components += Triple(cursor.getString(0), cursor.getString(1), cursor.getString(2))
        }
        components.forEach { (componentId, packageId, packageName) ->
            packages += packageId
            db.execSQL(
                "INSERT OR REPLACE INTO storage_locations(id,name,updated_at,deleted) VALUES(?,?,?,0)",
                arrayOf(packageId, packageName, now),
            )
            val allocation = db.rawQuery(
                "SELECT COALESCE(SUM(quantity),0),COUNT(*) FROM component_allocations WHERE component_id=?",
                arrayOf(componentId),
            ).use { cursor -> cursor.moveToFirst(); cursor.getLong(0) to cursor.getInt(1) }
            if (allocation.second > 0) {
                val current = db.rawQuery(
                    "SELECT quantity FROM component_allocations WHERE component_id=? AND location_id=?",
                    arrayOf(componentId, packageId),
                ).use { cursor -> if (cursor.moveToFirst()) cursor.getLong(0) else null }
                if (current != allocation.first || allocation.second > 1) {
                    db.delete("component_allocations", "component_id=?", arrayOf(componentId))
                    db.execSQL(
                        "INSERT INTO component_allocations(component_id,location_id,quantity) VALUES(?,?,?)",
                        arrayOf(componentId, packageId, allocation.first),
                    )
                }
            }
            val oldLocation = db.rawQuery("SELECT location FROM components WHERE id=?", arrayOf(componentId)).use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
            if (oldLocation != packageId) {
                db.execSQL("UPDATE components SET location=?,updated_at=? WHERE id=?", arrayOf(packageId, now, componentId))
                if (enqueueChanges) enqueueEntity(db, "component", componentId, now)
            }
            val movementIds = mutableListOf<String>()
            db.rawQuery(
                "SELECT id FROM stock_movements WHERE component_id=? AND (location_id IS NOT NULL OR destination_location_id IS NOT NULL) " +
                    "AND (location_id IS NOT ? OR destination_location_id IS NOT ?)",
                arrayOf(componentId, packageId, packageId),
            ).use { cursor -> while (cursor.moveToNext()) movementIds += cursor.getString(0) }
            movementIds.forEach { movementId ->
                db.execSQL(
                    "UPDATE stock_movements SET location_id=CASE WHEN location_id IS NULL THEN NULL ELSE ? END," +
                        "destination_location_id=CASE WHEN destination_location_id IS NULL THEN NULL ELSE ? END,updated_at=? WHERE id=?",
                    arrayOf(packageId, packageId, now, movementId),
                )
                if (enqueueChanges) enqueueEntity(db, "stock_movement", movementId, now)
            }
        }
        if (packages.isEmpty()) {
            db.execSQL("UPDATE storage_locations SET deleted=1,updated_at=? WHERE deleted=0", arrayOf(now))
        } else {
            val placeholders = packages.joinToString(",") { "?" }
            db.execSQL(
                "UPDATE storage_locations SET deleted=1,updated_at=? WHERE deleted=0 AND id NOT IN ($placeholders)",
                arrayOf(now, *packages.sorted().toTypedArray()),
            )
        }
    }

    private fun normalizeComponentCategoryTree(db: SQLiteDatabase, enqueueChanges: Boolean) {
        val now = utcNow()
        val rootId = "lcsc-component-library" // Stable legacy sync ID; the tree is fully local.
        db.execSQL(
            "INSERT OR IGNORE INTO inventory_groups(id,inventory_type,parent_id,name,source,source_key,sort_order,updated_at,deleted) VALUES(?,'component',NULL,'元件仓库','builtin','component-library-root',-1000,?,0)",
            arrayOf(rootId, now),
        )
        db.execSQL(
            "UPDATE inventory_groups SET name='元件仓库',parent_id=NULL,source='builtin',source_key='component-library-root',updated_at=? WHERE id=? AND deleted=0",
            arrayOf(now, rootId),
        )
        val defaultTypes = listOf(
            "resistor" to "电阻", "capacitor" to "电容", "inductor" to "电感", "diode" to "二极管",
            "transistor" to "晶体管", "ic" to "集成电路", "connector" to "连接器", "sensor" to "传感器",
            "switch" to "开关", "power" to "电源管理", "protection" to "保护器件", "other" to "其他元件",
        )
        defaultTypes.forEachIndexed { index, (key, name) ->
            db.execSQL(
                "INSERT OR IGNORE INTO inventory_groups(id,inventory_type,parent_id,name,source,source_key,sort_order,updated_at,deleted) VALUES(?, 'component', ?, ?, 'builtin', ?, ?, ?, 0)",
                arrayOf("lcsc-root-$key", rootId, name, key, index, now),
            )
            db.execSQL(
                "UPDATE inventory_groups SET parent_id=?,source='builtin',source_key=?,updated_at=? WHERE id=? AND deleted=0",
                arrayOf(rootId, key, now, "lcsc-root-$key"),
            )
        }

        // Collapse the earlier intermediate package wrapper without losing children.
        db.rawQuery(
            "SELECT id FROM inventory_groups WHERE inventory_type='component' AND parent_id=? AND name='封装分类' AND deleted=0",
            arrayOf(rootId),
        ).use { cursor ->
            val wrappers = buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }
            wrappers.forEach { wrapperId ->
                db.execSQL("UPDATE inventory_groups SET parent_id=?,updated_at=? WHERE parent_id=? AND deleted=0", arrayOf(rootId, now, wrapperId))
                db.execSQL("UPDATE inventory_groups SET deleted=1,updated_at=? WHERE id=?", arrayOf(now, wrapperId))
            }
        }
        db.execSQL(
            "UPDATE inventory_groups SET parent_id=?,source='custom',source_key=NULL,updated_at=? WHERE inventory_type='component' AND parent_id IS NULL AND id<>? AND deleted=0",
            arrayOf(rootId, now, rootId),
        )
        data class GroupRow(val id: String, val parentId: String?, val name: String, val source: String, val sourceKey: String?)
        val rows = mutableListOf<GroupRow>()
        db.rawQuery(
            "SELECT id,parent_id,name,source,source_key FROM inventory_groups WHERE inventory_type='component' AND deleted=0 AND id<>?",
            arrayOf(rootId),
        ).use { cursor ->
            while (cursor.moveToNext()) rows += GroupRow(
                cursor.getString(0), cursor.getString(1), cursor.getString(2), cursor.getString(3), cursor.getString(4),
            )
        }
        val byId = rows.associateBy { it.id }
        fun chainToRoot(id: String): List<GroupRow>? {
            val chain = mutableListOf<GroupRow>()
            val seen = mutableSetOf(id)
            var current = byId[id]
            while (current != null) {
                chain += current
                val parent = current.parentId ?: return null
                if (parent == rootId) return chain.asReversed()
                if (!seen.add(parent)) return null
                current = byId[parent]
            }
            return null
        }
        val chains = rows.associate { row ->
            val chain = chainToRoot(row.id) ?: run {
                db.execSQL("UPDATE inventory_groups SET parent_id=?,source='custom',source_key=NULL,updated_at=? WHERE id=?", arrayOf(rootId, now, row.id))
                listOf(row)
            }
            row.id to chain
        }
        val flatIds = mutableMapOf<Pair<String, String>, String>()
        chains.forEach { (groupId, chain) ->
            if (chain.size <= 2) return@forEach
            val typeId = chain.first().id
            val packagePath = chain.drop(1).joinToString(" / ") { it.name }
            val key = typeId to packagePath
            // Must match server/app/database.py so both sides converge on one node ID.
            val packageId = flatIds.getOrPut(key) {
                val digest = MessageDigest.getInstance("SHA-256")
                    .digest((typeId + "\u0000" + packagePath).toByteArray(Charsets.UTF_8))
                    .take(12)
                    .joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }
                "local-package-$digest"
            }
            db.execSQL(
                "INSERT OR IGNORE INTO inventory_groups(id,inventory_type,parent_id,name,source,source_key,sort_order,updated_at,deleted) VALUES(?,'component',?,?,'custom',?,0,?,0)",
                arrayOf(packageId, typeId, packagePath, "package-path:${packageId.removePrefix("local-package-")}", now),
            )
            db.execSQL("UPDATE component_group_assignments SET group_id=?,updated_at=? WHERE group_id=? AND deleted=0", arrayOf(packageId, now, groupId))
            db.execSQL("UPDATE inventory_group_rules SET group_id=?,updated_at=? WHERE group_id=? AND deleted=0", arrayOf(packageId, now, groupId))
            db.execSQL("UPDATE inventory_groups SET deleted=1,updated_at=? WHERE id=?", arrayOf(now, groupId))
            if (enqueueChanges) {
                enqueueEntity(db, "inventory_group", packageId, now)
                enqueueEntity(db, "inventory_group", groupId, now)
            }
        }
        chains.forEach { (groupId, chain) ->
            if (chain.size > 2) return@forEach
            val desired = when {
                chain.size == 1 && groupId in defaultTypes.map { "lcsc-root-${it.first}" } -> "builtin"
                else -> "custom"
            }
            val sourceKey = when {
                groupId == "lcsc-component-library" -> "component-library-root"
                chain.size == 1 -> defaultTypes.firstOrNull { "lcsc-root-${it.first}" == groupId }?.first
                else -> chain.last().sourceKey?.takeUnless { it.startsWith("lcsc:") }
                    ?: if (chain.size == 2) "package:${chain.last().name}" else null
            }
            db.execSQL("UPDATE inventory_groups SET source=?,source_key=?,updated_at=? WHERE id=? AND deleted=0", arrayOf(desired, sourceKey, now, groupId))
            if (enqueueChanges && (chain.first().source == "lcsc-baseline" || chain.last().sourceKey?.startsWith("lcsc:") == true)) {
                enqueueEntity(db, "inventory_group", groupId, now)
            }
        }
    }

    private fun createBackupTables(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS inventory_backup_imports (fingerprint TEXT PRIMARY KEY, source TEXT NOT NULL, imported_at TEXT NOT NULL)")
    }

    private fun createBatchJlcTables(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS batch_jlc_receipts (
            row_id TEXT PRIMARY KEY, session_id TEXT NOT NULL, component_id TEXT NOT NULL,
            movement_id TEXT NOT NULL, committed_at TEXT NOT NULL)""")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_batch_jlc_receipts_session ON batch_jlc_receipts(session_id)")
    }

    private fun createPreUpgradeSnapshotIfNeeded() {
        val databaseFile = appContext.getDatabasePath(DATABASE_NAME)
        if (!databaseFile.isFile) return
        val currentVersion = runCatching {
            SQLiteDatabase.openDatabase(databaseFile.path, null, SQLiteDatabase.OPEN_READONLY).use { it.version }
        }.getOrNull() ?: return
        if (currentVersion >= DATABASE_VERSION) return
        val backupDirectory = File(appContext.noBackupFilesDir, "database-preupgrade").apply { mkdirs() }
        val prefix = "component-vault-v$currentVersion-${System.currentTimeMillis()}"
        val database = SQLiteDatabase.openDatabase(databaseFile.path, null, SQLiteDatabase.OPEN_READWRITE)
        try {
            database.rawQuery("PRAGMA busy_timeout=10000", null).use { cursor ->
                check(cursor.moveToFirst()) { "Unable to configure the pre-upgrade backup lock timeout." }
            }
            database.execSQL("BEGIN EXCLUSIVE")
            try {
                // EXCLUSIVE prevents writers and checkpoints while the coherent DB/WAL set is copied.
                listOf("", "-wal", "-shm").forEach { suffix ->
                    val source = File(databaseFile.path + suffix)
                    if (source.isFile) source.copyTo(
                        File(backupDirectory, prefix + ".db" + suffix),
                        overwrite = false,
                    )
                }
            } finally {
                database.execSQL("ROLLBACK")
            }
        } catch (error: Exception) {
            backupDirectory.listFiles { file -> file.name.startsWith(prefix) }
                ?.forEach(File::delete)
            throw IllegalStateException("Unable to create a consistent pre-upgrade inventory backup.", error)
        } finally {
            database.close()
        }
    }

    private companion object {
        const val DATABASE_NAME = "component-vault.db"
        const val DATABASE_VERSION = 12
    }
}
