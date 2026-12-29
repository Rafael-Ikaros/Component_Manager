package com.componentvault.android.data

import android.database.sqlite.SQLiteDatabase
import com.componentvault.android.model.StorageLocationRecord
import com.componentvault.android.model.StorageLocationKind
import android.content.ContentValues
import java.security.MessageDigest
import java.util.Locale

/** Shared warehouse-tree IDs and lookup rules used by every Android inventory workflow. */
internal object WarehouseTreeRepository {
    const val COMPONENT_ROOT_ID = "lcsc-component-library"
    const val FILAMENT_ROOT_ID = "filament-warehouse-root"
    /** Kept as a stable sync/database ID. Its visible name is now 零件仓库. */
    const val PARTS_ROOT_ID = "misc-warehouse-root"
    const val MISC_ROOT_ID = PARTS_ROOT_ID
    const val PARTS_LOCATION_KEY_PREFIX = "parts-location:"

    // Used with storage_locations aliased as l. Include retired groups to keep their locations out of manual storage.
    internal const val STORAGE_LOCATION_KIND_SQL = """
        COALESCE((
            SELECT CASE WHEN package.deleted = 0 AND kind.deleted = 0
                        THEN 'Package' ELSE 'NeedsReview' END
            FROM inventory_groups package
            JOIN inventory_groups kind ON kind.id = package.parent_id
            WHERE package.id = l.id AND package.inventory_type = 'component'
              AND kind.inventory_type = 'component' AND kind.parent_id = 'lcsc-component-library'
        ), CASE WHEN l.id LIKE 'component-package-%' OR l.id LIKE 'auto-package-%'
                THEN 'NeedsReview' ELSE 'Physical' END)
    """

    data class ComponentFilterSnapshot(
        val categories: List<String>,
        val categoryByComponentId: Map<String, String>,
        val packageLeafIds: Set<String>,
    ) {
        val hasTree: Boolean get() = categories.isNotEmpty()
    }

    data class GroupOption(
        val id: String,
        val parentId: String,
        val firstLevelName: String,
        val leafName: String,
        val path: String,
    )

    data class WarehouseLocation(val group: GroupOption, val fromMigration: Boolean, val hasStock: Boolean)

    /** Returns category parents and the parts root when it has direct locations. */
    fun parentOptions(db: SQLiteDatabase, rootId: String): List<Pair<String, String>> = db.rawQuery(
        "SELECT id,name,sort_order FROM inventory_groups WHERE inventory_type='misc' AND parent_id=? AND deleted=0 " +
            "AND COALESCE(source_key,'') NOT LIKE 'parts-location:%' " +
            "UNION ALL SELECT id,name,sort_order FROM inventory_groups root WHERE id=? AND deleted=0 AND EXISTS (" +
            "SELECT 1 FROM inventory_groups WHERE parent_id=root.id AND deleted=0 AND source_key LIKE 'parts-location:%') " +
            "ORDER BY sort_order,name COLLATE NOCASE,id",
        arrayOf(rootId, rootId),
    ).use { cursor ->
        buildList { while (cursor.moveToNext()) add(cursor.getString(0) to cursor.getString(1)) }
    }

    private const val GROUP_OPTIONS_SQL = """
        SELECT leaf.id, parent.id AS group_parent, parent.name AS parent_name, leaf.name AS leaf_name,
               COALESCE(root.id,parent.id) AS root_id, COALESCE(root.name,parent.name) AS root_name,
               parent.sort_order AS parent_order, leaf.sort_order AS leaf_order,
               (leaf.source_key LIKE 'parts-location:%' OR EXISTS (
                   SELECT 1 FROM typed_inventory_movements tm
                   WHERE tm.inventory_type='misc' AND tm.destination_group_id=leaf.id AND tm.deleted=0
                     AND tm.reason IN ('库存迁移助手','Inventory Migration Assistant')
                     AND tm.movement_type IN ('adjustment','inbound')
               )) AS from_migration
        FROM inventory_groups leaf
        JOIN inventory_groups parent ON parent.id=leaf.parent_id AND parent.deleted=0 AND parent.inventory_type='misc'
        LEFT JOIN inventory_groups root ON root.id=parent.parent_id AND root.deleted=0
        WHERE leaf.deleted=0 AND leaf.inventory_type='misc'
          AND (root.id IN ('misc-warehouse-root','filament-warehouse-root')
               OR (parent.id='misc-warehouse-root' AND leaf.source_key LIKE 'parts-location:%'))
    """

