package com.componentvault.android.data

import android.app.Application
import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import com.componentvault.android.model.StorageLocationRecord
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class WarehouseTreeRepositoryTest {
    private val context: Application get() = RuntimeEnvironment.getApplication()
    private lateinit var helper: InventoryDatabaseHelper
    private lateinit var db: SQLiteDatabase

    @Before
    fun setUp() {
        helper = InventoryDatabaseHelper(context)
        context.deleteDatabase(helper.databaseName)
        helper.close()
        helper = InventoryDatabaseHelper(context)
        db = helper.writableDatabase
        insertGroup("parts-kind", "misc", WarehouseTreeRepository.PARTS_ROOT_ID, "连接器")
        insertGroup("parts-leaf", "misc", "parts-kind", "USB-C")
        insertGroup("filament-brand", "misc", WarehouseTreeRepository.FILAMENT_ROOT_ID, "Polymaker")
        insertGroup("filament-material", "misc", "filament-brand", "PLA")
        insertGroup("resistor-package", "component", "lcsc-root-resistor", "0603")
        db.insertOrThrow("storage_locations", null, ContentValues().apply {
            put("id", "resistor-package")
            put("name", "电阻 / 0603")
            put("updated_at", "2026-11-29T00:00:00Z")
            put("deleted", 0)
        })
        db.insertOrThrow("components", null, ContentValues().apply {
            put("id", "component-1")
            put("sku", "C123456")
            put("name", "Test resistor")
            put("category", "电阻")
            put("package_name", "0603")
            put("location", "resistor-package")
            put("description", "")
            put("quantity", 5)
            put("min_stock", 0)
            put("updated_at", "2026-11-29T00:00:00Z")
            put("deleted", 0)
        })
        db.insertOrThrow("component_group_assignments", null, ContentValues().apply {
            put("component_id", "component-1")
            put("group_id", "resistor-package")
            put("classification_method", "automatic")
            put("confidence", 100)
            put("updated_at", "2026-11-29T00:00:00Z")
            put("deleted", 0)
        })
    }

    @After
    fun tearDown() = helper.close()

    @Test
    fun typedInventoryOnlyAllowsConfiguredSecondLevelNodes() {
        assertTrue(WarehouseTreeRepository.isSelectableLeaf(db, WarehouseTreeRepository.PARTS_ROOT_ID, "parts-leaf"))
        assertFalse(WarehouseTreeRepository.isSelectableLeaf(db, WarehouseTreeRepository.PARTS_ROOT_ID, "parts-kind"))
        assertFalse(WarehouseTreeRepository.isSelectableLeaf(db, WarehouseTreeRepository.FILAMENT_ROOT_ID, "parts-leaf"))
        assertTrue(WarehouseTreeRepository.isSelectableLeaf(db, WarehouseTreeRepository.FILAMENT_ROOT_ID, "filament-material"))
    }

    @Test
    fun partOptionsExposeTheCurrentTwoLevelWarehousePath() {
        val option = WarehouseTreeRepository.options(db, WarehouseTreeRepository.PARTS_ROOT_ID).single()
        assertEquals("parts-leaf", option.id)
        assertEquals("连接器", option.firstLevelName)
        assertEquals("USB-C", option.leafName)
        assertEquals("零件仓库 / 连接器 / USB-C", option.path)
    }

    @Test
    fun componentFiltersAndAutomaticLocationUseOnlyCurrentKindPackageLeaves() {
        val snapshot = WarehouseTreeRepository.componentFilterSnapshot(db)
        assertTrue("电阻" in snapshot.categories)
        assertEquals("电阻", snapshot.categoryByComponentId["component-1"])
        assertTrue("resistor-package" in snapshot.packageLeafIds)
        assertEquals(
            "resistor-package",
            WarehouseTreeRepository.resolveComponentLocation(
                "电阻", "0603",
                listOf(StorageLocationRecord("resistor-package", "电阻 / 0603", "2026-11-29T00:00:00Z")),
            ),
        )
        assertEquals(null, WarehouseTreeRepository.resolveComponentLocation(
            "电阻", "0805",
            listOf(StorageLocationRecord("resistor-package", "电阻 / 0603", "2026-11-29T00:00:00Z")),
        ))
    }

    @Test
    fun customComponentKindUsesItsExistingPackageLeafWithoutFallingBackToOther() {
        insertGroup("custom-component-kind", "component", WarehouseTreeRepository.COMPONENT_ROOT_ID, "自定义电源模块")
        insertGroup("custom-component-package", "component", "custom-component-kind", "BGA-64")
        db.insertOrThrow("storage_locations", null, ContentValues().apply {
            put("id", "custom-component-package")
            put("name", "自定义电源模块 / BGA-64")
            put("updated_at", "2026-11-29T00:00:00Z")
            put("deleted", 0)
        })
        db.insertOrThrow("components", null, ContentValues().apply {
            put("id", "custom-component-1")
            put("sku", "CUSTOM-001")
            put("name", "Custom power module")
            put("category", "自定义电源模块")
            put("package_name", "BGA-64")
            put("location", "")
            put("description", "")
            put("quantity", 2)
            put("min_stock", 0)
            put("updated_at", "2026-11-29T00:00:00Z")
            put("deleted", 0)
        })

        assertEquals(1, InventoryClassificationService.classifyUnassigned(db, listOf("custom-component-1")))
        val assigned = db.rawQuery(
            "SELECT group_id FROM component_group_assignments WHERE component_id='custom-component-1' AND deleted=0",
            null,
        ).use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        assertEquals("custom-component-package", assigned)
    }

    private fun insertGroup(id: String, type: String, parent: String, name: String) {
        db.insertOrThrow("inventory_groups", null, ContentValues().apply {
            put("id", id)
            put("inventory_type", type)
            put("parent_id", parent)
            put("name", name)
            put("source", "custom")
            put("sort_order", 0)
            put("updated_at", "2026-11-29T00:00:00Z")
            put("deleted", 0)
        })
    }
}
