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
    // Robolectric includes the method name in its temp path; keep it short for Windows SQLite.
    fun version15UpgradeKeepsRowsAndFilamentPresets() = runBlocking {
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
            assertEquals(22, db.version)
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
            assertEquals(0, dashboard.filamentRecordCount)
            assertEquals(1, dashboard.partsRecordCount)
            assertTrue(dashboard.typedLowStockItems.any { it.id == "legacy-part" && it.inventoryType == "misc" })
        } finally {
            upgradeHelper.close()
        }
    }

    @Test
    fun warehouseUpgradePreservesPhysicalStockForClassifiedAndUnclassifiedComponents() {
        context.deleteDatabase("component-vault.db")
        val original = InventoryDatabaseHelper(context)
        try {
            val db = original.writableDatabase
            db.execSQL("INSERT INTO storage_locations VALUES('A','Drawer A','2026-11-29',0),('B','Drawer B','2026-11-29',0)")
            db.execSQL(
                """INSERT INTO components(id,sku,name,category,package_name,location,quantity,min_stock,updated_at)
                    VALUES ('res','RES','Resistor','电阻','0603','A',17,0,'2026-11-29'),
                           ('unknown','UN','Unknown','未匹配','','B',4,0,'2026-11-29'),
                           ('missing','MS','Missing location','电阻','0603','',3,0,'2026-11-29')
                """.trimIndent(),
            )
            db.execSQL("INSERT INTO component_allocations VALUES('res','A',10),('res','B',7),('unknown','B',4)")
            db.execSQL(
                """INSERT INTO stock_movements(id,component_id,movement_type,quantity,reason,happened_at,updated_at,location_id,destination_location_id)
                    VALUES ('move-res','res','transfer',7,'audit','2026-11-29','2026-11-29','A','B'),
                           ('move-unknown','unknown','transfer',4,'audit','2026-11-29','2026-11-29','A','B')
                """.trimIndent(),
            )
            db.version = 14
        } finally {
            original.close()
        }

        val helper = InventoryDatabaseHelper(context)
        try {
            val db = helper.writableDatabase
            fun rows(sql: String): List<List<String?>> = db.rawQuery(sql, null).use { cursor ->
                buildList {
                    while (cursor.moveToNext()) add(List(cursor.columnCount) { cursor.getString(it) })
                }
            }
            repeat(2) {
                assertEquals(
                    listOf(listOf("missing", "", "3"), listOf("res", "A", "17"), listOf("unknown", "B", "4")),
                    rows("SELECT id,location,quantity FROM components ORDER BY id"),
                )
                assertEquals(
                    listOf(listOf("res", "A", "10"), listOf("res", "B", "7"), listOf("unknown", "B", "4")),
                    rows("SELECT component_id,location_id,quantity FROM component_allocations ORDER BY component_id,location_id"),
                )
                assertEquals(
                    listOf(listOf("A", "Drawer A", "0"), listOf("B", "Drawer B", "0")),
                    rows("SELECT id,name,deleted FROM storage_locations WHERE id IN ('A','B') ORDER BY id"),
                )
                assertEquals(
                    listOf(listOf("move-res", "A", "B", "2026-11-29"), listOf("move-unknown", "A", "B", "2026-11-29")),
                    rows("SELECT id,location_id,destination_location_id,updated_at FROM stock_movements ORDER BY id"),
                )
                assertEquals(
                    listOf(listOf("missing"), listOf("res")),
                    rows("SELECT component_id FROM component_group_assignments WHERE deleted=0 ORDER BY component_id"),
                )
                helper.retireInvalidComponentAssignments(db, "2026-11-30", enqueueChanges = true)
            }
        } finally {
            helper.close()
        }
    }
}
