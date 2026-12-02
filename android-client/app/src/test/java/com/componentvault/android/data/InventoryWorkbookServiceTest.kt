package com.componentvault.android.data

import android.app.Application
import com.componentvault.android.model.StorageLocationSaveIntent
import kotlinx.coroutines.runBlocking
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
class InventoryWorkbookServiceTest {
    private val context: Application get() = RuntimeEnvironment.getApplication()
    private lateinit var repository: InventoryRepository

    @Before fun setUp() = resetRepository()

    private val packageLeafId = "test-package-ic-sot23"

    private fun resetRepository() {
        val helper = InventoryDatabaseHelper(context)
        try { context.deleteDatabase(helper.databaseName) } finally { helper.close() }
        repository = InventoryRepository(context)
        val treeHelper = InventoryDatabaseHelper(context)
        try {
            treeHelper.writableDatabase.apply {
                execSQL(
                    "INSERT OR REPLACE INTO inventory_groups(id,inventory_type,parent_id,name,source,source_key,sort_order,updated_at,deleted) " +
                        "VALUES('lcsc-root-ic','component','lcsc-component-library','IC','custom','ic',0,'2026-11-29T00:00:00Z',0)"
                )
                execSQL(
                    "INSERT INTO inventory_groups(id,inventory_type,parent_id,name,source,source_key,sort_order,updated_at,deleted) " +
                        "VALUES(?,'component','lcsc-root-ic','SOT-23','custom','package:SOT-23',0,'2026-11-29T00:00:00Z',0)",
                    arrayOf(packageLeafId),
                )
                // The resolver consumes the package-leaf mirror in storage_locations.
                // Database normalization ran before this test fixture was inserted.
                execSQL(
                    "INSERT INTO storage_locations(id,name,updated_at,deleted) VALUES(?,?,?,0)",
                    arrayOf(packageLeafId, "IC / SOT-23", "2026-11-29T00:00:00Z"),
                )
            }
        } finally {
            treeHelper.close()
        }
    }

    private fun workbook() = InventoryWorkbook(
        source = WorkbookSource.ComponentVault,
        components = listOf(WorkbookComponent("backup-part", "TEST-BACKUP", "Backup part", "IC", "SOT-23", "backup-bin", "", 4, 1, "2026-10-18T00:00:00.000Z", false, null)),
        locations = listOf(WorkbookLocation("backup-bin", "Backup shelf", "2026-10-18T00:00:00.000Z", false)),
        allocations = listOf(WorkbookAllocation("backup-part", "backup-bin", 4)),
        movements = listOf(WorkbookMovement("backup-movement", "backup-part", "inbound", 4, "Initial", "", "2026-10-18T00:00:00.000Z", "2026-10-18T00:00:00.000Z", false, "backup-bin", null)),
        fingerprint = "",
        warnings = emptyList(),
    )

    @Test fun restorePreservesTablesAndRejectsReplay() = runBlocking {
        val source = workbook()
        val preview = repository.previewInventoryWorkbook(InventoryWorkbookWriter.write(source))
        assertEquals(1, preview.newComponentCount)
        assertEquals(1, preview.newLocationCount)
        val restored = repository.restoreInventoryWorkbook(preview)
        assertTrue(restored.isSuccess, restored.message)
        val exported = InventoryWorkbookCodec.parse(repository.exportInventoryWorkbook())
        assertEquals("backup-part", exported.components.single().id)
        assertEquals(4, exported.components.single().quantity)
        assertEquals("backup-bin", exported.components.single().location)
        assertEquals(listOf(WorkbookAllocation("backup-part", "backup-bin", 4)), exported.allocations)
        assertEquals("backup-part", exported.movements.single().componentId)
        assertEquals("backup-bin", exported.movements.single().locationId)
        assertTrue(exported.locations.any { it.id == packageLeafId && it.name == "IC / SOT-23" })
        assertTrue(exported.locations.any { it.name == "Backup shelf" && it.id == "backup-bin" })
        assertFalse(repository.restoreInventoryWorkbook(preview).isSuccess)
        assertEquals(4, repository.loadComponents().single().quantity)
        assertEquals(1, repository.loadMovements().size)
    }

