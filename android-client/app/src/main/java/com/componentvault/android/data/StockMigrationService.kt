package com.componentvault.android.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.componentvault.android.R
import com.componentvault.android.data.StockMigrationUndo.Entity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

// The sync-compatible typed adjustment format has separate source and destination fields.
internal const val TYPED_MOVEMENT_KIND_SQL = """
    CASE WHEN tm.inventory_type = 'misc' AND tm.movement_type = 'adjustment'
              AND tm.source_group_id <> tm.destination_group_id
              AND CAST(tm.quantity AS INTEGER) > 0
              AND EXISTS (SELECT 1 FROM storage_locations l
                          WHERE l.id IN (tm.source_group_id, tm.destination_group_id))
         THEN 'transfer' ELSE tm.movement_type END
"""

internal enum class StockMigrationDirection { ToParts, ToComponents }

internal data class StockMigrationLine(
    val itemId: String,
    val sku: String,
    val name: String,
    val description: String?,
    val quantity: Int,
    val updatedAt: String,
    val legacyStock: Boolean = false,
    val unit: String = "件",
    val imageUrl: String? = null,
)

internal data class StockMigrationShelf(
    val id: String,
    val name: String,
    val lines: List<StockMigrationLine>,
) {
    val quantity: Long get() = lines.sumOf { it.quantity.toLong() }
}

internal data class StockMigrationPreview(
    val shelves: List<StockMigrationShelf>,
    val destinations: List<StockMigrationDestination>,
    val undo: StockMigrationReceipt?,
)

internal data class StockMigrationDestination(val id: String, val path: String)
internal data class StockMigrationReceipt(val id: String, val quantity: Long)