    fun isSelectableLeaf(db: SQLiteDatabase, rootId: String, groupId: String): Boolean =
        db.rawQuery("SELECT 1 FROM ($GROUP_OPTIONS_SQL) WHERE id=? AND root_id=?", arrayOf(groupId, rootId))
            .use { it.moveToFirst() }

    fun groupPath(db: SQLiteDatabase, groupId: String): GroupOption? =
        readLocations(db, "id=?", groupId).firstOrNull()?.group

    fun options(db: SQLiteDatabase, rootId: String): List<GroupOption> =
        readLocations(db, "root_id=?", rootId).map { it.group }

    fun locations(db: SQLiteDatabase, rootId: String): List<WarehouseLocation> =
        readLocations(
            db, "root_id=?", rootId,
            includeOrigin = rootId == PARTS_ROOT_ID,
            includeFilamentStock = rootId == FILAMENT_ROOT_ID,
        )

    fun renameTypedLocation(db: SQLiteDatabase, rootId: String, id: String, name: String) {
        val label = name.trim()
        require(label.isNotBlank() && label.length <= 200) { "分类名称不能为空。" }
        val now = utcNow()
        db.execSQL("UPDATE inventory_groups SET name=?,updated_at=? WHERE id=?", arrayOf(label, now, id))
        if (rootId == FILAMENT_ROOT_ID) updateFilamentMaterial(db, id, label, now)
        enqueueEntity(db, "inventory_group", id, now)
    }

