package com.componentvault.android.data

import android.database.sqlite.SQLiteDatabase
import com.componentvault.android.model.StorageLocationRecord
import java.util.Locale

/** Shared warehouse-tree IDs and lookup rules used by every Android inventory workflow. */
internal object WarehouseTreeRepository {
    const val COMPONENT_ROOT_ID = "lcsc-component-library"
    const val FILAMENT_ROOT_ID = "filament-warehouse-root"
    /** Kept as a stable sync/database ID. Its visible name is now 零件仓库. */
    const val PARTS_ROOT_ID = "misc-warehouse-root"
    const val MISC_ROOT_ID = PARTS_ROOT_ID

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

    /** Returns only a configured second-level node. No category is ever created implicitly. */
    fun isSelectableLeaf(db: SQLiteDatabase, rootId: String, groupId: String): Boolean =
        db.rawQuery(
            "SELECT 1 FROM inventory_groups leaf " +
                "JOIN inventory_groups first_level ON first_level.id=leaf.parent_id " +
                "WHERE leaf.id=? AND leaf.deleted=0 AND first_level.deleted=0 " +
                "AND first_level.parent_id=? AND leaf.inventory_type='misc' AND first_level.inventory_type='misc'",
            arrayOf(groupId, rootId),
        ).use { it.moveToFirst() }

    fun groupPath(db: SQLiteDatabase, groupId: String): GroupOption? = db.rawQuery(
        "SELECT leaf.id,first_level.id,first_level.name,leaf.name,root.name " +
            "FROM inventory_groups leaf " +
            "JOIN inventory_groups first_level ON first_level.id=leaf.parent_id AND first_level.deleted=0 " +
            "JOIN inventory_groups root ON root.id=first_level.parent_id AND root.deleted=0 " +
            "WHERE leaf.id=? AND leaf.deleted=0 AND leaf.inventory_type='misc' AND first_level.inventory_type='misc'",
        arrayOf(groupId),
    ).use { cursor ->
        if (!cursor.moveToFirst()) null else GroupOption(
            id = cursor.getString(0),
            parentId = cursor.getString(1),
            firstLevelName = cursor.getString(2),
            leafName = cursor.getString(3),
            path = "${cursor.getString(4)} / ${cursor.getString(2)} / ${cursor.getString(3)}",
        )
    }

    fun options(db: SQLiteDatabase, rootId: String): List<GroupOption> = db.rawQuery(
        "SELECT leaf.id,first_level.id,first_level.name,leaf.name,root.name " +
            "FROM inventory_groups leaf " +
            "JOIN inventory_groups first_level ON first_level.id=leaf.parent_id AND first_level.deleted=0 " +
            "JOIN inventory_groups root ON root.id=first_level.parent_id AND root.deleted=0 " +
            "WHERE root.id=? AND leaf.deleted=0 AND leaf.inventory_type='misc' " +
            "AND first_level.inventory_type='misc' ORDER BY first_level.sort_order,first_level.name COLLATE NOCASE,leaf.sort_order,leaf.name COLLATE NOCASE",
        arrayOf(rootId),
    ).use { cursor ->
        buildList {
            while (cursor.moveToNext()) add(
                GroupOption(
                    id = cursor.getString(0),
                    parentId = cursor.getString(1),
                    firstLevelName = cursor.getString(2),
                    leafName = cursor.getString(3),
                    path = "${cursor.getString(4)} / ${cursor.getString(2)} / ${cursor.getString(3)}",
                ),
            )
        }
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
            .filterNot { it.deleted }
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
            aliases.any(value::contains) || (key == "ic" && Regex("(^|[^a-z0-9])ic([^a-z0-9]|$)").containsMatchIn(value))
        }?.first
    }

    private fun normalize(value: String?): String = value.orEmpty()
        .trim()
        .lowercase(Locale.ROOT)
        .filterNot(Char::isWhitespace)
}
