package com.componentvault.android.data

import android.app.Application
import android.content.ContentValues
import android.content.Context
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class StockMigrationServiceTest {
    private val context: Application get() = RuntimeEnvironment.getApplication()
    private val now = "2026-12-20T00:00:00Z"

    private fun withService(block: suspend (InventoryDatabaseHelper, StockMigrationService) -> Unit) = runBlocking {
        context.deleteDatabase("component-vault.db")
        val prefs = context.getSharedPreferences("stock_migration_test_prefs", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val helper = InventoryDatabaseHelper(context)
        try {
            val sync = InventorySyncService(context, helper, prefs, Any())
            val catalog = InventoryImportCatalog(context, helper, prefs, sync)
            val writer = InventoryWriteService(context, helper, catalog)
            block(helper, StockMigrationService(context, writer))
        } finally {
            helper.close()
        }
    }

    @Test
    fun shouldOfferUpgradeRequiresPromptAndPhysicalShelfStock() = withService { helper, service ->
        val db = helper.writableDatabase
        db.execSQL("INSERT OR REPLACE INTO stock_migration_prompt(id) VALUES (1)")
        assertFalse(service.shouldOfferUpgrade(), "Prompt without physical shelf stock must not appear")

        ensureStorageLocation(db, "SHELF-A", now)
        db.execSQL("UPDATE storage_locations SET name = 'A 货架' WHERE id = 'SHELF-A'")
        db.insertOrThrow(
            "components",
            null,
            ContentValues().apply {
                put("id", "comp-1")
                put("sku", "BOLT-M3")
                put("name", "M3 螺栓")
                put("category", "紧固件")
                put("package_name", "M3")
                put("location", "SHELF-A")
                put("quantity", 12)
                put("min_stock", 0)
                put("updated_at", now)
                put("deleted", 0)
            },
        )
        setAllocationQuantity(db, "comp-1", "SHELF-A", 12)

        assertTrue(service.shouldOfferUpgrade())
        service.dismissUpgrade()
        assertFalse(service.shouldOfferUpgrade())
    }

    @Test
    fun migrateExtractsLocalPhotoRecordsOutboundLedgerAndMergesDuplicateSku() = withService { helper, service ->
        val db = helper.writableDatabase
        db.execSQL("INSERT OR REPLACE INTO stock_migration_prompt(id) VALUES (1)")
        ensureStorageLocation(db, "SHELF-A", now)
        db.execSQL("UPDATE storage_locations SET name = 'A 货架' WHERE id = 'SHELF-A'")
        ensureStorageLocation(db, "SHELF-B", now)
        db.execSQL("UPDATE storage_locations SET name = 'B 货架' WHERE id = 'SHELF-B'")
        val photoSha = "a".repeat(64)
        val photoMarker = "本地图片：$photoSha.png"

        // Target explicit destination leaf under misc-warehouse-root
        db.insertOrThrow(
            "inventory_groups",
            null,
            ContentValues().apply {
                put("id", "misc-area")
                put("inventory_type", "misc")
                put("parent_id", WarehouseTreeRepository.PARTS_ROOT_ID)
                put("name", "五金件")
                put("source", "custom")
                put("sort_order", 0)
                put("updated_at", now)
                put("deleted", 0)
            },
        )
        db.insertOrThrow(
            "inventory_groups",
            null,
            ContentValues().apply {
                put("id", "misc-leaf-fasteners")
                put("inventory_type", "misc")
                put("parent_id", "misc-area")
                put("name", "螺丝螺母")
                put("source", "custom")
                put("sort_order", 0)
                put("updated_at", now)
                put("deleted", 0)
            },
        )

        // Component split across SHELF-A (8) and SHELF-B (5), with local photo marker in description.
        db.insertOrThrow(
            "components",
            null,
            ContentValues().apply {
                put("id", "comp-multi")
                put("sku", "M3-HEX")
                put("name", "M3 内六角螺丝")
                put("category", "五金")
                put("package_name", "M3")
                put("location", "SHELF-A")
                put("description", "304 不锈钢\n$photoMarker\n盘头")
                put("quantity", 13)
                put("min_stock", 0)
                put("updated_at", now)
                put("deleted", 0)
            },
        )
        setAllocationQuantity(db, "comp-multi", "SHELF-A", 8)
        setAllocationQuantity(db, "comp-multi", "SHELF-B", 5)

        val firstPreview = service.preview()
        val destination = firstPreview.destinations.single { it.id == "misc-leaf-fasteners" }
        val shelfA = firstPreview.shelves.single { it.id == "SHELF-A" }

        // Step 1: Migrate only SHELF-A (8 units) -> component retains 5 units on SHELF-B, part created with photo.
        assertEquals(8L, service.migrate(listOf(shelfA), destination, "分批迁移"))

        var partId = ""
        db.rawQuery("SELECT id, quantity, description, image_url FROM misc_inventory WHERE deleted = 0", null).use { c ->
            assertEquals(1, c.count)
            assertTrue(c.moveToFirst())
            partId = c.getString(0)
            assertEquals(8, c.getInt(1))
            assertEquals("304 不锈钢\n\n盘头", c.getString(2))
            assertEquals(photoMarker, c.getString(3))
        }

        // Component remains active with 5 remaining on SHELF-B, and has an outbound stock_movements entry.
        db.rawQuery("SELECT quantity, deleted FROM components WHERE id = 'comp-multi'", null).use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(5, c.getInt(0))
            assertEquals(0, c.getInt(1))
        }
        db.rawQuery(
            "SELECT movement_type, quantity, location_id, reason, note FROM stock_movements WHERE component_id = 'comp-multi'",
            null,
        ).use { c ->
            assertEquals(1, c.count)
            assertTrue(c.moveToFirst())
            assertEquals("outbound", c.getString(0))
            assertEquals(8, c.getInt(1))
            assertEquals("SHELF-A", c.getString(2))
            assertEquals("分批迁移", c.getString(3))
            assertEquals(partId, c.getString(4))
        }

        // Step 2: Migrate remaining SHELF-B (5 units) into the same destination -> merges into the SAME misc_inventory row!
        val secondPreview = service.preview()
        val shelfB = secondPreview.shelves.single { it.id == "SHELF-B" }
        assertEquals(5L, service.migrate(listOf(shelfB), destination, "二次迁移"))

        db.rawQuery("SELECT id, quantity, image_url FROM misc_inventory WHERE deleted = 0", null).use { c ->
            assertEquals(1, c.count, "Repeated migration of same SKU into same group must merge instead of duplicating")
            assertTrue(c.moveToFirst())
            assertEquals(partId, c.getString(0))
            assertEquals(13, c.getInt(1))
            assertEquals(photoMarker, c.getString(2))
        }
        db.rawQuery("SELECT quantity, deleted FROM components WHERE id = 'comp-multi'", null).use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(0, c.getInt(0))
            assertEquals(1, c.getInt(1))
        }
        db.rawQuery(
            "SELECT COUNT(*) FROM stock_movements WHERE component_id = 'comp-multi' AND movement_type = 'outbound'",
            null,
        ).use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(2, c.getInt(0))
        }
        db.rawQuery("SELECT 1 FROM stock_migration_prompt", null).use { c ->
            assertFalse(c.moveToFirst())
        }
        // Sanity check: description with no photo marker returns null image_url on a separate item.
        db.rawQuery("SELECT image_url FROM misc_inventory WHERE id = ?", arrayOf(partId)).use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(photoMarker, c.getString(0))
        }
        assertNull(db.rawQuery("SELECT id FROM components WHERE deleted = 0", null).use { if (it.moveToFirst()) it.getString(0) else null })
    }
}