    fun updateFilamentMaterial(db: SQLiteDatabase, id: String, name: String, now: String) {
        val itemIds = db.rawQuery(
            "SELECT id FROM filament_inventory WHERE deleted=0 AND group_id=?",
            arrayOf(id),
        ).use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }
        }
        db.execSQL(
            "UPDATE filament_inventory SET material=?,updated_at=? WHERE deleted=0 AND group_id=?",
            arrayOf(name, now, id),
        )
        itemIds.forEach { enqueueEntity(db, "filament", it, now) }
    }

    fun deleteUnusedGroup(db: SQLiteDatabase, id: String): Boolean {
        val now = utcNow()
        val deleted = db.update("inventory_groups", ContentValues().apply {
            put("deleted", 1)
            put("updated_at", now)
        }, """id=? AND deleted=0
            AND NOT EXISTS (SELECT 1 FROM inventory_groups WHERE parent_id=? AND deleted=0)
            AND NOT EXISTS (SELECT 1 FROM component_group_assignments WHERE group_id=? AND deleted=0)
            AND NOT EXISTS (SELECT 1 FROM filament_inventory WHERE group_id=? AND deleted=0)
            AND NOT EXISTS (SELECT 1 FROM misc_inventory WHERE group_id=? AND deleted=0)""",
            Array(5) { id },
        ) == 1
        if (deleted) enqueueEntity(db, "inventory_group", id, now)
        return deleted
    }

    private fun readLocations(
        db: SQLiteDatabase,
        predicate: String,
        value: String,
        includeOrigin: Boolean = false,
        includeFilamentStock: Boolean = false,
    ): List<WarehouseLocation> {
        val hasStock = if (includeFilamentStock) {
            """EXISTS (SELECT 1 FROM filament_inventory f
                WHERE f.group_id=g.id AND f.deleted=0 AND CAST(f.remaining_weight_g AS REAL)>0)"""
        } else "1"
        return db.rawQuery(
            "SELECT g.id,g.group_parent,g.parent_name,g.leaf_name,g.root_id,g.root_name," +
                (if (includeOrigin) "g.from_migration" else "0") + ",$hasStock FROM ($GROUP_OPTIONS_SQL) g " +
                "WHERE $predicate ORDER BY g.parent_order,g.parent_name COLLATE NOCASE,g.leaf_order,g.leaf_name COLLATE NOCASE,g.id",
            arrayOf(value),
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val parentId = cursor.getString(1)
                    val parent = cursor.getString(2)
                    val leaf = cursor.getString(3)
                    val root = cursor.getString(5)
                    val path = if (parentId == cursor.getString(4)) "$root / $leaf" else "$root / $parent / $leaf"
                    add(WarehouseLocation(
                        GroupOption(cursor.getString(0), parentId, parent, leaf, path),
                        fromMigration = cursor.getInt(6) != 0,
                        hasStock = cursor.getInt(7) != 0,
                    ))
                }
            }
        }
    }

    fun createMigratedPartsLocation(
        db: SQLiteDatabase,
        shelfId: String,
        name: String,
        beforeInsert: (String) -> Unit = {},
    ): String {
        val key = PARTS_LOCATION_KEY_PREFIX + shelfId
        val existing = db.rawQuery(
            "SELECT id FROM inventory_groups WHERE parent_id=? AND source_key=? AND deleted=0 ORDER BY sort_order,id LIMIT 1",
            arrayOf(PARTS_ROOT_ID, key),
        ).use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        return existing ?: insertMiscGroup(db, PARTS_ROOT_ID, name, key, beforeInsert)
    }

    /** Reads the component kind/package tree used by inventory filters. */
    fun componentFilterSnapshot(db: SQLiteDatabase): ComponentFilterSnapshot {
        val categories = db.rawQuery(
            "SELECT name FROM inventory_groups WHERE inventory_type='component' AND parent_id=? AND deleted=0 ORDER BY sort_order,name COLLATE NOCASE",
            arrayOf(COMPONENT_ROOT_ID),
        ).use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.getString(0)) } }
        val categoryByComponent = linkedMapOf<String, String>()
        db.rawQuery(
            "SELECT a.component_id,kind.name FROM component_group_assignments a " +
                "JOIN inventory_groups package ON package.id=a.group_id AND package.deleted=0 AND package.inventory_type='component' " +
                "JOIN inventory_groups kind ON kind.id=package.parent_id AND kind.deleted=0 AND kind.inventory_type='component' " +
                "WHERE a.deleted=0 AND kind.parent_id=?",
            arrayOf(COMPONENT_ROOT_ID),
        ).use { cursor -> while (cursor.moveToNext()) categoryByComponent[cursor.getString(0)] = cursor.getString(1) }
        val packageIds = db.rawQuery(
            "SELECT package.id FROM inventory_groups package " +
                "JOIN inventory_groups kind ON kind.id=package.parent_id AND kind.deleted=0 " +
                "WHERE package.inventory_type='component' AND package.deleted=0 " +
                "AND kind.inventory_type='component' AND kind.parent_id=? ORDER BY kind.sort_order,package.sort_order",
            arrayOf(COMPONENT_ROOT_ID),
        ).use { cursor -> buildSet { while (cursor.moveToNext()) add(cursor.getString(0)) } }
        return ComponentFilterSnapshot(categories, categoryByComponent, packageIds)
    }

    /**
     * Ensures that a scanned component category and package have a current second-level
     * package leaf. This is intentionally called from the same transaction as the stock
     * write, so first-time scans do not get stranded waiting for manual warehouse setup.
     */
    fun ensureComponentPackageLeaf(
        db: SQLiteDatabase,
        category: String,
        packageName: String,
        now: String = utcNow(),
        enqueueChanges: Boolean = true,
    ): String {
        val categoryName = category.trim()
        val packageLabel = packageName.trim()
        require(categoryName.isNotBlank()) { "扫码资料缺少元件种类，无法建立仓库分类。" }
        require(packageLabel.isNotBlank()) { "扫码资料缺少封装，无法建立封装库位。" }

        db.insertWithOnConflict("inventory_groups", null, ContentValues().apply {
            put("id", COMPONENT_ROOT_ID)
            put("inventory_type", "component")
            putNull("parent_id")
            put("name", "元件仓库")
            put("source", "builtin")
            put("source_key", "component-library-root")
            put("sort_order", -1000)
            put("updated_at", now)
            put("deleted", 0)
        }, SQLiteDatabase.CONFLICT_IGNORE)

        val kindKey = componentTypeKey(categoryName)
        // SQLiteDatabase.rawQuery does not accept null bind arguments. Standard
        // categories can be resolved by their stable source key; custom categories
        // are matched by their exact visible name and intentionally have no type key.
        val existingKind = if (kindKey == null) {
            db.rawQuery(
                "SELECT id FROM inventory_groups WHERE inventory_type='component' AND parent_id=? AND deleted=0 " +
                    "AND name=? COLLATE NOCASE ORDER BY sort_order,id LIMIT 1",
                arrayOf(COMPONENT_ROOT_ID, categoryName),
            ).use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        } else {
            db.rawQuery(
                "SELECT id FROM inventory_groups WHERE inventory_type='component' AND parent_id=? AND deleted=0 " +
                    "AND (source_key=? OR name=? COLLATE NOCASE) ORDER BY sort_order,id LIMIT 1",
                arrayOf(COMPONENT_ROOT_ID, kindKey, categoryName),
            ).use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        }
        val kindId = existingKind ?: run {
            val id = if (kindKey != null) "lcsc-root-$kindKey" else stableId("component-kind-", categoryName)
            db.insertWithOnConflict("inventory_groups", null, ContentValues().apply {
                put("id", id)
                put("inventory_type", "component")
                put("parent_id", COMPONENT_ROOT_ID)
                put("name", categoryName)
                put("source", "custom")
                put("source_key", kindKey ?: "custom-kind:${stableId("", categoryName)}")
                put("sort_order", nextSortOrder(db, COMPONENT_ROOT_ID))
                put("updated_at", now)
                put("deleted", 0)
            }, SQLiteDatabase.CONFLICT_IGNORE)
            db.execSQL(
                "UPDATE inventory_groups SET parent_id=?,name=?,source='custom',source_key=?,updated_at=?,deleted=0 " +
                    "WHERE id=? AND inventory_type='component'",
                arrayOf(COMPONENT_ROOT_ID, categoryName, kindKey ?: "custom-kind:${stableId("", categoryName)}", now, id),
            )
            id
        }

        val existingLeaf = db.rawQuery(
            "SELECT id FROM inventory_groups WHERE inventory_type='component' AND parent_id=? AND deleted=0 " +
                "AND name=? COLLATE NOCASE ORDER BY sort_order,id LIMIT 1",
            arrayOf(kindId, packageLabel),
        ).use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        val leafId = existingLeaf ?: stableId("component-package-", "$kindId\u0000$packageLabel")
        if (existingLeaf == null) {
            db.insertWithOnConflict("inventory_groups", null, ContentValues().apply {
                put("id", leafId)
                put("inventory_type", "component")
                put("parent_id", kindId)
                put("name", packageLabel)
                put("source", "custom")
                put("source_key", "package:$packageLabel")
                put("sort_order", nextSortOrder(db, kindId))
                put("updated_at", now)
                put("deleted", 0)
            }, SQLiteDatabase.CONFLICT_IGNORE)
            db.execSQL(
                "UPDATE inventory_groups SET parent_id=?,name=?,updated_at=?,deleted=0 WHERE id=? AND inventory_type='component'",
                arrayOf(kindId, packageLabel, now, leafId),
            )
        }
        db.insertWithOnConflict("storage_locations", null, ContentValues().apply {
            put("id", leafId)
            put("name", "$categoryName / $packageLabel")
            put("updated_at", now)
            put("deleted", 0)
        }, SQLiteDatabase.CONFLICT_IGNORE)
        db.execSQL(
            "UPDATE storage_locations SET name=?,updated_at=?,deleted=0 WHERE id=? AND deleted=1",
            arrayOf("$categoryName / $packageLabel", now, leafId),
        )
        if (enqueueChanges) {
            enqueueEntity(db, "inventory_group", kindId, now)
            enqueueEntity(db, "inventory_group", leafId, now)
        }
        return leafId
    }

    /** Creates or reuses a child of one of the two-level miscellaneous inventory roots. */
    fun createMiscGroup(db: SQLiteDatabase, rootId: String, parentId: String, name: String): String {
        val label = name.trim()
        require(label.isNotBlank()) { "分类名称不能为空。" }
        val parentParentId = db.rawQuery(
            "SELECT parent_id,inventory_type,deleted,source_key FROM inventory_groups WHERE id=?",
            arrayOf(parentId),
        ).use { cursor ->
            check(cursor.moveToFirst() && cursor.getInt(2) == 0 && cursor.getString(1) == "misc") { "所选上级分类已失效。" }
            require(cursor.getString(3)?.startsWith(PARTS_LOCATION_KEY_PREFIX) != true)
            if (cursor.isNull(0)) null else cursor.getString(0)
        }
        require(parentId == rootId || parentParentId == rootId) { "仓库树最多支持一级分类和二级分类。" }
        val existing = db.rawQuery(
            "SELECT id FROM inventory_groups WHERE inventory_type='misc' AND parent_id=? AND deleted=0 " +
                "AND COALESCE(source_key,'') NOT LIKE 'parts-location:%' AND name=? COLLATE NOCASE LIMIT 1",
            arrayOf(parentId, label),
        ).use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        return existing ?: insertMiscGroup(db, parentId, label)
    }

    private fun insertMiscGroup(
        db: SQLiteDatabase,
        parentId: String,
        label: String,
        sourceKey: String? = null,
        beforeInsert: (String) -> Unit = {},
    ): String {
        val id = "warehouse-${randomId()}"
        beforeInsert(id)
        val now = utcNow()
        db.insertOrThrow("inventory_groups", null, ContentValues().apply {
            put("id", id)
            put("inventory_type", "misc")
            put("parent_id", parentId)
            put("name", label)
            put("source", "custom")
            put("source_key", sourceKey)
            put("sort_order", nextSortOrder(db, parentId))
            put("updated_at", now)
            put("deleted", 0)
        })
        enqueueEntity(db, "inventory_group", id, now)
        return id
    }

    private fun nextSortOrder(db: SQLiteDatabase, parentId: String): Int = db.rawQuery(
        "SELECT COALESCE(MAX(sort_order),-1)+1 FROM inventory_groups WHERE parent_id=? AND deleted=0",
        arrayOf(parentId),
    ).use { cursor -> cursor.moveToFirst(); cursor.getInt(0) }

    private fun stableId(prefix: String, value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        return prefix + digest.take(12).joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    /** Matches a component kind and package to an existing second-level warehouse leaf. */
    fun resolveComponentLocation(
        category: String?,
        packageName: String?,
        locations: List<StorageLocationRecord>,
    ): String? {
        val categoryText = normalize(category)
        val packageText = normalize(packageName)
        if (categoryText.isBlank() || packageText.isBlank()) return null
        val categoryKey = componentTypeKey(categoryText)
        return locations.asSequence()
            .filter { !it.deleted && (it.kind == null || it.kind == StorageLocationKind.Package) }
            .mapNotNull { location ->
                val parts = location.name.split('/', limit = 2)
                if (parts.size != 2) return@mapNotNull null
                val kind = normalize(parts[0])
                val packageName = normalize(parts[1])
                if (packageName != packageText) return@mapNotNull null
                val kindKey = componentTypeKey(kind)
                val matches = if (categoryKey != null && kindKey != null) {
                    categoryKey == kindKey
                } else {
                    // User-created component kinds match by exact label only.
                    kind == categoryText
                }
                if (matches) location.id to kind else null
            }
            .firstOrNull()?.first
    }

    fun missingComponentLocationReason(category: String?, packageName: String?): String {
        val categoryLabel = category?.trim().takeUnless { it.isNullOrBlank() } ?: "未识别分类"
        val packageLabel = packageName?.trim().takeUnless { it.isNullOrBlank() } ?: "未识别封装"
        return "仓库树中没有匹配的“$categoryLabel / $packageLabel”二级库位。请先到设置的仓库树中创建对应元件种类和封装，再重新处理扫码记录。"
    }

    private fun componentTypeKey(value: String): String? {
        val normalized = value.trim().lowercase(Locale.ROOT).filterNot(Char::isWhitespace)
        val types = listOf(
            "resistor" to listOf("电阻", "resistor"),
            "capacitor" to listOf("电容", "capacitor"),
            "inductor" to listOf("电感", "inductor"),
            "diode" to listOf("二极管", "diode"),
            "transistor" to listOf("晶体管", "transistor", "mosfet", "三极管"),
            "ic" to listOf("集成电路", "芯片", "integratedcircuit"),
            "connector" to listOf("连接器", "connector", "插座", "端子", "排针", "排母"),
            "sensor" to listOf("传感器", "sensor"),
            "switch" to listOf("开关", "switch"),
            "power" to listOf("电源管理", "稳压", "powermanagement"),
            "protection" to listOf("保护器件", "保护", "保险丝", "protection"),
            "other" to listOf("其他元件", "其他", "other", "miscellaneous"),
        )
        return types.firstOrNull { (key, aliases) ->
            aliases.any { alias ->
                normalized.contains(alias.lowercase(Locale.ROOT).filterNot(Char::isWhitespace))
            } || (key == "ic" && Regex("(^|[^a-z0-9])ic([^a-z0-9]|$)").containsMatchIn(normalized))
        }?.first
    }

    private fun normalize(value: String?): String = value.orEmpty()
        .trim()
        .lowercase(Locale.ROOT)
        .filterNot(Char::isWhitespace)
}