internal class StockMigrationService(
    private val context: Context,
    private val writeService: InventoryWriteService,
) {
    suspend fun shouldOfferUpgrade() = withContext(Dispatchers.IO) {
        withHelper { helper ->
            val db = helper.readableDatabase
            val prompted = db.rawQuery("SELECT 1 FROM stock_migration_prompt", null).use { it.moveToFirst() }
            prompted && readComponentShelves(db).isNotEmpty()
        }
    }

    suspend fun dismissUpgrade() = withContext(Dispatchers.IO) {
        withHelper { helper ->
            helper.writableDatabase.delete("stock_migration_prompt", "id = 1", null)
        }
    }

    suspend fun preview(direction: StockMigrationDirection = StockMigrationDirection.ToParts): StockMigrationPreview = withContext(Dispatchers.IO) {
        withHelper { helper ->
            val db = helper.readableDatabase
            val undo = InventoryUndoJournal.latest(db, StockMigrationUndo.FEATURE)?.let {
                StockMigrationReceipt(it.id, it.summary.getLong("quantity"))
            }
            StockMigrationPreview(readShelves(db, direction), destinations(db, direction), undo)
        }
    }

    suspend fun migrate(
        reviewedShelves: List<StockMigrationShelf>,
        destination: StockMigrationDestination?,
        reason: String,
        direction: StockMigrationDirection = StockMigrationDirection.ToParts,
    ): Long = withContext(Dispatchers.IO) {
        require(reviewedShelves.isNotEmpty())
        val selected = reviewedShelves.associateBy { it.id }
        require(selected.size == reviewedShelves.size)
        withHelper { helper ->
            val db = helper.writableDatabase
            db.beginTransaction()
            try {
                val current = readShelves(db, direction).filter { it.id in selected }.associateBy { it.id }
                check(current == selected) { context.getString(R.string.stock_migration_stale) }
                if (destination != null) {
                    check(destination in destinations(db, direction)) { context.getString(R.string.stock_migration_stale) }
                }
                val undo = StockMigrationUndo(db)
                val toParts = direction == StockMigrationDirection.ToParts
                val portions = reviewedShelves.flatMap { shelf ->
                    if (toParts) undo.watch(Entity.PhysicalLocation, shelf.id) else watchPartsLocation(db, undo, shelf.id)
                    val target = destination?.id ?: if (toParts) {
                        WarehouseTreeRepository.createMigratedPartsLocation(db, shelf.id, shelf.locationName()) {
                            undo.watch(Entity.PartsLocation, it)
                        }
                    } else {
                        componentDestination(db, shelf, undo)
                    }
                    if (toParts) watchPartsLocation(db, undo, target) else undo.watch(Entity.PhysicalLocation, target)
                    shelf.lines.map { line -> MigrationPortion(shelf, target, line) }
                }
                if (toParts) {
                    val partIdsByPortion = mutableMapOf<Pair<String, String>, String>()
                    for (stock in portions.groupBy { it.line.itemId to it.destinationId }.values) {
                        val partId = upsertTransferredPart(db, stock, reason, undo)
                        for (portion in stock) partIdsByPortion[portion.line.itemId to portion.shelf.id] = partId
                    }
                    for ((componentId, stock) in portions.groupBy { it.line.itemId }) {
                        undo.watch(Entity.Component, componentId)
                        writeService.transferComponentStockToParts(
                            db = db,
                            componentId = componentId,
                            sources = stock.associate { it.shelf.id to it.line.quantity },
                            reason = reason,
                            destinationNotes = stock.associate { it.shelf.id to partIdsByPortion.getValue(componentId to it.shelf.id) },
                            beforeMovementInsert = { undo.watch(Entity.ComponentMovement, it) },
                        )
                    }
                } else {
                    for (portion in portions) transferToComponents(db, portion, reason, undo)
                }
                db.delete("stock_migration_prompt", "id = 1", null)
                val quantity = reviewedShelves.sumOf { it.quantity }
                undo.save(quantity)
                db.setTransactionSuccessful()
                quantity
            } finally {
                db.endTransaction()
            }
        }
    }

    suspend fun undo(receipt: StockMigrationReceipt): Long = withContext(Dispatchers.IO) {
        withHelper { helper ->
            val db = helper.writableDatabase
            val conflict = context.getString(R.string.stock_migration_undo_conflict)
            db.beginTransaction()
            try {
                val quantity = InventoryUndoJournal.consume(db, StockMigrationUndo.FEATURE, receipt.id, conflict) { stored, payload ->
                    StockMigrationUndo.restore(db, payload, conflict)
                    stored.summary.getLong("quantity")
                }
                db.setTransactionSuccessful()
                quantity
            } finally {
                db.endTransaction()
            }
        }
    }

    private inline fun <T> withHelper(action: (InventoryDatabaseHelper) -> T): T {
        val helper = InventoryDatabaseHelper(context)
        try {
            return action(helper)
        } finally {
            helper.close()
        }
    }

    private fun destinations(db: SQLiteDatabase, direction: StockMigrationDirection): List<StockMigrationDestination> =
        when (direction) {
            StockMigrationDirection.ToParts -> WarehouseTreeRepository.options(db, WarehouseTreeRepository.PARTS_ROOT_ID)
                .map { StockMigrationDestination(it.id, it.path) }
            StockMigrationDirection.ToComponents -> db.rawQuery(
                """SELECT l.id, l.name FROM storage_locations l WHERE l.deleted=0
                   AND ${WarehouseTreeRepository.STORAGE_LOCATION_KIND_SQL}='Physical'
                   ORDER BY l.name COLLATE NOCASE, l.id""",
                null,
            ).use {
                buildList { while (it.moveToNext()) add(StockMigrationDestination(it.getString(0), "${it.getString(1)} (${it.getString(0)})")) }
            }
        }

    private fun readShelves(db: SQLiteDatabase, direction: StockMigrationDirection): List<StockMigrationShelf> =
        when (direction) {
            StockMigrationDirection.ToParts -> readComponentShelves(db)
            StockMigrationDirection.ToComponents -> readPartsShelves(db)
        }

    private fun readComponentShelves(db: SQLiteDatabase): List<StockMigrationShelf> {
        val shelves = linkedMapOf<Pair<String, String>, MutableList<StockMigrationLine>>()
        db.rawQuery(
            """WITH stock AS (
                SELECT a.location_id, a.quantity, a.component_id, 0 AS legacy
                FROM component_allocations a WHERE a.quantity > 0
                UNION ALL
                SELECT c.location, c.quantity, c.id, 1
                FROM components c WHERE c.quantity > 0 AND NOT EXISTS (
                    SELECT 1 FROM component_allocations a WHERE a.component_id = c.id
                )
            )
            SELECT l.id, l.name, c.id, c.sku, c.name, c.description, s.quantity, c.updated_at, s.legacy
            FROM stock s JOIN components c ON c.id = s.component_id AND c.deleted = 0
            JOIN storage_locations l ON l.id = s.location_id AND l.deleted = 0
            WHERE ${WarehouseTreeRepository.STORAGE_LOCATION_KIND_SQL} = 'Physical'
            ORDER BY l.name COLLATE NOCASE, l.id, c.name COLLATE NOCASE, c.id""",
            null,
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val key = cursor.getString(0) to cursor.getString(1)
                shelves.getOrPut(key) { mutableListOf() }.add(StockMigrationLine(
                    itemId = cursor.getString(2), sku = cursor.getString(3), name = cursor.getString(4),
                    description = cursor.getString(5), quantity = cursor.getInt(6),
                    updatedAt = cursor.getString(7), legacyStock = cursor.getInt(8) != 0,
                ))
            }
        }
        return shelves.map { (key, lines) -> StockMigrationShelf(key.first, key.second, lines) }
    }

    private fun readPartsShelves(db: SQLiteDatabase): List<StockMigrationShelf> {
        val groups = WarehouseTreeRepository.options(db, WarehouseTreeRepository.PARTS_ROOT_ID).associateBy { it.id }
        val stock = linkedMapOf<String, MutableList<StockMigrationLine>>()
        db.rawQuery(
            """SELECT id, sku, name, description, image_url, quantity, updated_at, group_id, unit FROM misc_inventory
               WHERE deleted=0 AND quantity>0 AND group_id IS NOT NULL ORDER BY name COLLATE NOCASE, id""",
            null,
        ).use {
            while (it.moveToNext()) {
                val groupId = it.getString(7)
                if (groupId !in groups) continue
                stock.getOrPut(groupId) { mutableListOf() }.add(StockMigrationLine(
                    itemId = it.getString(0), sku = it.getString(1).orEmpty(), name = it.getString(2),
                    description = it.getString(3), quantity = it.getInt(5), updatedAt = it.getString(6),
                    unit = it.getString(8), imageUrl = if (it.isNull(4)) null else it.getString(4),
                ))
            }
        }
        return groups.values.mapNotNull { group ->
            stock[group.id]?.let { StockMigrationShelf(group.id, group.path, it) }
        }
    }

    private fun upsertTransferredPart(
        db: SQLiteDatabase, portions: List<MigrationPortion>, reason: String, undo: StockMigrationUndo,
    ): String {
        val first = portions.first()
        val addedQuantity = portions.fold(0) { total, portion -> Math.addExact(total, portion.line.quantity) }
        val (cleanedDescription, imageMarker) = splitPhotoMarker(first.line.description)
        val now = utcNow()
        val unit = "件"
        val sku = first.line.sku.trim()
        val existing = if (sku.isNotBlank()) {
            db.rawQuery(
                "SELECT id, quantity, description, image_url FROM misc_inventory " +
                    "WHERE deleted = 0 AND group_id = ? AND LOWER(COALESCE(sku, '')) = LOWER(?) AND unit = ? LIMIT 1",
                arrayOf(first.destinationId, sku, unit),
            ).use { cursor ->
                if (cursor.moveToFirst()) {
                    ExistingPart(
                        id = cursor.getString(0),
                        quantity = cursor.getInt(1),
                        description = if (cursor.isNull(2)) null else cursor.getString(2),
                        imageUrl = if (cursor.isNull(3)) null else cursor.getString(3),
                    )
                } else null
            }
        } else null
        val id = if (existing != null) {
            undo.watch(Entity.Part, existing.id)
            val mergedQuantity = Math.addExact(existing.quantity, addedQuantity)
            db.update("misc_inventory", ContentValues().apply {
                put("quantity", mergedQuantity)
                if (existing.description.isNullOrBlank() && cleanedDescription != null) {
                    put("description", cleanedDescription)
                }
                if (existing.imageUrl.isNullOrBlank() && imageMarker != null) {
                    put("image_url", imageMarker)
                }
                put("updated_at", now)
            }, "id = ?", arrayOf(existing.id))
            existing.id
        } else {
            val newId = "part-${randomId()}"
            undo.watch(Entity.Part, newId)
            db.insertOrThrow("misc_inventory", null, ContentValues().apply {
                put("id", newId)
                put("sku", first.line.sku)
                put("name", first.line.name.take(300))
                put("description", cleanedDescription)
                put("image_url", imageMarker)
                put("group_id", first.destinationId)
                put("unit", unit)
                put("quantity", addedQuantity)
                put("updated_at", now)
            })
            newId
        }
        enqueueEntity(db, "misc_item", id, now)
        for (portion in portions) {
            insertMovement(db, portion, id, reason, "${portion.shelf.name} (${portion.shelf.id}) · ${portion.line.itemId}", now, undo)
        }
        return id
    }

    private fun splitPhotoMarker(description: String?): Pair<String?, String?> {
        val raw = description ?: return null to null
        val match = LOCAL_PHOTO_MARKER.find(raw) ?: return raw.takeIf(String::isNotBlank) to null
        val imageMarker = match.value
        val cleaned = raw.replace(LOCAL_PHOTO_MARKER, "")
            .lines()
            .map(String::trimEnd)
            .joinToString("\n")
            .trim()
            .takeIf(String::isNotBlank)
        return cleaned to imageMarker
    }

    private fun mergePhotoMarker(description: String?, imageUrl: String?): String? {
        val raw = description?.trimEnd()?.takeIf(String::isNotBlank)
        val marker = imageUrl?.trim()?.takeIf { LOCAL_PHOTO_MARKER.matches(it) } ?: return raw
        if (raw != null && raw.lines().any { it.trim() == marker }) return raw
        return if (raw == null) marker else "$raw\n$marker"
    }

    private fun transferToComponents(db: SQLiteDatabase, portion: MigrationPortion, reason: String, undo: StockMigrationUndo) {
        val line = portion.line
        check(line.unit.trim().lowercase() in pieceUnits) {
            context.getString(R.string.stock_migration_unit_unsupported, line.name, line.unit)
        }
        val sku = line.sku.trim().ifBlank { "PART-${UUID.nameUUIDFromBytes(line.itemId.toByteArray())}" }
        check(sku.length <= 120) { context.getString(R.string.stock_migration_sku_too_long, line.name) }
        val activeId = db.rawQuery("SELECT id FROM components WHERE sku=? AND deleted=0", arrayOf(sku)).use {
            if (it.moveToFirst()) it.getString(0) else null
        }
        val existingId = activeId ?: originalComponent(db, line, sku)
        val componentId = existingId ?: "cmp-${randomId()}"
        undo.watch(Entity.Component, componentId)
        undo.watch(Entity.Part, line.itemId)
        val now = utcNow()
        val photoMarker = line.imageUrl?.trim()?.takeIf { LOCAL_PHOTO_MARKER.matches(it) }
        val mergedDescription = mergePhotoMarker(line.description, photoMarker)
        writeService.receiveStockFromParts(
            db = db,
            componentId = componentId,
            exists = existingId != null,
            sku = sku,
            name = line.name,
            description = mergedDescription,
            destinationId = portion.destinationId,
            quantity = line.quantity,
            now = now,
            reason = reason,
            movementNote = line.itemId,
            photoMarker = photoMarker,
            beforeMovementInsert = { undo.watch(Entity.ComponentMovement, it) },
        )
        check(db.update("misc_inventory", ContentValues().apply {
            put("quantity", 0)
            put("deleted", 1)
            put("updated_at", now)
        }, "id=? AND deleted=0", arrayOf(line.itemId)) == 1)
        enqueueEntity(db, "misc_item", line.itemId, now)
        insertMovement(db, portion, line.itemId, reason, "${portion.shelf.name} (${portion.shelf.id}) · $componentId", now, undo)
    }

    private fun originalComponent(db: SQLiteDatabase, line: StockMigrationLine, sku: String): String? {
        val candidates = db.rawQuery(
            """SELECT note FROM typed_inventory_movements
               WHERE inventory_type='misc' AND item_id=? AND deleted=0 AND movement_type='adjustment'
                 AND reason IN ('库存迁移助手','Inventory Migration Assistant')
                 AND source_group_id IN (SELECT id FROM storage_locations)""",
            arrayOf(line.itemId),
        ).use {
            buildSet { while (it.moveToNext()) it.getString(0)?.substringAfterLast(" · ", "")?.takeIf(String::isNotEmpty)?.let(::add) }
        }
        val id = candidates.singleOrNull() ?: return null
        return db.rawQuery(
            "SELECT id FROM components WHERE id=? AND sku=? AND deleted=1 AND quantity=0",
            arrayOf(id, sku),
        ).use { if (it.moveToFirst()) it.getString(0) else null }
    }

    private fun componentDestination(db: SQLiteDatabase, shelf: StockMigrationShelf, undo: StockMigrationUndo): String {
        val originalId = db.rawQuery("SELECT source_key FROM inventory_groups WHERE id=?", arrayOf(shelf.id)).use {
            if (it.moveToFirst()) it.getString(0)?.substringAfter(WarehouseTreeRepository.PARTS_LOCATION_KEY_PREFIX, "") else null
        }
        val baseId = "migration-${UUID.nameUUIDFromBytes(shelf.id.toByteArray())}"
        val physical = destinations(db, StockMigrationDirection.ToComponents)
        physical.firstOrNull { it.id == originalId }?.let { return it.id }
        physical.firstOrNull { it.id == baseId || it.id.startsWith("$baseId-") }?.let { return it.id }
        val taken = db.rawQuery("SELECT 1 FROM storage_locations WHERE id=? UNION ALL SELECT 1 FROM inventory_groups WHERE id=?",
            arrayOf(baseId, baseId)).use { it.moveToFirst() }
        val id = if (taken) "$baseId-${randomId()}" else baseId
        undo.watch(Entity.PhysicalLocation, id)
        db.insertOrThrow("storage_locations", null, ContentValues().apply {
            put("id", id)
            put("name", shelf.locationName().take(200))
            put("updated_at", utcNow())
            put("deleted", 0)
        })
        return id
    }

    private fun watchPartsLocation(db: SQLiteDatabase, undo: StockMigrationUndo, id: String) {
        val location = requireNotNull(WarehouseTreeRepository.groupPath(db, id))
        undo.watch(Entity.PartsLocation, id)
        undo.watch(Entity.PartsLocation, location.parentId)
        undo.watch(Entity.PartsLocation, WarehouseTreeRepository.PARTS_ROOT_ID)
    }

    private fun insertMovement(
        db: SQLiteDatabase, portion: MigrationPortion, partId: String, reason: String, note: String,
        now: String, undo: StockMigrationUndo,
    ) {
        val id = "move-${randomId()}"
        undo.watch(Entity.Movement, id)
        db.insertOrThrow("typed_inventory_movements", null, ContentValues().apply {
            put("id", id)
            put("inventory_type", "misc")
            put("item_id", partId)
            // Typed sync represents cross-warehouse transfers as adjustments with endpoints.
            put("movement_type", "adjustment")
            put("quantity", portion.line.quantity.toString())
            put("unit", portion.line.unit)
            put("reason", reason)
            put("note", note)
            put("source_group_id", portion.shelf.id)
            put("destination_group_id", portion.destinationId)
            put("happened_at", now)
            put("updated_at", now)
        })
        enqueueEntity(db, "typed_inventory_movement", id, now)
    }

    private fun StockMigrationShelf.locationName(): String = "${name.take((197 - id.length).coerceAtLeast(0))} ($id)"

    private data class ExistingPart(
        val id: String,
        val quantity: Int,
        val description: String?,
        val imageUrl: String?,
    )

    private data class MigrationPortion(
        val shelf: StockMigrationShelf,
        val destinationId: String,
        val line: StockMigrationLine,
    )

    private companion object {
        val LOCAL_PHOTO_MARKER = Regex("(?m)^本地图片：([0-9a-f]{64}\\.(?:png|jpg))$")
        val pieceUnits = setOf("件", "个", "颗", "只", "支", "片", "枚", "pc", "pcs", "piece", "pieces", "ea", "each")
    }
}
