package com.componentvault.android.data

import android.app.Application
import com.componentvault.android.R
import com.componentvault.android.model.AppPreferences
import com.componentvault.android.model.ComponentDraft
import com.componentvault.android.model.MovementEntryDraft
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
class ComponentLocationEditTest {
    private val context: Application get() = RuntimeEnvironment.getApplication()
    private lateinit var repository: InventoryRepository

    @Before
    fun setUp() {
        val helper = InventoryDatabaseHelper(context)
        try {
            context.deleteDatabase(helper.databaseName)
        } finally {
            helper.close()
        }
        repository = InventoryRepository(context)
    }

    @Test
    fun newManualComponentUsesSelectedPhysicalLocationAndRemembersIt() = runBlocking {
        val location = "manual-bin"
        addLocation(location, "Manual bin")
        val result = repository.saveComponent(manualDraft("MANUAL-LOCATION", " $location "), useSelectedLocation = true)

        assertTrue(result.isSuccess, result.message)
        val component = repository.loadComponents().single()
        assertEquals(location, component.location)
        assertEquals(mapOf(location to 10), allocations(component.id))
        assertEquals(location, repository.loadAppPreferences().lastImportLocation)
    }

    @Test
    fun invalidExplicitManualLocationRejectsSaveAndPreservesRememberedLocation() = runBlocking {
        val previousLocation = "previous-bin"
        addLocation(previousLocation, "Previous bin")
        repository.rememberLastImportLocation(previousLocation)
        val result = repository.saveComponent(manualDraft("MANUAL-INVALID", "missing-bin"), useSelectedLocation = true)

        assertFalse(result.isSuccess)
        assertTrue(repository.loadComponents().isEmpty())
        assertEquals(previousLocation, repository.loadAppPreferences().lastImportLocation)
    }

    @Test
    fun directManualSaveUsesActiveLocationAndFallsBackForUnknownLegacyName() = runBlocking {
        val location = "manual-bin"
        addLocation(location, "Manual bin")
        assertTrue(repository.saveComponent(manualDraft("MANUAL-DIRECT", location)).isSuccess)
        assertTrue(repository.saveComponent(manualDraft("MANUAL-LEGACY", "old location name")).isSuccess)

        val components = repository.loadComponents().associateBy { it.sku }
        val direct = components.getValue("MANUAL-DIRECT")
        val legacy = components.getValue("MANUAL-LEGACY")
        assertEquals(location, direct.location)
        assertEquals(mapOf(location to 10), allocations(direct.id))
        assertTrue(legacy.location.isNotBlank() && legacy.location != "old location name")
        assertEquals(mapOf(legacy.location to 10), allocations(legacy.id))
        assertEquals(location, repository.loadAppPreferences().lastImportLocation)
    }

    private fun manualDraft(sku: String, location: String) = ComponentDraft(
        sku = sku, name = "Part", category = "IC", packageName = "SOT-23",
        location = location, description = "", quantity = 10, minStock = 0,
    )

    @Test
    fun changingPackageClassificationKeepsPhysicalAllocationsAndHistory() = runBlocking {
        val draft = ComponentDraft(
            sku = "LOCATION-EDIT", name = "Part", category = "IC", packageName = "SOT-23",
            location = "", description = "", quantity = 10, minStock = 0,
        )
        val created = repository.saveComponent(draft)
        assertTrue(created.isSuccess, created.message)
        val original = repository.loadComponents().single()
        val secondBin = "physical-bin-b"
        splitStock(original.id, original.location, secondBin)
        val current = repository.loadComponents().single()
        val movements = repository.loadMovements()
        val newPackageLocation = "new-package-location"
        addLocation(newPackageLocation, "IC / QFN-32")

        val edited = repository.saveComponent(draft.copy(
            id = current.id,
            packageName = "QFN-32",
            location = newPackageLocation,
            expectedUpdatedAt = current.updatedAt,
        ))

        assertTrue(edited.isSuccess, edited.message)
        val updated = repository.loadComponents().single()
        assertEquals(current.location, updated.location)
        assertEquals(mapOf(original.location to 7, secondBin to 3), allocations(updated.id))
        assertEquals(10, updated.quantity)
        assertEquals("IC", updated.category)
        assertEquals("QFN-32", updated.packageName)
        assertEquals(movements, repository.loadMovements())
    }

    @Test
    fun explicitlyChangingImportLocationMovesAllAllocationsAndKeepsTotal() = runBlocking {
        val draft = ComponentDraft(
            sku = "EXPLICIT-MOVE", name = "Part", category = "IC", packageName = "SOT-23",
            location = "", description = "", quantity = 10, minStock = 0,
        )
        val created = repository.saveComponent(draft)
        assertTrue(created.isSuccess, created.message)
        val original = repository.loadComponents().single()
        val secondBin = "physical-bin-b"
        splitStock(original.id, original.location, secondBin)
        val current = repository.loadComponents().single()
        val destination = "physical-bin-c"
        addLocation(destination, "Bin C")

        val edited = repository.saveImportedComponent(
            draft.copy(id = current.id, location = destination, expectedUpdatedAt = current.updatedAt),
            sourceCandidate = null,
            appPreferences = AppPreferences(),
        )

        assertTrue(edited.isSuccess, edited.message)
        val updated = repository.loadComponents().single()
        assertEquals(destination, updated.location)
        assertEquals(mapOf(original.location to 0, secondBin to 0, destination to 10), allocations(updated.id))
        assertEquals(10, updated.quantity)
    }

