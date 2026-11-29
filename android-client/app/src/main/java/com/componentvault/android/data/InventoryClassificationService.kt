package com.componentvault.android.data

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Locale

/** Local classifier for offline and manual component inventory workflows. */
internal object InventoryClassificationService {
    fun classifyUnassigned(db: SQLiteDatabase, componentIds: Collection<String>? = null): Int {
        val roots = mutableMapOf<String, String>()
        db.rawQuery(
            "SELECT id,source_key FROM inventory_groups WHERE inventory_type='component' AND parent_id='lcsc-component-library' AND deleted=0",
            null,
        ).use { cursor -> while (cursor.moveToNext()) roots[cursor.getString(1).orEmpty()] = cursor.getString(0) }

        val requested = componentIds?.filter(String::isNotBlank)?.toSet()
        if (componentIds != null && requested.isNullOrEmpty()) return 0
        val rows = mutableListOf<ComponentRow>()
        val sql = buildString {
            append("SELECT c.id,c.sku,c.name,c.category,c.package_name,a.group_id FROM components c ")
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
                    packageName = cursor.getString(4).orEmpty(), assignedGroupId = cursor.getString(5),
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
            val categoryKey = categoryKey(component.category) ?: "other"
            val previousGroup = component.assignedGroupId
            val previousParent = previousGroup?.let { groupId -> db.rawQuery(
                "SELECT parent_id FROM inventory_groups WHERE id=? AND inventory_type='component' AND deleted=0",
                arrayOf(groupId),
            ).use { cursor -> if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getString(0) else null } }
            val selectedGroup = ruleGroup
                ?: (if (previousParent == "lcsc-component-library") previousGroup else null)
                ?: roots[categoryKey] ?: roots["other"] ?: return@forEach
            val selectedParent = db.rawQuery(
                "SELECT parent_id FROM inventory_groups WHERE id=? AND inventory_type='component' AND deleted=0",
                arrayOf(selectedGroup),
            ).use { cursor -> if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getString(0) else null }
            val typeId = when {
                selectedGroup == "lcsc-component-library" -> roots[categoryKey] ?: roots["other"]
                selectedParent == "lcsc-component-library" -> selectedGroup
                selectedParent != null -> null // A rule may already point directly at a package leaf.
                else -> roots[categoryKey] ?: roots["other"]
            }
            var finalGroup = if (typeId == null) selectedGroup else {
                val packageName = component.packageName.trim().ifBlank { "未指定封装" }
                val digest = MessageDigest.getInstance("SHA-256")
                    .digest(packageName.lowercase(Locale.ROOT).toByteArray(Charsets.UTF_8))
                    .take(12).joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }
                val packageId = "auto-package-$typeId-$digest"
                val packageAdded = db.insertWithOnConflict(
                    "inventory_groups", null,
                    ContentValues().apply {
                        put("id", packageId); put("inventory_type", "component"); put("parent_id", typeId)
                        put("name", packageName); put("source", "custom"); put("source_key", "package:$packageName")
                        put("sort_order", 0); put("updated_at", utcNow()); put("deleted", 0)
                    }, SQLiteDatabase.CONFLICT_IGNORE,
                ) != -1L
                if (packageAdded) enqueueEntity(db, "inventory_group", packageId, utcNow())
                packageId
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
            else -> "other"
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
        val assignedGroupId: String?,
    )
    private data class RuleRow(val groupId: String, val matcherJson: String)
}
