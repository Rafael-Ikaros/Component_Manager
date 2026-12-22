package com.componentvault.android.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.componentvault.android.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// The sync-compatible typed adjustment format has separate source and destination fields.
internal const val TYPED_MOVEMENT_KIND_SQL = """
    CASE WHEN tm.inventory_type = 'misc' AND tm.movement_type = 'adjustment'
              AND tm.source_group_id <> tm.destination_group_id
              AND CAST(tm.quantity AS INTEGER) > 0
              AND EXISTS (SELECT 1 FROM storage_locations l WHERE l.id = tm.source_group_id)
         THEN 'transfer' ELSE tm.movement_type END
"""

internal data class StockMigrationLine(
    val componentId: String,
    val sku: String,
    val name: String,
    val description: String?,
    val quantity: Int,
    val updatedAt: String,
    val legacyStock: Boolean,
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
    val destinations: List<WarehouseTreeRepository.GroupOption>,
)

internal class StockMigrationService(
    private val context: Context,
    private val writeService: InventoryWriteService,
) {
    suspend fun shouldOfferUpgrade() = withContext(Dispatchers.IO) {
        withHelper { helper ->
            helper.readableDatabase.rawQuery("SELECT 1 FROM stock_migration_prompt", null).use { it.moveToFirst() }
        }
    }

    suspend fun dismissUpgrade() = withContext(Dispatchers.IO) {
        withHelper { helper ->
            helper.writableDatabase.delete("stock_migration_prompt", "id = 1", null)
        }
    }

    suspend fun preview(): StockMigrationPreview = withContext(Dispatchers.IO) {
        withHelper { helper ->
            val db = helper.readableDatabase
            StockMigrationPreview(readShelves(db), WarehouseTreeRepository.options(db, WarehouseTreeRepository.PARTS_ROOT_ID))
        }
    }

    suspend fun migrate(
        reviewedShelves: List<StockMigrationShelf>,
        destination: WarehouseTreeRepository.GroupOption?,
        reason: String,
    ): Long = withContext(Dispatchers.IO) {
        require(reviewedShelves.isNotEmpty())
        val selected = reviewedShelves.associateBy { it.id }
        require(selected.size == reviewedShelves.size)
        withHelper { helper ->
            val db = helper.writableDatabase
            db.beginTransaction()
            try {
                val current = readShelves(db).filter { it.id in selected }.associateBy { it.id }
                check(current == selected) { context.getString(R.string.stock_migration_stale) }
                val root = WarehouseTreeRepository.PARTS_ROOT_ID
                if (destination != null) {
                    check(WarehouseTreeRepository.isSelectableLeaf(db, root, destination.id) &&
                        WarehouseTreeRepository.groupPath(db, destination.id) == destination
                    ) { context.getString(R.string.stock_migration_stale) }
                }
                val parts = reviewedShelves.flatMap { shelf ->
                    val groupId = destination?.id ?: WarehouseTreeRepository.createMigratedPartsLocation(
                        db, shelf.id, shelf.locationName(),
                    )
                    shelf.lines.map { line -> MigrationPortion(shelf, groupId, line) }
                }
                for ((componentId, portions) in parts.groupBy { it.line.componentId }) {
                    writeService.transferComponentStockToParts(
                        db, componentId, portions.associate { it.shelf.id to it.line.quantity },
                    )
                }
                for (portions in parts.groupBy { it.line.componentId to it.groupId }.values) {
                    insertTransferredPart(db, portions, reason)
                }
                db.delete("stock_migration_prompt", "id = 1", null)
                db.setTransactionSuccessful()
                reviewedShelves.sumOf { it.quantity }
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

    private fun readShelves(db: SQLiteDatabase): List<StockMigrationShelf> {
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
                    componentId = cursor.getString(2), sku = cursor.getString(3), name = cursor.getString(4),
                    description = cursor.getString(5), quantity = cursor.getInt(6),
                    updatedAt = cursor.getString(7), legacyStock = cursor.getInt(8) != 0,
                ))
            }
        }
        return shelves.map { (key, lines) -> StockMigrationShelf(key.first, key.second, lines) }
    }

    private fun insertTransferredPart(db: SQLiteDatabase, portions: List<MigrationPortion>, reason: String) {
        val id = "part-${randomId()}"
        val first = portions.first()
        val quantity = portions.fold(0) { total, portion -> Math.addExact(total, portion.line.quantity) }
        val now = utcNow()
        val unit = "件"
        db.insertOrThrow("misc_inventory", null, ContentValues().apply {
            put("id", id)
            put("sku", first.line.sku)
            put("name", first.line.name.take(300))
            put("description", first.line.description)
            put("group_id", first.groupId)
            put("unit", unit)
            put("quantity", quantity)
            put("updated_at", now)
        })
        enqueueEntity(db, "misc_item", id, now)
        for (portion in portions) {
            val movementId = "move-${randomId()}"
            db.insertOrThrow("typed_inventory_movements", null, ContentValues().apply {
                put("id", movementId)
                put("inventory_type", "misc")
                put("item_id", id)
                // Typed sync uses adjustment with endpoints for parts transfers.
                put("movement_type", "adjustment")
                put("quantity", portion.line.quantity.toString())
                put("unit", unit)
                put("reason", reason)
                put("note", "${portion.shelf.name} (${portion.shelf.id}) · ${portion.line.componentId}")
                put("source_group_id", portion.shelf.id)
                put("destination_group_id", portion.groupId)
                put("happened_at", now)
                put("updated_at", now)
            })
            enqueueEntity(db, "typed_inventory_movement", movementId, now)
        }
    }

    private fun StockMigrationShelf.locationName(): String = "${name.take((197 - id.length).coerceAtLeast(0))} ($id)"

    private data class MigrationPortion(
        val shelf: StockMigrationShelf,
        val groupId: String,
        val line: StockMigrationLine,
    )
}