    @Test
    fun editingTotalWithoutChangingPackageLeafUpdatesItsAllocation() = runBlocking {
        val draft = ComponentDraft(
            sku = "QUANTITY-EDIT", name = "Part", category = "IC", packageName = "SOT-23",
            location = "", description = "", quantity = 10, minStock = 0,
        )
        val created = repository.saveComponent(draft)
        assertTrue(created.isSuccess, created.message)
        val componentId = requireNotNull(created.entityId)
        val original = repository.loadComponents().single()
        assertTrue(repository.recordMovement(MovementEntryDraft(
            componentId = componentId, movementType = "outbound", quantity = 4,
            reason = "Used four", note = "", locationId = original.location,
        )).isSuccess)
        val current = repository.loadComponents().single()

        val edited = repository.saveComponent(draft.copy(
            id = componentId,
            location = current.location,
            quantity = 12,
            expectedUpdatedAt = current.updatedAt,
        ))

        assertTrue(edited.isSuccess, edited.message)
        assertEquals(12, repository.loadComponents().single { it.id == componentId }.quantity)
        assertEquals(mapOf(current.location to 12), allocations(componentId))
    }

    @Test
    fun staleEditKeepsCurrentQuantityAllocationsAndHistory() = runBlocking {
        val draft = ComponentDraft(
            sku = "STALE", name = "Part", category = "IC", packageName = "SOT-23",
            location = "", description = "", quantity = 10, minStock = 0,
        )
        val created = repository.saveComponent(draft)
        assertTrue(created.isSuccess, created.message)
        val original = repository.loadComponents().single()
        val edit = draft.copy(id = original.id, expectedUpdatedAt = original.updatedAt, name = "New name")
        assertTrue(repository.recordMovement(MovementEntryDraft(
            componentId = original.id, movementType = "outbound", quantity = 2,
            reason = "Used two", note = "", locationId = original.location,
        )).isSuccess)
        val current = repository.loadComponents().single()
        val movements = repository.loadMovements()

        val rejected = repository.saveComponent(edit)
        assertFalse(rejected.isSuccess)
        assertEquals(context.getString(R.string.sync_component_edit_stale), rejected.message)
        assertEquals(current, repository.loadComponents().single())
        assertEquals(8, current.quantity)
        assertEquals(mapOf(original.location to 8), allocations(original.id))
        assertEquals(movements, repository.loadMovements())
    }

    @Test
    fun editsCannotReviveDeletedOrMissingComponentsOrSaveWithoutVersion() = runBlocking {
        val draft = ComponentDraft(
            sku = "DELETED", name = "Part", category = "IC", packageName = "SOT-23",
            location = "", description = "", quantity = 10, minStock = 0,
        )
        val created = repository.saveComponent(draft)
        assertTrue(created.isSuccess, created.message)
        val original = repository.loadComponents().single()
        assertFalse(repository.saveComponent(draft.copy(id = original.id)).isSuccess)
        assertTrue(repository.softDeleteComponent(original.id).isSuccess)
        assertFalse(repository.saveComponent(
            draft.copy(id = original.id, expectedUpdatedAt = original.updatedAt),
        ).isSuccess)
        assertFalse(repository.saveComponent(
            draft.copy(id = "missing", expectedUpdatedAt = original.updatedAt),
        ).isSuccess)
        assertTrue(repository.loadComponents().isEmpty())
    }

    private suspend fun splitStock(componentId: String, source: String, destination: String) {
        addLocation(destination, "Bin B")
        val moved = repository.recordMovement(MovementEntryDraft(
            componentId = componentId, movementType = "transfer", quantity = 3,
            reason = "Move three", note = "", locationId = source, destinationLocationId = destination,
        ))
        assertTrue(moved.isSuccess, moved.message)
    }

    private suspend fun addLocation(id: String, name: String) {
        val result = repository.saveStorageLocation(id, name, StorageLocationSaveIntent.Create)
        assertTrue(result.isSuccess, result.message)
    }

    private fun allocations(componentId: String): Map<String, Int> {
        val helper = InventoryDatabaseHelper(context)
        try {
            return helper.readableDatabase.rawQuery(
                "SELECT location_id, quantity FROM component_allocations WHERE component_id = ?",
                arrayOf(componentId),
            ).use { cursor ->
                buildMap {
                    while (cursor.moveToNext()) put(cursor.getString(0), cursor.getInt(1))
                }
            }
        } finally {
            helper.close()
        }
    }
}
