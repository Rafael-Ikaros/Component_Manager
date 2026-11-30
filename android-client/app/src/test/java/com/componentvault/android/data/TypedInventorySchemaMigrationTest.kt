package com.componentvault.android.data

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlinx.coroutines.runBlocking
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class TypedInventorySchemaMigrationTest {
    private val context: Application get() = RuntimeEnvironment.getApplication()

    @Test
    fun versionFifteenUpgradeAddsMinimumStockAndSeedsFilamentPresetsWithoutLosingExistingRows() = runBlocking {
        context.deleteDatabase("component-vault.db")
        val schemaHelper = InventoryDatabaseHelper(context)
        try {
            val db = schemaHelper.writableDatabase
            db.execSQL(
                """INSERT INTO misc_inventory(
                    id,sku,name,description,image_url,group_id,unit,quantity,min_stock,updated_at,deleted
                ) VALUES('legacy-part','OLD-001','Legacy part',NULL,NULL,NULL,'件',7,0,'2026-11-29T00:00:00Z',0)""".trimIndent(),
            )
            // Recreate the version-15 table shape: that schema predates min_stock.
            db.execSQL(
                """CREATE TABLE misc_inventory_v15 (
                    id TEXT PRIMARY KEY, sku TEXT, name TEXT NOT NULL, description TEXT,
                    image_url TEXT, group_id TEXT, unit TEXT NOT NULL DEFAULT '件',
                    quantity INTEGER NOT NULL DEFAULT 0 CHECK(quantity >= 0),
                    updated_at TEXT NOT NULL, deleted INTEGER NOT NULL DEFAULT 0
                )""".trimIndent(),
            )
            db.execSQL(
                """INSERT INTO misc_inventory_v15(
                    id,sku,name,description,image_url,group_id,unit,quantity,updated_at,deleted
                ) SELECT id,sku,name,description,image_url,group_id,unit,quantity,updated_at,deleted
                  FROM misc_inventory""".trimIndent(),
            )
            db.execSQL("DROP TABLE misc_inventory")
            db.execSQL("ALTER TABLE misc_inventory_v15 RENAME TO misc_inventory")
            db.version = 15
        } finally {
            schemaHelper.close()
        }

        val upgradeHelper = InventoryDatabaseHelper(context)
        try {
            val db = upgradeHelper.writableDatabase
            assertEquals(18, db.version)
            val columns = db.rawQuery("PRAGMA table_info(misc_inventory)", null).use { cursor ->
                buildSet { while (cursor.moveToNext()) add(cursor.getString(cursor.getColumnIndexOrThrow("name"))) }
            }
            assertTrue("min_stock" in columns)
            val presetBrands = WarehouseTreeRepository.parentOptions(db, WarehouseTreeRepository.FILAMENT_ROOT_ID)
                .map { it.second }
            assertEquals(FilamentWarehousePreset.brands.keys.toList(), presetBrands)
            db.execSQL("UPDATE misc_inventory SET min_stock=8 WHERE id='legacy-part'")
            db.rawQuery("SELECT quantity,min_stock FROM misc_inventory WHERE id='legacy-part'", null).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(7, cursor.getInt(0))
                assertEquals(8, cursor.getInt(1))
            }
            // Exercise the exact SQL used by the home low-stock dashboard.
            val dashboard = InventoryRepository(context).loadDashboardSnapshot()
            assertEquals(1, dashboard.lowStockCount)
            assertTrue(dashboard.typedLowStockItems.any { it.id == "legacy-part" && it.inventoryType == "misc" })
        } finally {
            upgradeHelper.close()
        }
    }
}
