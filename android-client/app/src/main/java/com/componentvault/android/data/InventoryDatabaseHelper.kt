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
        normalizeComponentCategoryTree(db, enqueueChanges = false)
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
        if (oldVersion < 13 && newVersion >= 13) {
            normalizeComponentCategoryTree(db, enqueueChanges = true)
            normalizeWarehouseTree(db, enqueueChanges = true)
        }
        if (oldVersion < 14 && newVersion >= 14) {
            // Re-apply the unified category/package model. Legacy intermediate nodes
            // are retired; actual package leaves are rebuilt only from each component's
            // own category/package fields, never from old warehouse labels.
            normalizeComponentCategoryTree(db, enqueueChanges = true)
            ensureComponentPackageLeavesFromRecords(db, utcNow(), enqueueChanges = true)
            normalizeWarehouseTree(db, enqueueChanges = true)
        }
        if (oldVersion < 15 && newVersion >= 15) {
            // The component warehouse now starts with an empty root. Retire only the
            // old built-in type presets, then rebuild the kinds/package leaves required
            // by real component records so existing inventory keeps its classification.
            val now = utcNow()
            retireDefaultComponentKinds(db, now, enqueueChanges = true)
            ensureComponentPackageLeavesFromRecords(db, now, enqueueChanges = true)
            InventoryClassificationService.classifyUnassigned(db)
            normalizeComponentPackageLocations(db, now, enqueueChanges = true)
        }
        if (oldVersion < 16 && newVersion >= 16) {
            // Add gradient color stops and consumable minimum-stock columns to existing
            // installations without requiring users to clear or re-import their data.
            normalizeWarehouseTree(db, enqueueChanges = true)
        }
        if (oldVersion < 17 && newVersion >= 17) {
            // Pre-seed RFID brand/material branches while preserving existing renamed nodes.
            normalizeWarehouseTree(db, enqueueChanges = false)
        }
        if (oldVersion < 18 && newVersion >= 18) {
            // Reconcile pre-existing user-created brand/material nodes with the RFID
            // presets. This avoids duplicate branches when upgrading databases that
            // already contain (for example) a manually-created Polymaker category.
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
            color_hex TEXT, color_stops_json TEXT, diameter_mm TEXT NOT NULL DEFAULT '1.75', initial_weight_g TEXT NOT NULL,
            remaining_weight_g TEXT NOT NULL, min_stock_g TEXT NOT NULL DEFAULT '0', spool_weight_g TEXT, sku TEXT, note TEXT, group_id TEXT,
            updated_at TEXT NOT NULL, deleted INTEGER NOT NULL DEFAULT 0
        )""".trimIndent())
        db.execSQL("""CREATE TABLE IF NOT EXISTS misc_inventory (
            id TEXT PRIMARY KEY, sku TEXT, name TEXT NOT NULL, description TEXT, image_url TEXT, group_id TEXT, unit TEXT NOT NULL DEFAULT '件',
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
    }

    private fun filamentStableGroupId(prefix: String, parts: List<String>): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(parts.joinToString("\u0000").toByteArray(Charsets.UTF_8))
        return prefix + digest.take(12).joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    private fun activeFilamentGroupIds(db: SQLiteDatabase, parentId: String, name: String): List<String> =
        db.rawQuery(
            "SELECT id FROM inventory_groups WHERE inventory_type='misc' AND parent_id=? " +
                "AND name=? COLLATE NOCASE AND deleted=0 ORDER BY sort_order,id",
            arrayOf(parentId, name),
        ).use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.getString(0)) } }

    private fun filamentGroupNameById(db: SQLiteDatabase, id: String): String? = db.rawQuery(
        "SELECT name FROM inventory_groups WHERE id=?",
        arrayOf(id),
    ).use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }

    /** Ensures one brand node exists and folds same-name legacy nodes into its stable ID. */
    private fun ensureFilamentBrandGroup(
        db: SQLiteDatabase,
        brand: String,
        now: String,
        source: String,
        sortOrder: Int,
        enqueueChanges: Boolean,
    ): String {
        val label = brand.trim()
        require(label.isNotBlank())
        val key = label.lowercase(java.util.Locale.ROOT)
        val sourceKey = "filament-brand:$key"
        val stableId = filamentStableGroupId("filament-brand-", listOf(key))
        val storedName = filamentGroupNameById(db, stableId)
        val canonicalName = storedName?.takeIf(String::isNotBlank) ?: label

        if (storedName == null) {
            db.insertWithOnConflict("inventory_groups", null, android.content.ContentValues().apply {
                put("id", stableId); put("inventory_type", "misc"); put("parent_id", "filament-warehouse-root")
                put("name", label); put("source", source); put("source_key", sourceKey)
                put("sort_order", sortOrder); put("updated_at", now); put("deleted", 0)
            }, SQLiteDatabase.CONFLICT_IGNORE)
        }
        // Reactivate the deterministic node, but deliberately do not overwrite its
        // visible name: users may have renamed a built-in brand in the warehouse tree.
        db.execSQL(
            "UPDATE inventory_groups SET inventory_type='misc',parent_id=?,updated_at=?,deleted=0 " +
                "WHERE id=?",
            arrayOf("filament-warehouse-root", now, stableId),
        )

        // Only fold same-label legacy branches when the preset has not been renamed.
        // A renamed preset and a newly-created brand with its former label are distinct.
        if (canonicalName.equals(label, ignoreCase = true)) {
            activeFilamentGroupIds(db, "filament-warehouse-root", label)
                .filter { it != stableId }
                .forEach { duplicateBrandId ->
                    val childRows = mutableListOf<Pair<String, String>>()
                    db.rawQuery(
                        "SELECT id,name FROM inventory_groups WHERE inventory_type='misc' AND parent_id=? AND deleted=0",
                        arrayOf(duplicateBrandId),
                    ).use { cursor -> while (cursor.moveToNext()) childRows += cursor.getString(0) to cursor.getString(1) }
                    childRows.forEach { (duplicateLeafId, leafName) ->
                        val existingLeaf = activeFilamentGroupIds(db, stableId, leafName).firstOrNull()
                        if (existingLeaf != null) {
                            db.execSQL("UPDATE inventory_groups SET deleted=1,updated_at=? WHERE id=?", arrayOf(now, duplicateLeafId))
                            if (enqueueChanges) enqueueEntity(db, "inventory_group", duplicateLeafId, now)
                        } else {
                            db.execSQL("UPDATE inventory_groups SET parent_id=?,updated_at=? WHERE id=?", arrayOf(stableId, now, duplicateLeafId))
                            if (enqueueChanges) enqueueEntity(db, "inventory_group", duplicateLeafId, now)
                        }
                    }
                    db.execSQL("UPDATE inventory_groups SET deleted=1,updated_at=? WHERE id=?", arrayOf(now, duplicateBrandId))
                    if (enqueueChanges) enqueueEntity(db, "inventory_group", duplicateBrandId, now)
                }
        }
        if (enqueueChanges) enqueueEntity(db, "inventory_group", stableId, now)
        return stableId
    }

    /** Ensures one material leaf exists under a brand and merges duplicate leaves. */
    private fun ensureFilamentMaterialGroup(
        db: SQLiteDatabase,
        brandId: String,
        brand: String,
        material: String,
        now: String,
        source: String,
        sortOrder: Int,
        enqueueChanges: Boolean,
    ): String {
        val label = material.trim()
        require(label.isNotBlank())
        val brandKey = brand.trim().lowercase(java.util.Locale.ROOT)
        val materialKey = label.lowercase(java.util.Locale.ROOT)
        val sourceKey = "filament-kind:$brandKey:$materialKey"
        val stableId = filamentStableGroupId("filament-kind-", listOf(brandKey, materialKey))
        val storedName = filamentGroupNameById(db, stableId)
        val canonicalName = storedName?.takeIf(String::isNotBlank) ?: label

        if (storedName == null) {
            db.insertWithOnConflict("inventory_groups", null, android.content.ContentValues().apply {
                put("id", stableId); put("inventory_type", "misc"); put("parent_id", brandId)
                put("name", label); put("source", source); put("source_key", sourceKey)
                put("sort_order", sortOrder); put("updated_at", now); put("deleted", 0)
            }, SQLiteDatabase.CONFLICT_IGNORE)
        }
        db.execSQL(
            "UPDATE inventory_groups SET inventory_type='misc',parent_id=?,updated_at=?,deleted=0 " +
                "WHERE id=?",
            arrayOf(brandId, now, stableId),
        )

        if (canonicalName.equals(label, ignoreCase = true)) {
            activeFilamentGroupIds(db, brandId, label)
                .filter { it != stableId }
                .forEach { duplicateId ->
                    db.execSQL("UPDATE inventory_groups SET deleted=1,updated_at=? WHERE id=?", arrayOf(now, duplicateId))
                    if (enqueueChanges) enqueueEntity(db, "inventory_group", duplicateId, now)
                }
        }
        if (enqueueChanges) enqueueEntity(db, "inventory_group", stableId, now)
        return stableId
    }

    private fun seedFilamentPresetTree(db: SQLiteDatabase, now: String, enqueueChanges: Boolean) {
        FilamentWarehousePreset.brands.entries.forEachIndexed { brandOrder, (brand, materials) ->
            val brandId = ensureFilamentBrandGroup(
                db, brand, now, source = "builtin", sortOrder = brandOrder, enqueueChanges = enqueueChanges,
            )
            materials.forEachIndexed { materialOrder, material ->
                ensureFilamentMaterialGroup(
                    db, brandId, brand, material, now, source = "builtin", sortOrder = materialOrder,
                    enqueueChanges = enqueueChanges,
                )
            }
        }
    }

    /** Rebuilds required built-in inventory branches after a local PACK restore.
     * This runs inside the restore transaction and never contacts the sync service.
     */
    internal fun normalizeAfterPackRestore(db: SQLiteDatabase) {
        normalizeComponentCategoryTree(db, enqueueChanges = false)
        normalizeWarehouseTree(db, enqueueChanges = false)
    }

    private fun normalizeWarehouseTree(db: SQLiteDatabase, enqueueChanges: Boolean) {
        val now = utcNow()
        val filamentColumns = db.rawQuery("PRAGMA table_info(filament_inventory)", null).use { cursor ->
            buildSet { while (cursor.moveToNext()) add(cursor.getString(cursor.getColumnIndexOrThrow("name"))) }
        }
        if ("group_id" !in filamentColumns) db.execSQL("ALTER TABLE filament_inventory ADD COLUMN group_id TEXT")
        if ("color_stops_json" !in filamentColumns) db.execSQL("ALTER TABLE filament_inventory ADD COLUMN color_stops_json TEXT")
        if ("min_stock_g" !in filamentColumns) db.execSQL("ALTER TABLE filament_inventory ADD COLUMN min_stock_g TEXT NOT NULL DEFAULT '0'")
        val miscColumns = db.rawQuery("PRAGMA table_info(misc_inventory)", null).use { cursor ->
            buildSet { while (cursor.moveToNext()) add(cursor.getString(cursor.getColumnIndexOrThrow("name"))) }
        }
        if ("image_url" !in miscColumns) db.execSQL("ALTER TABLE misc_inventory ADD COLUMN image_url TEXT")
        // misc_inventory existed before v16. Always inspect its real schema here:
        // a v15 -> v16 upgrade does not enter the older (<13) migration branch.
        if ("min_stock" !in miscColumns) {
            db.execSQL("ALTER TABLE misc_inventory ADD COLUMN min_stock INTEGER NOT NULL DEFAULT 0 CHECK(min_stock >= 0)")
        }

        db.execSQL("UPDATE inventory_groups SET name='元件仓库',parent_id=NULL,source='builtin',source_key='component-library-root',updated_at=?,deleted=0 WHERE id='lcsc-component-library'", arrayOf(now))
        db.execSQL("INSERT OR IGNORE INTO inventory_groups(id,inventory_type,parent_id,name,source,source_key,sort_order,updated_at,deleted) VALUES('filament-warehouse-root','misc',NULL,'耗材仓库','builtin','filament-warehouse-root',-900,?,0)", arrayOf(now))
        db.execSQL("INSERT OR IGNORE INTO inventory_groups(id,inventory_type,parent_id,name,source,source_key,sort_order,updated_at,deleted) VALUES('misc-warehouse-root','misc',NULL,'零件仓库','builtin','misc-warehouse-root',-800,?,0)", arrayOf(now))
        db.execSQL("UPDATE inventory_groups SET name='耗材仓库',parent_id=NULL,source='builtin',source_key='filament-warehouse-root',updated_at=?,deleted=0 WHERE id='filament-warehouse-root'", arrayOf(now))
        db.execSQL("UPDATE inventory_groups SET name='零件仓库',parent_id=NULL,source='builtin',source_key='misc-warehouse-root',updated_at=?,deleted=0 WHERE id='misc-warehouse-root'", arrayOf(now))
        seedFilamentPresetTree(db, now, enqueueChanges)

        // Legacy miscellaneous roots and default branches are retired. Inventory
        // records that pointed to them are retained with a NULL group until the user
        // assigns a real second-level category from the current warehouse tree.
        db.execSQL(
            "UPDATE misc_inventory SET group_id=NULL,updated_at=? WHERE group_id IN (" +
                "SELECT id FROM inventory_groups WHERE id='misc-default-category' OR id='misc-default-kind' " +
                "OR source_key='misc-default-category' OR source_key='misc-default-kind' " +
                "OR name IN ('未分类','默认分类'))",
            arrayOf(now),
        )
        val legacyDefaultIds = mutableListOf<String>()
        db.rawQuery(
            "SELECT id FROM inventory_groups WHERE inventory_type='misc' AND deleted=0 " +
                "AND (id LIKE 'misc-default-%' OR source_key LIKE 'misc-default-%' OR name IN ('未分类','默认分类'))",
            null,
        ).use { cursor -> while (cursor.moveToNext()) legacyDefaultIds += cursor.getString(0) }
        legacyDefaultIds.forEach { id ->
            db.execSQL("UPDATE inventory_groups SET deleted=1,updated_at=? WHERE id=?", arrayOf(now, id))
            if (enqueueChanges) enqueueEntity(db, "inventory_group", id, now)
        }
        db.execSQL(
            "UPDATE inventory_groups SET parent_id='misc-warehouse-root',updated_at=? " +
                "WHERE inventory_type='misc' AND parent_id IS NULL " +
                "AND id NOT IN ('filament-warehouse-root','misc-warehouse-root') AND deleted=0",
            arrayOf(now),
        )

        data class FilamentGroupSeed(val id: String, val brand: String, val material: String, val groupId: String?)
        val filamentRows = mutableListOf<FilamentGroupSeed>()
        db.rawQuery("SELECT id,brand,material,group_id FROM filament_inventory WHERE deleted=0", null).use { cursor ->
            while (cursor.moveToNext()) filamentRows += FilamentGroupSeed(
                cursor.getString(0), cursor.getString(1)?.trim().orEmpty(), cursor.getString(2)?.trim().orEmpty(),
                if (cursor.isNull(3)) null else cursor.getString(3),
            )
        }
        filamentRows.forEach { row ->
            if (row.brand.isBlank() || row.material.isBlank()) {
                if (row.groupId != null) db.execSQL("UPDATE filament_inventory SET group_id=NULL WHERE id=?", arrayOf(row.id))
                return@forEach
            }
            val brandId = ensureFilamentBrandGroup(
                db, row.brand, now, source = "custom", sortOrder = 10_000, enqueueChanges = enqueueChanges,
            )
            val materialId = ensureFilamentMaterialGroup(
                db, brandId, row.brand, row.material, now, source = "custom", sortOrder = 10_000,
                enqueueChanges = enqueueChanges,
            )
            if (row.groupId != materialId) {
                db.execSQL("UPDATE filament_inventory SET group_id=?,updated_at=? WHERE id=?", arrayOf(materialId,now,row.id))
                if (enqueueChanges) enqueueEntity(db, "filament", row.id, now)
            }
            if (enqueueChanges) { enqueueEntity(db, "inventory_group", brandId, now); enqueueEntity(db, "inventory_group", materialId, now) }
        }

        // Flatten any pre-tree parts hierarchy to root -> first level -> second level.
        val parentById = linkedMapOf<String, String?>()
        db.rawQuery("SELECT id,parent_id FROM inventory_groups WHERE inventory_type='misc' AND deleted=0", null).use { cursor ->
            while (cursor.moveToNext()) parentById[cursor.getString(0)] = if (cursor.isNull(1)) null else cursor.getString(1)
        }
        fun pathToRoot(id: String): List<String>? {
            val path = mutableListOf<String>()
            val seen = mutableSetOf<String>()
            var current: String? = id
            while (current != null && seen.add(current)) {
                path += current
                if (current == WarehouseTreeRepository.PARTS_ROOT_ID) return path
                current = parentById[current]
            }
            return null
        }
        val partGroupIds = parentById.keys.filter { pathToRoot(it) != null }
        partGroupIds.forEach { id ->
            val path = pathToRoot(id) ?: return@forEach
            if (path.size > 3) {
                val firstLevelId = path[path.lastIndex - 1]
                db.execSQL("UPDATE inventory_groups SET parent_id=?,updated_at=? WHERE id=?", arrayOf(firstLevelId, now, id))
                parentById[id] = firstLevelId
            }
        }
        val validPartLeafIds = mutableSetOf<String>()
        parentById.keys.forEach { id ->
            val path = pathToRoot(id) ?: return@forEach
            if (path.size == 3) validPartLeafIds += id
        }
        val partRows = mutableListOf<Pair<String, String?>>()
        db.rawQuery("SELECT id,group_id FROM misc_inventory WHERE deleted=0", null).use { cursor ->
            while (cursor.moveToNext()) partRows += cursor.getString(0) to if (cursor.isNull(1)) null else cursor.getString(1)
        }
        partRows.forEach { (itemId, groupId) ->
            if (groupId != null && groupId !in validPartLeafIds) {
                db.execSQL("UPDATE misc_inventory SET group_id=NULL,updated_at=? WHERE id=?", arrayOf(now,itemId))
                if (enqueueChanges) enqueueEntity(db, "misc_item", itemId, now)
            }
        }

        if (enqueueChanges) {
            enqueueEntity(db, "inventory_group", WarehouseTreeRepository.FILAMENT_ROOT_ID, now)
            enqueueEntity(db, "inventory_group", WarehouseTreeRepository.PARTS_ROOT_ID, now)
        }
        InventoryClassificationService.classifyUnassigned(db)
        normalizeComponentPackageLocations(db, now, enqueueChanges)
    }

    internal fun normalizeComponentPackageLocations(db: SQLiteDatabase, now: String, enqueueChanges: Boolean) {
        val packages = mutableSetOf<String>()
        db.rawQuery(
            "SELECT package.id,kind.name || ' / ' || package.name " +
                "FROM inventory_groups package JOIN inventory_groups kind ON kind.id=package.parent_id AND kind.deleted=0 " +
                "WHERE package.inventory_type='component' AND package.deleted=0 " +
                "AND kind.inventory_type='component' AND kind.parent_id='lcsc-component-library'",
            null,
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getString(0)
                packages += id
                db.execSQL("INSERT OR REPLACE INTO storage_locations(id,name,updated_at,deleted) VALUES(?,?,?,0)", arrayOf(id,cursor.getString(1),now))
            }
        }
        val invalidAssignments = mutableListOf<String>()
        db.rawQuery(
            "SELECT a.component_id FROM component_group_assignments a " +
                "LEFT JOIN inventory_groups package ON package.id=a.group_id AND package.deleted=0 AND package.inventory_type='component' " +
                "LEFT JOIN inventory_groups kind ON kind.id=package.parent_id AND kind.deleted=0 AND kind.inventory_type='component' " +
                "WHERE a.deleted=0 AND (package.id IS NULL OR kind.id IS NULL OR COALESCE(kind.parent_id,'')<>'lcsc-component-library')",
            null,
        ).use { cursor -> while (cursor.moveToNext()) invalidAssignments += cursor.getString(0) }
        invalidAssignments.distinct().forEach { componentId ->
            db.execSQL(
                "UPDATE component_group_assignments SET deleted=1,updated_at=? WHERE component_id=? AND deleted=0",
                arrayOf(now, componentId),
            )
            if (enqueueChanges) enqueueEntity(db, "component_group_assignment", componentId, now)
        }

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
        val assignedComponentIds = components.mapTo(mutableSetOf()) { it.first }
        components.forEach { (componentId, packageId, packageName) ->
            packages += packageId
            db.execSQL(
                "INSERT OR REPLACE INTO storage_locations(id,name,updated_at,deleted) VALUES(?,?,?,0)",
                arrayOf(packageId, packageName, now),
            )
            val componentQuantity = db.rawQuery(
                "SELECT quantity FROM components WHERE id=?",
                arrayOf(componentId),
            ).use { cursor -> check(cursor.moveToFirst()); cursor.getInt(0) }
            // The new model has one package leaf per component. Consolidate any old
            // physical-bin allocations onto that leaf while preserving the component
            // record's authoritative stock count, including components with no legacy
            // allocation rows at all.
            db.delete("component_allocations", "component_id=?", arrayOf(componentId))
            db.insertOrThrow("component_allocations", null, android.content.ContentValues().apply {
                put("component_id", componentId)
                put("location_id", packageId)
                put("quantity", componentQuantity)
            })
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
                    "AND ((location_id IS NOT NULL AND location_id IS NOT ?) OR " +
                    "(destination_location_id IS NOT NULL AND destination_location_id IS NOT ?))",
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
        // Unclassified records retain their stock count but have no allocations or
        // movement locations attached to an old physical/default shelf.
        if (assignedComponentIds.isNotEmpty()) {
            val assignedPlaceholders = assignedComponentIds.joinToString(",") { "?" }
            db.execSQL(
                "DELETE FROM component_allocations WHERE component_id NOT IN ($assignedPlaceholders)",
                assignedComponentIds.toTypedArray(),
            )
            db.execSQL(
                "UPDATE stock_movements SET location_id=NULL,destination_location_id=NULL,updated_at=? " +
                    "WHERE component_id NOT IN ($assignedPlaceholders) AND (location_id IS NOT NULL OR destination_location_id IS NOT NULL)",
                arrayOf(now, *assignedComponentIds.toTypedArray()),
            )
        } else {
            db.execSQL("DELETE FROM component_allocations")
            db.execSQL("UPDATE stock_movements SET location_id=NULL,destination_location_id=NULL,updated_at=? WHERE location_id IS NOT NULL OR destination_location_id IS NOT NULL", arrayOf(now))
        }
        // Clear legacy physical shelf names. Only current component package leaves
        // remain selectable; unclassified components keep their quantity but no stale location.
        db.execSQL(
            "UPDATE components SET location='',updated_at=? WHERE deleted=0 AND id NOT IN " +
                "(SELECT component_id FROM component_group_assignments a JOIN inventory_groups p ON p.id=a.group_id " +
                "JOIN inventory_groups t ON t.id=p.parent_id WHERE a.deleted=0 AND p.deleted=0 AND t.deleted=0 " +
                "AND p.inventory_type='component' AND t.parent_id='lcsc-component-library')",
            arrayOf(now),
        )
        if (packages.isNotEmpty()) {
            val packagePlaceholders = packages.joinToString(",") { "?" }
            db.execSQL("DELETE FROM component_allocations WHERE location_id NOT IN ($packagePlaceholders)", packages.sorted().toTypedArray())
            db.execSQL("UPDATE stock_movements SET location_id=NULL WHERE location_id IS NOT NULL AND location_id NOT IN ($packagePlaceholders)", packages.sorted().toTypedArray())
            db.execSQL("UPDATE stock_movements SET destination_location_id=NULL WHERE destination_location_id IS NOT NULL AND destination_location_id NOT IN ($packagePlaceholders)", packages.sorted().toTypedArray())
        } else {
            db.execSQL("DELETE FROM component_allocations")
            db.execSQL("UPDATE stock_movements SET location_id=NULL,destination_location_id=NULL WHERE location_id IS NOT NULL OR destination_location_id IS NOT NULL")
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
        val retiredGroupIds = mutableSetOf<String>()
        chains.values.forEach { chain ->
            if (chain.size <= 2) return@forEach
            // Every node below the first-level type belonged to the old deep
            // warehouse layout. Retire the complete branch. Real package leaves
            // are reconstructed from components.package_name after this pass.
            chain.drop(1).forEach { legacyNode ->
                val legacyId = legacyNode.id
                if (!retiredGroupIds.add(legacyId)) return@forEach
                db.execSQL(
                    "UPDATE component_group_assignments SET deleted=1,updated_at=? WHERE group_id=? AND deleted=0",
                    arrayOf(now, legacyId),
                )
                db.execSQL(
                    "UPDATE inventory_group_rules SET deleted=1,updated_at=? WHERE group_id=? AND deleted=0",
                    arrayOf(now, legacyId),
                )
                db.execSQL("UPDATE inventory_groups SET deleted=1,updated_at=? WHERE id=? AND deleted=0", arrayOf(now, legacyId))
                if (enqueueChanges) enqueueEntity(db, "inventory_group", legacyId, now)
            }
        }
        chains.forEach { (groupId, chain) ->
            if (groupId in retiredGroupIds || chain.size > 2) return@forEach
            // New installations start with the root only. Existing user-defined
            // first-level kinds keep their labels and stable source keys.
            val desired = if (groupId == rootId) "builtin" else "custom"
            val sourceKey = when {
                groupId == rootId -> "component-library-root"
                else -> chain.last().sourceKey?.takeUnless { it.startsWith("lcsc:") }
                    ?: if (chain.size == 2) "package:${chain.last().name}" else null
            }
            db.execSQL("UPDATE inventory_groups SET source=?,source_key=?,updated_at=? WHERE id=? AND deleted=0", arrayOf(desired, sourceKey, now, groupId))
            if (enqueueChanges && (chain.first().source == "lcsc-baseline" || chain.last().sourceKey?.startsWith("lcsc:") == true)) {
                enqueueEntity(db, "inventory_group", groupId, now)
            }
        }
    }

    private fun retireDefaultComponentKinds(db: SQLiteDatabase, now: String, enqueueChanges: Boolean) {
        val defaultLabels = linkedMapOf(
            "resistor" to "电阻", "capacitor" to "电容", "inductor" to "电感",
            "diode" to "二极管", "transistor" to "晶体管", "ic" to "集成电路",
            "connector" to "连接器", "sensor" to "传感器", "switch" to "开关",
            "power" to "电源管理", "protection" to "保护器件", "other" to "其他元件",
        )
        val kindIds = mutableListOf<String>()
        db.rawQuery(
            "SELECT id,name,source_key FROM inventory_groups WHERE inventory_type='component' " +
                "AND parent_id=? AND deleted=0",
            arrayOf(WarehouseTreeRepository.COMPONENT_ROOT_ID),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getString(0)
                val name = cursor.getString(1)
                val sourceKey = if (cursor.isNull(2)) null else cursor.getString(2)
                val presetKey = sourceKey?.takeIf(defaultLabels::containsKey)
                    ?: id.removePrefix("lcsc-root-").takeIf(defaultLabels::containsKey)
                val presetLabel = presetKey?.let(defaultLabels::get)
                // Retire only untouched preset nodes. A user-renamed default node has
                // become a custom category and must survive the migration.
                if (presetLabel != null && name.equals(presetLabel, ignoreCase = true)) kindIds += id
            }
        }
        kindIds.forEach { kindId ->
            val leafIds = mutableListOf<String>()
            db.rawQuery(
                "SELECT id FROM inventory_groups WHERE inventory_type='component' AND parent_id=? AND deleted=0",
                arrayOf(kindId),
            ).use { cursor -> while (cursor.moveToNext()) leafIds += cursor.getString(0) }
            leafIds.forEach { leafId ->
                db.execSQL(
                    "UPDATE component_group_assignments SET deleted=1,updated_at=? WHERE group_id=? AND deleted=0",
                    arrayOf(now, leafId),
                )
                db.execSQL(
                    "UPDATE inventory_group_rules SET deleted=1,updated_at=? WHERE group_id=? AND deleted=0",
                    arrayOf(now, leafId),
                )
                db.execSQL("UPDATE inventory_groups SET deleted=1,updated_at=? WHERE id=?", arrayOf(now, leafId))
                if (enqueueChanges) enqueueEntity(db, "inventory_group", leafId, now)
            }
            db.execSQL(
                "UPDATE component_group_assignments SET deleted=1,updated_at=? WHERE group_id=? AND deleted=0",
                arrayOf(now, kindId),
            )
            db.execSQL(
                "UPDATE inventory_group_rules SET deleted=1,updated_at=? WHERE group_id=? AND deleted=0",
                arrayOf(now, kindId),
            )
            db.execSQL("UPDATE inventory_groups SET deleted=1,updated_at=? WHERE id=?", arrayOf(now, kindId))
            if (enqueueChanges) enqueueEntity(db, "inventory_group", kindId, now)
        }
    }

    private fun ensureComponentPackageLeavesFromRecords(
        db: SQLiteDatabase,
        now: String,
        enqueueChanges: Boolean,
    ) {
        val records = mutableListOf<Triple<String, String, String>>()
        db.rawQuery(
            "SELECT id,category,package_name FROM components WHERE deleted=0",
            null,
        ).use { cursor ->
            while (cursor.moveToNext()) records += Triple(
                cursor.getString(0), cursor.getString(1).orEmpty(), cursor.getString(2).orEmpty().trim(),
            )
        }
        records.forEach { (_, category, packageName) ->
            if (category.isBlank() || packageName.isBlank()) return@forEach
            WarehouseTreeRepository.ensureComponentPackageLeaf(
                db = db,
                category = category,
                packageName = packageName,
                now = now,
                enqueueChanges = enqueueChanges,
            )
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
                // SHM is a transient WAL index rebuilt on open; copying its locked pages
                // fails on Windows and is unnecessary for recovery.
                listOf("", "-wal").forEach { suffix ->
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
        const val DATABASE_VERSION = 18
    }
}
