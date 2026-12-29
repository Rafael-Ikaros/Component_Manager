package com.componentvault.android.data

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Captures stock, allocations and migration receipts that must be restored together. */
internal class StockMigrationUndo(private val db: SQLiteDatabase) {
    enum class Entity(val table: String, val syncType: String?, val columns: List<String>) {
        Component("components", "component", listOf("sku", "quantity", "location", "inventory_unit_cost", "description")),
        Part("misc_inventory", "misc_item", listOf("quantity", "group_id", "description", "image_url")),
        ComponentMovement("stock_movements", "stock_movement", emptyList()),
        Movement("typed_inventory_movements", "typed_inventory_movement", emptyList()),
        PartsLocation("inventory_groups", "inventory_group", emptyList()),
        PhysicalLocation("storage_locations", null, emptyList()),
    }

    private val states = linkedMapOf<Pair<Entity, String>, JSONObject?>()

    fun watch(entity: Entity, id: String) {
        val key = entity to id
        if (key !in states) states[key] = snapshot(db, entity, id)
    }

    fun save(quantity: Long) {
        val changes = JSONArray()
        for ((key, before) in states) {
            val (entity, id) = key
            val after = requireNotNull(snapshot(db, entity, id))
            changes.put(JSONObject().put("entity", entity.name).put("id", id)
                .put("before", before ?: JSONObject.NULL).put("after", after))
        }
        InventoryUndoJournal.record(
            db, FEATURE, JSONObject().put("quantity", quantity), JSONObject().put("changes", changes),
        )
    }

    companion object {
        const val FEATURE = "stock_migration"

        fun restore(db: SQLiteDatabase, payload: JSONObject, conflict: String) {
            val changes = payload.getJSONArray("changes")
            for (index in 0 until changes.length()) {
                val change = changes.getJSONObject(index)
                val entity = Entity.valueOf(change.getString("entity"))
                val id = change.getString("id")
                check(snapshot(db, entity, id)?.toString() == change.getJSONObject("after").toString()) { conflict }
                val before = change.optJSONObject("before")
                if (entity == Entity.Component && before != null && before.getInt("deleted") == 0) {
                    val duplicate = db.rawQuery(
                        "SELECT 1 FROM components WHERE sku=? AND id<>? AND deleted=0",
                        arrayOf(before.getString("sku"), id),
                    ).use { it.moveToFirst() }
                    check(!duplicate) { conflict }
                }
            }

            val now = nextTimestampAfter(changes)
            // Restore inventories before checking whether auto-created locations are still in use.
            for (index in (0 until changes.length()).reversed()) {
                val change = changes.getJSONObject(index)
                val entity = Entity.valueOf(change.getString("entity"))
                val id = change.getString("id")
                val before = change.optJSONObject("before")
                if (before?.toString() == change.getJSONObject("after").toString()) continue
                if (entity == Entity.PartsLocation) {
                    if (before == null) WarehouseTreeRepository.deleteUnusedGroup(db, id)
                    continue
                }
                if (entity == Entity.PhysicalLocation) {
                    val inUse = db.rawQuery(
                        """SELECT 1 FROM components c WHERE c.deleted=0 AND
                           (c.location=? OR EXISTS (SELECT 1 FROM component_allocations a
                               WHERE a.component_id=c.id AND a.location_id=? AND a.quantity>0))""",
                        arrayOf(id, id),
                    ).use { it.moveToFirst() }
                    if (before != null || inUse) continue
                }
                val values = ContentValues().apply {
                    for (column in entity.columns) {
                        if (before != null && column != "sku") {
                            if (before.isNull(column)) putNull(column) else put(column, before.getString(column))
                        }
                    }
                    if (before == null && (entity == Entity.Component || entity == Entity.Part)) put("quantity", 0)
                    if (before == null && entity == Entity.Component) putNull("inventory_unit_cost")
                    put("deleted", before?.getInt("deleted") ?: 1)
                    put("updated_at", now)
                }
                check(db.update(entity.table, values, "id=?", arrayOf(id)) == 1) { conflict }
                if (entity == Entity.Component) {
                    db.delete("component_allocations", "component_id=?", arrayOf(id))
                    val allocations = before?.getJSONObject("allocations") ?: JSONObject()
                    if (allocations.length() == 0) {
                        // Sync requires a non-empty allocation snapshot, including for tombstones.
                        val priorQuantity = before?.getInt("quantity") ?: 0
                        val after = change.getJSONObject("after")
                        val location = if (priorQuantity > 0) requireNotNull(before).getString("location")
                            else after.getJSONObject("allocations").keys().let { keys ->
                                if (keys.hasNext()) keys.next() else after.getString("location")
                            }
                        setAllocationQuantity(db, id, location, priorQuantity)
                    } else {
                        for (location in allocations.keys()) {
                            setAllocationQuantity(db, id, location, allocations.getInt(location))
                        }
                    }
                }
                entity.syncType?.let { enqueueEntity(db, it, id, now) }
            }
        }

        private val timestampFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'")
            .withLocale(Locale.US).withZone(ZoneOffset.UTC)

        private fun nextTimestampAfter(changes: JSONArray): String {
            var latest = Instant.parse(utcNow())
            for (index in 0 until changes.length()) {
                val afterUpdated = changes.getJSONObject(index).getJSONObject("after").optString("updated_at")
                val parsed = runCatching { Instant.parse(afterUpdated) }.getOrNull()
                if (parsed != null && !latest.isAfter(parsed)) {
                    latest = parsed.plusMillis(1)
                }
            }
            return timestampFormatter.format(latest)
        }

        private fun snapshot(db: SQLiteDatabase, entity: Entity, id: String): JSONObject? {
            val columns = entity.columns + listOf("deleted", "updated_at")
            val row = db.query(entity.table, columns.toTypedArray(), "id=?", arrayOf(id), null, null, null).use {
                if (!it.moveToFirst()) return null
                JSONObject().apply {
                    columns.forEachIndexed { index, column -> put(column, it.getString(index) ?: JSONObject.NULL) }
                }
            }
            if (entity == Entity.Component) {
                val allocations = db.rawQuery(
                    "SELECT location_id, quantity FROM component_allocations WHERE component_id=? ORDER BY location_id",
                    arrayOf(id),
                ).use {
                    JSONObject().apply { while (it.moveToNext()) put(it.getString(0), it.getInt(1)) }
                }
                row.put("allocations", allocations)
            }
            return row
        }
    }
}
