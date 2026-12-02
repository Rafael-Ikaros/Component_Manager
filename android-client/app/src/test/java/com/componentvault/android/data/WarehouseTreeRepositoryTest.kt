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
    private lateinit var filamentMaterialId: String

    @Before
    fun setUp() {
        helper = InventoryDatabaseHelper(context)
        context.deleteDatabase(helper.databaseName)
        helper.close()
        helper = InventoryDatabaseHelper(context)
        db = helper.writableDatabase
        insertGroup("parts-kind", "misc", WarehouseTreeRepository.PARTS_ROOT_ID, "连接器")
        insertGroup("parts-leaf", "misc", "parts-kind", "USB-C")
        val polymakerBrandId = WarehouseTreeRepository.parentOptions(db, WarehouseTreeRepository.FILAMENT_ROOT_ID)
            .single { it.second == "Polymaker" }.first
        filamentMaterialId = WarehouseTreeRepository.options(db, WarehouseTreeRepository.FILAMENT_ROOT_ID)
            .single { it.parentId == polymakerBrandId && it.leafName == "PLA" }.id
        insertGroup("resistor-kind", "component", WarehouseTreeRepository.COMPONENT_ROOT_ID, "电阻")
        insertGroup("resistor-package", "component", "resistor-kind", "0603")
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
        assertTrue(WarehouseTreeRepository.isSelectableLeaf(db, WarehouseTreeRepository.FILAMENT_ROOT_ID, filamentMaterialId))
    }

    @Test
    fun parentOptionsReturnOnlyTheFirstLevelNodesForEachTypedWarehouse() {
        assertEquals(
            listOf("连接器"),
            WarehouseTreeRepository.parentOptions(db, WarehouseTreeRepository.PARTS_ROOT_ID).map { it.second },
        )
        val filamentBrands = WarehouseTreeRepository.parentOptions(db, WarehouseTreeRepository.FILAMENT_ROOT_ID).map { it.second }
        assertEquals(FilamentWarehousePreset.brands.keys.toList(), filamentBrands)
        assertEquals(1, filamentBrands.count { it == "Polymaker" })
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

    @Test
    fun missingComponentKindAndPackageAreCreatedAutomatically() {
        val locationId = WarehouseTreeRepository.ensureComponentPackageLeaf(
            db = db,
            category = "自定义射频模块",
            packageName = "QFN-48",
            now = "2026-11-29T00:01:00Z",
            enqueueChanges = false,
        )
        val kindId = db.rawQuery(
            "SELECT id FROM inventory_groups WHERE parent_id=? AND name=? AND deleted=0",
            arrayOf(WarehouseTreeRepository.COMPONENT_ROOT_ID, "自定义射频模块"),
        ).use { cursor -> assertTrue(cursor.moveToFirst()); cursor.getString(0) }
        val leaf = db.rawQuery(
            "SELECT parent_id,name FROM inventory_groups WHERE id=? AND deleted=0",
            arrayOf(locationId),
        ).use { cursor -> assertTrue(cursor.moveToFirst()); cursor.getString(0) to cursor.getString(1) }
        assertEquals(kindId, leaf.first)
        assertEquals("QFN-48", leaf.second)
        assertEquals(
            "自定义射频模块 / QFN-48",
            db.rawQuery("SELECT name FROM storage_locations WHERE id=? AND deleted=0", arrayOf(locationId))
                .use { cursor -> assertTrue(cursor.moveToFirst()); cursor.getString(0) },
        )
        assertTrue(WarehouseTreeRepository.componentFilterSnapshot(db).packageLeafIds.contains(locationId))
    }

    @Test
    fun standardComponentKindsAreMatchedWithoutCaseSensitivity() {
        val icLocation = WarehouseTreeRepository.ensureComponentPackageLeaf(
            db = db,
            category = "IC",
            packageName = "QFN-32",
            now = "2026-11-29T00:03:00Z",
            enqueueChanges = false,
        )
        val capacitorLocation = WarehouseTreeRepository.ensureComponentPackageLeaf(
            db = db,
            category = "Capacitor",
            packageName = "0603",
            now = "2026-11-29T00:03:00Z",
            enqueueChanges = false,
        )
        val parents = db.rawQuery(
            "SELECT id FROM inventory_groups WHERE id IN (?,?) ORDER BY id",
            arrayOf("lcsc-root-ic", "lcsc-root-capacitor"),
        ).use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.getString(0)) } }
        assertEquals(listOf("lcsc-root-capacitor", "lcsc-root-ic"), parents)
        assertTrue(WarehouseTreeRepository.componentFilterSnapshot(db).packageLeafIds.containsAll(
            listOf(icLocation, capacitorLocation),
        ))
    }

    @Test
    fun typedInventoryCanCreateIndependentParentAndLeafCategories() {
        val brand = WarehouseTreeRepository.createMiscGroup(
            db, WarehouseTreeRepository.FILAMENT_ROOT_ID, WarehouseTreeRepository.FILAMENT_ROOT_ID, "Bambu Lab",
        )
        val material = WarehouseTreeRepository.createMiscGroup(
            db, WarehouseTreeRepository.FILAMENT_ROOT_ID, brand, "PLA Basic",
        )
        val partType = WarehouseTreeRepository.createMiscGroup(
            db, WarehouseTreeRepository.PARTS_ROOT_ID, WarehouseTreeRepository.PARTS_ROOT_ID, "连接器",
        )
        val partLeaf = WarehouseTreeRepository.createMiscGroup(
            db, WarehouseTreeRepository.PARTS_ROOT_ID, partType, "USB-C",
        )
        assertTrue(WarehouseTreeRepository.isSelectableLeaf(db, WarehouseTreeRepository.FILAMENT_ROOT_ID, material))
        assertTrue(WarehouseTreeRepository.isSelectableLeaf(db, WarehouseTreeRepository.PARTS_ROOT_ID, partLeaf))
        assertFalse(WarehouseTreeRepository.isSelectableLeaf(db, WarehouseTreeRepository.FILAMENT_ROOT_ID, partLeaf))
        assertFalse(WarehouseTreeRepository.isSelectableLeaf(db, WarehouseTreeRepository.PARTS_ROOT_ID, material))
    }

    @Test
    fun newDatabaseSeedsPresetFilamentBranchesAndKeepsOtherWarehousesEmpty() {
        helper.close()
        context.deleteDatabase(helper.databaseName)
        helper = InventoryDatabaseHelper(context)
        db = helper.writableDatabase
        val roots = listOf(
            WarehouseTreeRepository.COMPONENT_ROOT_ID,
            WarehouseTreeRepository.FILAMENT_ROOT_ID,
            WarehouseTreeRepository.PARTS_ROOT_ID,
        )
        val actualRoots = db.rawQuery(
            "SELECT id FROM inventory_groups WHERE parent_id IS NULL AND deleted=0 ORDER BY id",
            null,
        ).use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.getString(0)) } }
        assertEquals(roots.sorted(), actualRoots.sorted())
        roots.forEach { rootId ->
            val children = db.rawQuery(
                "SELECT COUNT(*) FROM inventory_groups WHERE parent_id=? AND deleted=0",
                arrayOf(rootId),
            ).use { cursor -> assertTrue(cursor.moveToFirst()); cursor.getInt(0) }
            if (rootId == WarehouseTreeRepository.FILAMENT_ROOT_ID) {
                assertEquals(FilamentWarehousePreset.brands.size, children, "Filament root should contain preset brands")
                FilamentWarehousePreset.brands.forEach { (brand, materials) ->
                    val brandId = WarehouseTreeRepository.parentOptions(db, rootId).single { it.second == brand }.first
                    val actualMaterials = WarehouseTreeRepository.options(db, rootId)
                        .filter { it.parentId == brandId }.map { it.leafName }
                    assertEquals(materials, actualMaterials, "Unexpected preset materials for $brand")
                }
            } else {
                assertEquals(0, children, "Root $rootId should start empty")
            }
        }
    }

    @Test
    fun v17MigrationMergesExistingCustomBrandIntoThePresetWithoutDuplicateNames() {
        insertGroup("legacy-polymaker-brand", "misc", WarehouseTreeRepository.FILAMENT_ROOT_ID, "Polymaker")
        insertGroup("legacy-polymaker-pla", "misc", "legacy-polymaker-brand", "PLA")
        db.insertOrThrow("filament_inventory", null, ContentValues().apply {
            put("id", "legacy-polymaker-spool")
            put("material", "PLA")
            put("brand", "Polymaker")
            put("color_name", "White")
            put("diameter_mm", "1.75")
            put("initial_weight_g", "1000")
            put("remaining_weight_g", "620")
            put("group_id", "legacy-polymaker-pla")
            put("updated_at", "2026-11-30T00:00:00Z")
            put("deleted", 0)
        })

        helper.onUpgrade(db, 17, 18)

        val brands = WarehouseTreeRepository.parentOptions(db, WarehouseTreeRepository.FILAMENT_ROOT_ID)
        assertEquals(1, brands.count { it.second.equals("Polymaker", ignoreCase = true) })
        val polymakerBrandId = brands.single { it.second.equals("Polymaker", ignoreCase = true) }.first
        assertEquals(1, WarehouseTreeRepository.options(db, WarehouseTreeRepository.FILAMENT_ROOT_ID)
            .count { it.parentId == polymakerBrandId && it.leafName.equals("PLA", ignoreCase = true) })
        val legacyRows = db.rawQuery(
            "SELECT deleted FROM inventory_groups WHERE id IN ('legacy-polymaker-brand','legacy-polymaker-pla') ORDER BY id",
            null,
        ).use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.getInt(0)) } }
        assertEquals(listOf(1, 1), legacyRows)
        val canonicalMaterialId = WarehouseTreeRepository.options(db, WarehouseTreeRepository.FILAMENT_ROOT_ID)
            .single { it.parentId == polymakerBrandId && it.leafName == "PLA" }.id
        db.rawQuery(
            "SELECT group_id,remaining_weight_g FROM filament_inventory WHERE id='legacy-polymaker-spool' AND deleted=0",
            null,
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(canonicalMaterialId, cursor.getString(0))
            assertEquals("620", cursor.getString(1))
        }
    }

    @Test
    fun versionFifteenMigrationRebuildsUsedKindsAndPreservesPhysicalInventory() {
        val now = "2026-11-29T00:02:00Z"
        // v14's tree normalization marked former built-in kinds as custom while
        // retaining their stable default source keys.
        listOf("ic" to "集成电路", "resistor" to "电阻").forEachIndexed { index, (key, label) ->
            db.insertOrThrow("inventory_groups", null, ContentValues().apply {
                put("id", "lcsc-root-$key")
                put("inventory_type", "component")
                put("parent_id", WarehouseTreeRepository.COMPONENT_ROOT_ID)
                put("name", label)
                put("source", "custom")
                put("source_key", key)
                put("sort_order", index)
                put("updated_at", now)
                put("deleted", 0)
            })
        }
        db.insertOrThrow("inventory_groups", null, ContentValues().apply {
            put("id", "custom-renamed-resistor-kind")
            put("inventory_type", "component")
            put("parent_id", WarehouseTreeRepository.COMPONENT_ROOT_ID)
            put("name", "精密电阻")
            put("source", "custom")
            put("source_key", "resistor")
            put("sort_order", 3)
            put("updated_at", now)
            put("deleted", 0)
        })
        db.insertOrThrow("inventory_groups", null, ContentValues().apply {
            put("id", "legacy-ic-package")
            put("inventory_type", "component")
            put("parent_id", "lcsc-root-ic")
            put("name", "SOT-23")
            put("source", "custom")
            put("source_key", "package:SOT-23")
            put("sort_order", 0)
            put("updated_at", now)
            put("deleted", 0)
        })
        db.insertOrThrow("inventory_groups", null, ContentValues().apply {
            put("id", "legacy-resistor-package")
            put("inventory_type", "component")
            put("parent_id", "lcsc-root-resistor")
            put("name", "0805")
            put("source", "custom")
            put("source_key", "package:0805")
            put("sort_order", 0)
            put("updated_at", now)
            put("deleted", 0)
        })
        listOf("legacy-ic-package" to "集成电路 / SOT-23", "legacy-resistor-package" to "电阻 / 0805").forEach { (id, label) ->
            db.insertOrThrow("storage_locations", null, ContentValues().apply {
                put("id", id); put("name", label); put("updated_at", now); put("deleted", 0)
            })
        }
        db.insertOrThrow("components", null, ContentValues().apply {
            put("id", "legacy-ic-component"); put("sku", "MIGRATION-IC-001")
            put("name", "Legacy IC"); put("category", "IC"); put("package_name", "SOT-23")
            put("location", "legacy-ic-package"); put("description", "Keep stock")
            put("quantity", 7); put("min_stock", 1); put("updated_at", now); put("deleted", 0)
        })
        db.insertOrThrow("component_allocations", null, ContentValues().apply {
            put("component_id", "legacy-ic-component"); put("location_id", "legacy-ic-package"); put("quantity", 7)
        })
        db.insertOrThrow("component_group_assignments", null, ContentValues().apply {
            put("component_id", "legacy-ic-component"); put("group_id", "legacy-ic-package")
            put("classification_method", "automatic"); put("confidence", 100); put("updated_at", now); put("deleted", 0)
        })

        db.execSQL(
            """
            INSERT INTO stock_movements(id,component_id,movement_type,quantity,reason,happened_at,updated_at,location_id,destination_location_id)
            VALUES('legacy-move','legacy-ic-component','transfer',2,'Physical transfer',?,?,'legacy-resistor-package','legacy-ic-package')
            """.trimIndent(),
            arrayOf(now, now),
        )

        helper.onUpgrade(db, 14, 15)

        val activeIcKind = db.rawQuery(
            "SELECT name,source_key FROM inventory_groups WHERE id='lcsc-root-ic' AND deleted=0",
            null,
        ).use { cursor -> assertTrue(cursor.moveToFirst()); cursor.getString(0) to cursor.getString(1) }
        assertEquals("IC", activeIcKind.first)
        assertEquals("ic", activeIcKind.second)
        assertEquals(1, db.rawQuery(
            "SELECT deleted FROM inventory_groups WHERE id='legacy-ic-package'",
            null,
        ).use { cursor -> assertTrue(cursor.moveToFirst()); cursor.getInt(0) })
        assertEquals(1, db.rawQuery(
            "SELECT deleted FROM inventory_groups WHERE id='lcsc-root-resistor'",
            null,
        ).use { cursor -> assertTrue(cursor.moveToFirst()); cursor.getInt(0) })
        assertEquals(0, db.rawQuery(
            "SELECT deleted FROM inventory_groups WHERE id='custom-renamed-resistor-kind'",
            null,
        ).use { cursor -> assertTrue(cursor.moveToFirst()); cursor.getInt(0) })

        val newLeafId = db.rawQuery(
            "SELECT id FROM inventory_groups WHERE parent_id='lcsc-root-ic' AND name='SOT-23' AND deleted=0",
            null,
        ).use { cursor -> assertTrue(cursor.moveToFirst()); cursor.getString(0) }
        assertTrue(newLeafId != "legacy-ic-package")
        assertEquals("legacy-ic-package", db.rawQuery(
            "SELECT location FROM components WHERE id='legacy-ic-component'",
            null,
        ).use { cursor -> assertTrue(cursor.moveToFirst()); cursor.getString(0) })
        assertEquals(newLeafId, db.rawQuery(
            "SELECT group_id FROM component_group_assignments WHERE component_id='legacy-ic-component' AND deleted=0",
            null,
        ).use { cursor -> assertTrue(cursor.moveToFirst()); cursor.getString(0) })
        assertEquals(mapOf("legacy-ic-package" to 7), db.rawQuery(
            "SELECT location_id,quantity FROM component_allocations WHERE component_id='legacy-ic-component'",
            null,
        ).use { cursor -> buildMap { while (cursor.moveToNext()) put(cursor.getString(0), cursor.getInt(1)) } })
        assertEquals(mapOf("legacy-ic-package" to 0, "legacy-resistor-package" to 0), db.rawQuery(
            "SELECT id,deleted FROM storage_locations WHERE id IN ('legacy-ic-package','legacy-resistor-package')",
            null,
        ).use { cursor -> buildMap { while (cursor.moveToNext()) put(cursor.getString(0), cursor.getInt(1)) } })
        assertEquals(listOf("legacy-resistor-package", "legacy-ic-package", now), db.rawQuery(
            "SELECT location_id,destination_location_id,updated_at FROM stock_movements WHERE id='legacy-move'",
            null,
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            listOf(cursor.getString(0), cursor.getString(1), cursor.getString(2))
        })
        assertEquals(7, db.rawQuery(
            "SELECT quantity FROM components WHERE id='legacy-ic-component'",
            null,
        ).use { cursor -> assertTrue(cursor.moveToFirst()); cursor.getInt(0) })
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
