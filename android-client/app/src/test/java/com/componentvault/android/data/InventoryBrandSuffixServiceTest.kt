package com.componentvault.android.data

import android.app.Application
import android.content.ContentValues
import android.content.Context
import com.componentvault.android.model.ComponentOfficialMetadata
import com.componentvault.android.model.ComponentRecord
import com.componentvault.android.model.ImportComponentName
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
class InventoryBrandSuffixServiceTest {
    private val context: Application get() = RuntimeEnvironment.getApplication()
    private val now = "2026-12-20T00:00:00.000Z"

    @Test
    fun importComponentNameNormalizesTitleSpecsAndRespectsLengthCap() {
        val resistor = ImportComponentName.suggest(
            category = "贴片电阻",
            packageName = "0603",
            model = "0603WAF1002T5E",
            brand = "UNI-ROYAL",
            parameters = emptyMap(),
            title = "贴片电阻 10KΩ +/-1% 50V",
        )
        assertEquals("10kΩ ±1% 50V 0603 厚声", resistor)

        val switching = ImportComponentName.suggest(
            category = "开关二极管",
            packageName = "SOD-323",
            model = "1N4148WS",
            brand = null,
            parameters = emptyMap(),
            title = "1N4148WS 150 mA 75 V 开关二极管",
        )
        assertEquals("1N4148WS 150mA 75V 开关二极管", switching)

        assertNull(
            ImportComponentName.suggest(
                category = "场效应管",
                packageName = "SOT-23",
                model = "M".repeat(4001),
                brand = null,
                parameters = emptyMap(),
            ),
        )
    }

    @Test
    fun suffixApplyAuditUndoAndConcurrencyConflictProtection() = runBlocking {
        context.deleteDatabase("component-vault.db")
        val prefs = context.getSharedPreferences("brand_suffix_test_prefs", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val helper = InventoryDatabaseHelper(context)
        try {
            val db = helper.writableDatabase
            ensureStorageLocation(db, "BIN-1", now)
            db.insertOrThrow("components", null, ContentValues().apply {
                put("id", "cmp-r1")
                put("sku", "C1001")
                put("name", "10kΩ ±1% 0603")
                put("category", "电阻")
                put("package_name", "0603")
                put("location", "BIN-1")
                put("description", "品牌：UNI-ROYAL")
                put("quantity", 10)
                put("min_stock", 0)
                put("updated_at", now)
                put("deleted", 0)
            })
            db.insertOrThrow("components", null, ContentValues().apply {
                put("id", "cmp-r2")
                put("sku", "C1002")
                put("name", "100nF ±10% 50V 0603 村田")
                put("category", "电容")
                put("package_name", "0603")
                put("location", "BIN-1")
                put("description", "品牌：Murata")
                put("quantity", 5)
                put("min_stock", 0)
                put("updated_at", now)
                put("deleted", 0)
            })

            fun loadAll(): List<ComponentRecord> = db.rawQuery(
                "SELECT id, sku, name, category, package_name, location, COALESCE(description,''), quantity, min_stock, updated_at, deleted FROM components",
                null,
            ).use { c ->
                buildList {
                    while (c.moveToNext()) {
                        add(
                            ComponentRecord(
                                id = c.getString(0), sku = c.getString(1), name = c.getString(2),
                                category = c.getString(3), packageName = c.getString(4), location = c.getString(5),
                                description = c.getString(6), quantity = c.getInt(7), minStock = c.getInt(8),
                                updatedAt = c.getString(9), deleted = c.getInt(10) != 0,
                            ),
                        )
                    }
                }
            }

            val sync = InventorySyncService(context, helper, prefs, Any())
            val catalog = InventoryImportCatalog(context, helper, prefs, sync)
            val service = InventoryBrandSuffixService(helper, { loadAll() }, catalog) { "scope-1" }

            val preview = service.preview(allowLookup = false, mode = WarehouseNamingMode.Suffix)
            val r1 = preview.rows.single { it.component.id == "cmp-r1" }
            val r2 = preview.rows.single { it.component.id == "cmp-r2" }
            assertEquals(BrandSuffixStatus.Ready, r1.status)
            assertEquals("10kΩ ±1% 0603 厚声", r1.suggested)
            assertEquals(BrandSuffixStatus.AlreadyPresent, r2.status)

            val result = service.apply(preview, setOf("cmp-r1"))
            assertEquals(BrandSuffixResult(changed = 1, conflicts = 0), result)

            val updatedName = db.rawQuery("SELECT name FROM components WHERE id = 'cmp-r1'", null).use {
                it.moveToFirst(); it.getString(0)
            }
            assertEquals("10kΩ ±1% 0603 厚声", updatedName)

            val recent = service.recent()
            assertEquals(1, recent.size)
            assertEquals("10kΩ ±1% 0603", recent.single().before)
            assertEquals("10kΩ ±1% 0603 厚声", recent.single().after)

            // Re-applying stale preview detects optimistic concurrency conflict without modifying DB.
            val staleApply = service.apply(preview, setOf("cmp-r1"))
            assertEquals(BrandSuffixResult(changed = 0, conflicts = 1), staleApply)

            assertTrue(service.undo(recent.single()))
            val restoredName = db.rawQuery("SELECT name FROM components WHERE id = 'cmp-r1'", null).use {
                it.moveToFirst(); it.getString(0)
            }
            assertEquals("10kΩ ±1% 0603", restoredName)
            assertFalse(service.undo(recent.single()))
            assertTrue(service.recent().isEmpty())
        } finally {
            helper.close()
        }
    }

    @Test
    fun catalogModePrefersExplicitParametersOverStaleRatingsInExistingName() = runBlocking {
        context.deleteDatabase("component-vault.db")
        val prefs = context.getSharedPreferences("brand_suffix_catalog_prefs", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val helper = InventoryDatabaseHelper(context)
        try {
            val db = helper.writableDatabase
            ensureStorageLocation(db, "BIN-2", now)
            // Name contains a stale voltage rating (30V) while saved official parameter uses English alias (60V).
            db.insertOrThrow("components", null, ContentValues().apply {
                put("id", "cmp-fet")
                put("sku", "C2001")
                put("name", "AO3400A 场效应管 30V 5.8A")
                put("category", "场效应管")
                put("package_name", "SOT-23")
                put("location", "BIN-2")
                put("description", "型号：AO3400A\n参数：Drain to Source Voltage：60V\n参数：Current - Continuous Drain(Id)：5.8A")
                put("quantity", 20)
                put("min_stock", 0)
                put("updated_at", now)
                put("deleted", 0)
            })

            val sync = InventorySyncService(context, helper, prefs, Any())
            val catalog = InventoryImportCatalog(context, helper, prefs, sync)
            val record = ComponentRecord(
                id = "cmp-fet", sku = "C2001", name = "AO3400A 场效应管 30V 5.8A",
                category = "场效应管", packageName = "SOT-23", location = "BIN-2",
                description = "型号：AO3400A\n参数：Drain to Source Voltage：60V\n参数：Current - Continuous Drain(Id)：5.8A",
                quantity = 20, minStock = 0, updatedAt = now, deleted = false,
            )
            val service = InventoryBrandSuffixService(helper, { listOf(record) }, catalog) { "scope-2" }

            val preview = service.preview(allowLookup = false, mode = WarehouseNamingMode.Catalog)
            val row = preview.rows.single()
            assertEquals("AO3400A 场效应管 60V 5.8A", row.suggested)
            assertEquals(BrandSuffixStatus.Ready, row.status)
        } finally {
            helper.close()
        }
    }
}