    @Test fun restoreCreatesMissingCategoryAndPackageAndAssignsImportedStock() = runBlocking {
        val source = workbook().copy(
            components = listOf(workbook().components.single().copy(
                id = "auto-location-component",
                sku = "AUTO-LOCATION-001",
                category = "自定义射频模块",
                packageName = "QFN-48",
                location = "retired-legacy-bin",
            )),
            allocations = listOf(WorkbookAllocation("auto-location-component", "backup-bin", 4)),
            movements = emptyList(),
        )
        val preview = repository.previewInventoryWorkbook(InventoryWorkbookWriter.write(source))
        val restored = repository.restoreInventoryWorkbook(preview)
        assertTrue(restored.isSuccess, restored.message)

        val component = repository.loadComponents().single { it.id == "auto-location-component" }
        assertTrue(component.location.isNotBlank())
        val assignmentHelper = InventoryDatabaseHelper(context)
        val assignment = try {
            assignmentHelper.readableDatabase.rawQuery(
                "SELECT group_id FROM component_group_assignments WHERE component_id=? AND deleted=0",
                arrayOf(component.id),
            ).use { cursor -> assertTrue(cursor.moveToFirst()); cursor.getString(0) }
        } finally {
            assignmentHelper.close()
        }
        assertEquals("retired-legacy-bin", component.location)
        val helper = InventoryDatabaseHelper(context)
        try {
            // Component package leaves use inventory_type='component'. The shared
            // groupPath helper is intentionally for typed misc inventory and must not
            // be used to validate this separate component warehouse tree.
            val path = helper.readableDatabase.rawQuery(
                "SELECT kind.name,package.name FROM inventory_groups package " +
                    "JOIN inventory_groups kind ON kind.id=package.parent_id AND kind.deleted=0 " +
                    "WHERE package.id=? AND package.deleted=0 AND package.inventory_type='component' " +
                    "AND kind.inventory_type='component' AND kind.parent_id=?",
                arrayOf(assignment, WarehouseTreeRepository.COMPONENT_ROOT_ID),
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                cursor.getString(0) to cursor.getString(1)
            }
            assertEquals("自定义射频模块", path.first)
            assertEquals("QFN-48", path.second)
            assertTrue(helper.readableDatabase.rawQuery(
                "SELECT 1 FROM storage_locations WHERE id=? AND deleted=0",
                arrayOf(assignment),
            ).use { it.moveToFirst() })
            assertEquals(4, allocationQuantity(helper.readableDatabase, component.id, "backup-bin"))
            verifyAllocationTotal(helper.readableDatabase, component.id, component.quantity)
        } finally {
            helper.close()
        }
    }

    @Test fun exportAndRestorePreserveSqlNullAndOriginalVersions() = runBlocking {
        val backup = workbook()
        val original = backup.copy(
            components = backup.components.map { it.copy(baseUpdatedAt = it.updatedAt, inventoryUnitCost = "1.25") },
            movements = backup.movements.map { it.copy(purchaseAmount = "5", costAmount = "5") },
        )
        val initial = repository.restoreInventoryWorkbook(
            repository.previewInventoryWorkbook(InventoryWorkbookWriter.write(original)),
        )
        assertTrue(initial.isSuccess, initial.message)

        val helper = InventoryDatabaseHelper(context)
        try {
            helper.writableDatabase.execSQL("UPDATE components SET description = NULL")
            helper.writableDatabase.execSQL("UPDATE stock_movements SET note = NULL")
        } finally {
            helper.close()
        }
        val exported = repository.exportInventoryWorkbook()
        val parsed = InventoryWorkbookCodec.parse(exported)
        val expectedComponents = parsed.components.map { it.copy(description = null) }
        val expectedMovements = parsed.movements.map { it.copy(note = null) }
        assertEquals(expectedComponents, parsed.components)
        assertEquals(expectedMovements, parsed.movements)

        resetRepository()
        val restored = repository.restoreInventoryWorkbook(repository.previewInventoryWorkbook(exported))
        assertTrue(restored.isSuccess, restored.message)
        val roundTrip = InventoryWorkbookCodec.parse(repository.exportInventoryWorkbook())
        assertEquals(expectedComponents, roundTrip.components)
        assertEquals(expectedMovements, roundTrip.movements)
        assertEquals(listOf(WorkbookAllocation("backup-part", "backup-bin", 4)), roundTrip.allocations)
        assertTrue(roundTrip.locations.any { it.name == "Backup shelf" && it.id == "backup-bin" })
    }

    @Test fun restoreRejectsAnInactivePhysicalAllocationWithoutChangingStock() = runBlocking {
        assertTrue(repository.saveStorageLocation("backup-bin", "Backup shelf", StorageLocationSaveIntent.Create).isSuccess)
        val preview = repository.previewInventoryWorkbook(InventoryWorkbookWriter.write(workbook()))
        assertTrue(repository.deleteStorageLocation("backup-bin").isSuccess)
        val restored = repository.restoreInventoryWorkbook(preview)
        assertFalse(restored.isSuccess)
        assertTrue(restored.message.contains("backup-bin"))
        assertTrue(repository.loadComponents().isEmpty())
        assertTrue(repository.loadStorageLocations().none { it.id == "backup-bin" })
    }

    @Test fun restorePreservesDistinctTransferEndpoints() = runBlocking {
        val source = workbook()
        val transfer = source.movements.single().copy(type = "transfer", quantity = 2, destinationLocationId = "other-bin")
        val withTransfer = source.copy(
            locations = source.locations + source.locations.single().copy(id = "other-bin", name = "Other shelf"),
            allocations = listOf(
                WorkbookAllocation("backup-part", "backup-bin", 2), WorkbookAllocation("backup-part", "other-bin", 2),
            ),
            movements = listOf(transfer),
        )
        val restored = repository.restoreInventoryWorkbook(repository.previewInventoryWorkbook(InventoryWorkbookWriter.write(withTransfer)))
        assertTrue(restored.isSuccess, restored.message)
        val roundTrip = InventoryWorkbookCodec.parse(repository.exportInventoryWorkbook())
        assertEquals(withTransfer.allocations, roundTrip.allocations)
        assertEquals(listOf(transfer), roundTrip.movements)
    }

}
