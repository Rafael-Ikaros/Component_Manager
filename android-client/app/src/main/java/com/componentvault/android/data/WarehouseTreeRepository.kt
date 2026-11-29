package com.componentvault.android.data

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import java.security.MessageDigest
import java.util.Locale

internal object WarehouseTreeRepository {
    const val COMPONENT_ROOT_ID = "lcsc-component-library"
    const val FILAMENT_ROOT_ID = "filament-warehouse-root"
    const val MISC_ROOT_ID = "misc-warehouse-root"

    fun ensureFilamentLeaf(db: SQLiteDatabase, brand: String, material: String, now: String = utcNow()): String {
        val brandName = brand.trim().ifBlank { "未指定品牌" }
        val materialName = material.trim().ifBlank { "未指定种类" }
        val brandKey = brandName.lowercase(Locale.ROOT)
        val materialKey = materialName.lowercase(Locale.ROOT)
        val brandId = stableId("filament-brand-", listOf(brandKey))
        val materialId = stableId("filament-kind-", listOf(brandKey, materialKey))
        ensureGroup(db, brandId, FILAMENT_ROOT_ID, brandName, "filament-brand:$brandKey", now)
        ensureGroup(db, materialId, brandId, materialName, "filament-kind:$brandKey:$materialKey", now)
        return materialId
    }

    fun ensureMiscDefaultLeaf(db: SQLiteDatabase, now: String = utcNow()): String {
        ensureGroup(db, "misc-default-category", MISC_ROOT_ID, "未分类", "misc-default-category", now)
        ensureGroup(db, "misc-default-kind", "misc-default-category", "默认分类", "misc-default-kind", now)
        return "misc-default-kind"
    }

    private fun ensureGroup(db: SQLiteDatabase, id: String, parentId: String, name: String, sourceKey: String, now: String) {
        db.insertWithOnConflict("inventory_groups", null, ContentValues().apply {
            put("id", id)
            put("inventory_type", "misc")
            put("parent_id", parentId)
            put("name", name)
            put("source", "custom")
            put("source_key", sourceKey)
            put("sort_order", 0)
            put("updated_at", now)
            put("deleted", 0)
        }, SQLiteDatabase.CONFLICT_IGNORE)
    }

    private fun stableId(prefix: String, parts: List<String>): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(parts.joinToString("\u0000").toByteArray(Charsets.UTF_8))
            .take(12)
            .joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }
        return prefix + digest
    }
}
