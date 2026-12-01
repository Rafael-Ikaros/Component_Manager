package com.componentvault.android.data

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Locale

/** Local classifier for offline and manual component inventory workflows. */
internal object InventoryClassificationService {
    fun classifyUnassigned(db: SQLiteDatabase, componentIds: Collection<String>? = null): Int {
        val packageLeaves = mutableMapOf<String, String>()
        db.rawQuery(
            "SELECT package.id,package.parent_id FROM inventory_groups package " +
                "JOIN inventory_groups kind ON kind.id=package.parent_id AND kind.deleted=0 " +
                "WHERE package.inventory_type='component' AND package.deleted=0 " +
                "AND kind.inventory_type='component' AND kind.parent_id='lcsc-component-library'",
            null,
        ).use { cursor -> while (cursor.moveToNext()) packageLeaves[cursor.getString(0)] = cursor.getString(1) }

        val requested = componentIds?.filter(String::isNotBlank)?.toSet()
        if (componentIds != null && requested.isNullOrEmpty()) return 0
        val rows = mutableListOf<ComponentRow>()
        val sql = buildString {
            append("SELECT c.id,c.sku,c.name,c.category,c.package_name,c.location,a.group_id FROM components c ")
            append("LEFT JOIN component_group_assignments a ON a.component_id=c.id AND a.deleted=0 ")
            append("WHERE c.deleted=0 AND (a.component_id IS NULL OR NOT EXISTS (")
            append("SELECT 1 FROM inventory_groups package JOIN inventory_groups kind ON kind.id=package.parent_id ")
            append("WHERE package.id=a.group_id AND package.deleted=0 AND kind.deleted=0 AND kind.parent_id='lcsc-component-library'))")
            if (requested != null) append(" AND c.id IN (${requested.joinToString(",") { "?" }})")
        }
        db.rawQuery(sql, requested?.toTypedArray()).use { cursor ->
            while (cursor.moveToNext()) {
                rows += ComponentRow(
                    id = cursor.getString(0), sku = cursor.getString(1).orEmpty(),
                    name = cursor.getString(2).orEmpty(), category = cursor.getString(3).orEmpty(),
                    packageName = cursor.getString(4).orEmpty(), locationId = cursor.getString(5).orEmpty(),
                    assignedGroupId = cursor.getString(6),
                )
            }
        }

        val rules = mutableListOf<RuleRow>()
        db.rawQuery(
            "SELECT r.group_id,r.matcher_json FROM inventory_group_rules r JOIN inventory_groups g ON g.id=r.group_id " +
                "WHERE r.enabled=1 AND r.deleted=0 AND g.inventory_type='component' AND g.deleted=0 ORDER BY r.priority,r.id",
            null,
        ).use { cursor -> while (cursor.moveToNext()) rules += RuleRow(cursor.getString(0), cursor.getString(1)) }

        var classified = 0
        rows.forEach { component ->
            val ruleGroup = rules.firstOrNull { matches(JSONObject(it.matcherJson), component) }?.groupId
            val categoryTypeId = resolveComponentTypeId(db, component.category)
            val locationGroup = component.locationId.takeIf { it in packageLeaves }
            val previousGroup = component.assignedGroupId
            val previousParent = previousGroup?.let { groupId -> db.rawQuery(
                "SELECT parent_id FROM inventory_groups WHERE id=? AND inventory_type='component' AND deleted=0",
                arrayOf(groupId),
            ).use { cursor -> if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getString(0) else null } }
            val selectedGroup = locationGroup
                ?: ruleGroup
                ?: (if (previousParent == "lcsc-component-library") previousGroup else null)
                ?: categoryTypeId
                ?: return@forEach
            val selectedParent = db.rawQuery(
                "SELECT parent_id FROM inventory_groups WHERE id=? AND inventory_type='component' AND deleted=0",
                arrayOf(selectedGroup),
            ).use { cursor -> if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getString(0) else null }
            val typeId = when {
                selectedGroup == "lcsc-component-library" -> null
                selectedParent == "lcsc-component-library" -> selectedGroup
                selectedParent != null -> null // A rule may already point directly at a package leaf.
                else -> categoryTypeId
            }
            // A component without a parsed package must remain unassigned. Creating an
            // "unspecified package" node would reintroduce the removed default location.
            if (typeId != null && component.packageName.isBlank()) return@forEach
            val finalGroup = if (typeId == null) selectedGroup else {
                val packageName = component.packageName.trim()
                db.rawQuery(
                    "SELECT id FROM inventory_groups WHERE inventory_type='component' AND parent_id=? AND deleted=0 AND name=? COLLATE NOCASE ORDER BY sort_order,id LIMIT 1",
                    arrayOf(typeId, packageName),
                ).use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else return@forEach }
            }
            val now = utcNow()
            db.insertWithOnConflict(
                "component_group_assignments", null,
                ContentValues().apply {
                    put("component_id", component.id); put("group_id", finalGroup)
                    put("classification_method", when {
                        ruleGroup != null -> "rule"
                        previousParent == "lcsc-component-library" -> "manual"
                        else -> "automatic"
                    })
                    put("confidence", if (ruleGroup != null || previousParent == "lcsc-component-library") 100 else 85)
                    put("updated_at", now); put("deleted", 0)
                }, SQLiteDatabase.CONFLICT_REPLACE,
            )
            enqueueEntity(db, "component_group_assignment", component.id, now)
            classified++
        }
        return classified
    }

    fun resolveComponentTypeId(db: SQLiteDatabase, category: String): String? {
        val key = categoryKey(category)
        if (key != null) {
            val byKey = db.rawQuery(
                "SELECT id FROM inventory_groups WHERE inventory_type='component' AND parent_id='lcsc-component-library' " +
                    "AND deleted=0 AND source_key=? ORDER BY sort_order,id LIMIT 1",
                arrayOf(key),
            ).use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
            if (byKey != null) return byKey
        }
        return db.rawQuery(
            "SELECT id FROM inventory_groups WHERE inventory_type='component' AND parent_id='lcsc-component-library' " +
                "AND deleted=0 AND name=? COLLATE NOCASE ORDER BY sort_order,id LIMIT 1",
            arrayOf(category.trim()),
        ).use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
    }

    private fun categoryKey(category: String): String? {
        val value = category.lowercase(Locale.ROOT)
        return when {
            "电阻" in value || "resistor" in value -> "resistor"
            "电容" in value || "capacitor" in value -> "capacitor"
            "电感" in value || "inductor" in value -> "inductor"
            "二极管" in value || "diode" in value -> "diode"
            "晶体管" in value || "transistor" in value || "mosfet" in value -> "transistor"
            "连接器" in value || "connector" in value || "插座" in value -> "connector"
            "传感器" in value || "sensor" in value -> "sensor"
            "开关" in value || "switch" in value -> "switch"
            "集成电路" in value || "芯片" in value || Regex("\\bic\\b").containsMatchIn(value) -> "ic"
            "电源管理" in value || "power management" in value || "稳压" in value -> "power"
            "保护" in value || "protection" in value || "保险丝" in value -> "protection"
            "其他" in value || "other" in value || "miscellaneous" in value -> "other"
            else -> null
        }
    }

    private fun matches(matcher: JSONObject, component: ComponentRow): Boolean {
        val fields = mapOf(
            "category_contains" to component.category.lowercase(Locale.ROOT),
            "package_contains" to component.packageName.lowercase(Locale.ROOT),
            "name_contains" to component.name.lowercase(Locale.ROOT),
            "sku_prefix" to component.sku.lowercase(Locale.ROOT),
        )
        val keys = matcher.keys().asSequence().toList()
        if (keys.isEmpty()) return false
        return keys.all { key ->
            val field = fields[key] ?: return@all false
            val values = matcher.optJSONArray(key) ?: return@all false
            values.length() > 0 && (0 until values.length()).any { index ->
                val term = values.optString(index).trim().lowercase(Locale.ROOT)
                if (term.isEmpty()) false else if (key == "sku_prefix") field.startsWith(term) else term in field
            }
        }
    }

    private data class ComponentRow(
        val id: String, val sku: String, val name: String, val category: String, val packageName: String,
        val locationId: String, val assignedGroupId: String?,
    )
    private data class RuleRow(val groupId: String, val matcherJson: String)
}
