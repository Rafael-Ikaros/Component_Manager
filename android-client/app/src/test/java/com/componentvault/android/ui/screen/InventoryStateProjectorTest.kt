package com.componentvault.android.ui.screen

import com.componentvault.android.model.ComponentRecord
import com.componentvault.android.data.WarehouseTreeRepository
import com.componentvault.android.model.ComponentAllocationRecord
import com.componentvault.android.model.InventoryFiltersUiState
import com.componentvault.android.model.InventoryStockFilter
import com.componentvault.android.model.StorageLocationRecord
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class InventoryStateProjectorTest {
    private val stocked = ComponentRecord(
        id = "stocked", sku = "C1", name = "Stocked", category = "IC",
        packageName = "SOT-23", location = "A", description = "", quantity = 8,
        minStock = 1, updatedAt = "2026-10-18", deleted = false,
    )
    private val low = stocked.copy(id = "low", sku = "C2", name = "Low", quantity = 1)

    @Test
    fun savedComponentCanBeRevealedWhenCurrentFiltersHideIt() {
        val projector = InventoryStateProjector(
            components = listOf(stocked, low), movements = emptyList(),
            issuedQuantities = mapOf(stocked.id to 3L), locations = emptyList(),
            allocations = emptyList(),
        )
        val lowStockOnly = InventoryFiltersUiState(stockFilter = InventoryStockFilter.LowStock)
        val hidden = projector.inventory(lowStockOnly, stocked.id)
        assertEquals(listOf(low.id), hidden.list.items.map { it.id })
        assertNull(hidden.list.selectedComponentId)

        val revealedFilters = projector.filtersRevealing(stocked.id, lowStockOnly)
        val revealed = projector.inventory(revealedFilters, stocked.id)
        assertEquals(InventoryStockFilter.All, revealedFilters.stockFilter)
        assertEquals(stocked.id, revealed.list.selectedComponentId)
        assertEquals(3L, revealed.detail.issuedQuantity)
    }

    @Test
    fun locationFilterIncludesStockInSecondaryAllocationAndEmptyLocationsRemainSelectable() {
        val projector = InventoryStateProjector(
            components = listOf(stocked, low), movements = emptyList(),
            issuedQuantities = emptyMap(),
            locations = listOf(
                StorageLocationRecord("A", "Drawer A", "2026-10-18"),
                StorageLocationRecord("B", "Drawer B", "2026-10-18"),
                StorageLocationRecord("C", "Empty drawer", "2026-10-18"),
            ),
            allocations = listOf(
                ComponentAllocationRecord("stocked", "B", "Drawer B", 5),
                ComponentAllocationRecord("stocked", "A", "Drawer A", 3),
                ComponentAllocationRecord("stocked", "C", "Empty drawer", 0),
                ComponentAllocationRecord("low", "A", "Drawer A", 1),
            ),
        )

        val row = projector.inventory(InventoryFiltersUiState(locationId = "B"), null).list.items.single()
        assertEquals("stocked", row.id)
        assertEquals(listOf("A", "B"), row.inStockLocationIds)
        assertEquals(emptyList(), projector.inventory(
            InventoryFiltersUiState(locationId = "C"), null,
        ).list.items.map { it.id })
        assertEquals(listOf("A", "B", "C"), projector.inventory(
            InventoryFiltersUiState(), null,
        ).availableLocations)
    }

    @Test
    fun depletedComponentRemainsInItsHomeLocationButOldZeroAllocationDoesNotMatch() {
        val depleted = stocked.copy(id = "depleted", sku = "C3", quantity = 0)
        val moved = stocked.copy(id = "moved", sku = "C4", quantity = 5)
        val deleted = stocked.copy(id = "deleted", sku = "C5", deleted = true)
        val projector = InventoryStateProjector(
            components = listOf(depleted, moved, deleted), movements = emptyList(),
            issuedQuantities = emptyMap(),
            locations = listOf(
                StorageLocationRecord("A", "Drawer A", "2026-10-18"),
                StorageLocationRecord("B", "Drawer B", "2026-10-18"),
            ),
            allocations = listOf(
                ComponentAllocationRecord("depleted", "A", "Drawer A", 0),
                ComponentAllocationRecord("moved", "A", "Drawer A", 0),
                ComponentAllocationRecord("moved", "B", "Drawer B", 5),
                ComponentAllocationRecord("deleted", "D", "Old drawer", 8),
            ),
        )

        assertEquals(listOf("depleted"), projector.inventory(
            InventoryFiltersUiState(locationId = "A"), null,
        ).list.items.map { it.id })
        val movedRow = projector.inventory(InventoryFiltersUiState(locationId = "B"), null).list.items.single()
        assertEquals("moved", movedRow.id)
        assertEquals(listOf("B"), movedRow.inStockLocationIds)
        assertEquals(listOf("A", "B"), projector.inventory(
            InventoryFiltersUiState(), null,
        ).availableLocations)
    }

    @Test
    fun physicalLocationAndPackageStayIndependentEvenWhenTheyShareTheSameName() {
        val resistor = stocked.copy(id = "resistor-0603", category = "电阻", packageName = "0603", location = "A")
        val capacitor = stocked.copy(id = "capacitor-0603", category = "电容", packageName = " 0603 ", location = "B")
        val capacitor0805 = stocked.copy(id = "capacitor-0805", category = "电容", packageName = "0805", location = "0603")
        val projector = InventoryStateProjector(
            components = listOf(resistor, capacitor, capacitor0805), movements = emptyList(),
            issuedQuantities = emptyMap(),
            locations = listOf(
                StorageLocationRecord("A", "Drawer", "2026-10-18"),
                StorageLocationRecord("B", "Drawer", "2026-10-18"),
                StorageLocationRecord("0603", "Legacy storage", "2026-10-18"),
            ),
            allocations = listOf(
                ComponentAllocationRecord(resistor.id, "A", "Drawer", 4),
                ComponentAllocationRecord(resistor.id, "B", "Drawer", 4),
                ComponentAllocationRecord(capacitor.id, "B", "Drawer", 8),
                ComponentAllocationRecord(capacitor0805.id, "0603", "Legacy storage", 8),
            ),
            warehouseFilter = WarehouseTreeRepository.ComponentFilterSnapshot(
                categories = listOf("电容", "电阻"),
                categoryByComponentId = mapOf(
                    resistor.id to "电阻", capacitor.id to "电容", capacitor0805.id to "电容",
                ),
                packageLeafIds = setOf("resistor-0603-leaf", "capacitor-0603-leaf", "capacitor-0805-leaf"),
            ),
        )
        fun rows(filters: InventoryFiltersUiState) = projector.inventory(filters, null).list.items.map { it.id }.toSet()
        val initial = InventoryFiltersUiState(query = "C1")
        val resistorFilters = initial.copy(category = "电阻", locationId = "B", packageName = "0603")
        assertEquals(listOf("0603", "A", "B"), projector.inventory(initial, null).availableLocations)
        assertEquals(listOf("0603", "0805"), projector.inventory(initial, null).availablePackages)
        assertEquals(listOf("0603"), projector.inventory(resistorFilters, null).availablePackages)
        assertEquals(setOf(capacitor0805.id), rows(InventoryFiltersUiState(locationId = "0603")))
        assertEquals(setOf(resistor.id, capacitor.id), rows(InventoryFiltersUiState(packageName = "0603")))
        assertEquals(setOf(resistor.id, capacitor.id), rows(InventoryFiltersUiState(locationId = "B", packageName = "0603")))
        assertEquals(setOf(resistor.id), rows(resistorFilters))
        assertEquals(resistorFilters.copy(category = "电容"), projector.changeCategory(resistorFilters, "电容"))
        val incompatible = resistorFilters.copy(category = "电容", packageName = "0805")
        assertEquals(resistorFilters.copy(packageName = null), projector.changeCategory(incompatible, "电阻"))

        assertEquals(initial, projector.restoreLegacyLocation(initial, "0603"), "Ambiguous old IDs must not silently filter")
        assertEquals(initial.copy(locationId = "A"), projector.restoreLegacyLocation(initial, "A"))
        assertEquals(initial.copy(packageName = "0805"), projector.restoreLegacyLocation(initial, "0805"))
        assertEquals(initial, projector.restoreLegacyLocation(initial, "unknown"))
    }

    @Test
    fun packagesRemainSelectableWithoutWarehouseTreeAndLegacyLocationDoesNotBecomePackage() {
        val projector = InventoryStateProjector(
            components = listOf(stocked, low.copy(packageName = "soT-23", location = "SOT-23")),
            movements = emptyList(), issuedQuantities = emptyMap(), locations = emptyList(), allocations = emptyList(),
        )
        val initial = InventoryFiltersUiState()
        assertEquals(listOf("SOT-23"), projector.inventory(initial, null).availablePackages)
        assertEquals(initial.copy(locationId = "SOT-23"), projector.restoreLegacyLocation(initial, "SOT-23"))
        assertEquals(setOf(low.id, stocked.id), projector.inventory(
            initial.copy(packageName = "sot-23"), null,
        ).list.items.map { it.id }.toSet())
        assertEquals(low.id, projector.inventory(initial.copy(locationId = "SOT-23"), null).list.items.single().id)
    }

    @Test
    fun detailShowsOnlyStockedLocationsAndFallsBackToHomeWhenDepleted() {
        val moved = stocked.copy(location = "C", quantity = 10)
        val depleted = low.copy(location = "D", quantity = 0)
        val projector = InventoryStateProjector(
            components = listOf(moved, depleted), movements = emptyList(),
            issuedQuantities = emptyMap(), locations = emptyList(),
            allocations = listOf(
                ComponentAllocationRecord(moved.id, "A", "Drawer A", 0),
                ComponentAllocationRecord(moved.id, "B", "Drawer B", 0),
                ComponentAllocationRecord(moved.id, "C", "Drawer C", 10),
                ComponentAllocationRecord(depleted.id, "A", "Drawer A", 0),
                ComponentAllocationRecord(depleted.id, "D", "Drawer D", 0),
            ),
        )

        assertEquals(listOf("C"), projector.detail(moved).allocations.map { it.locationId })
        assertEquals(emptyList(), projector.detail(depleted).allocations)
        assertEquals("D", projector.detail(depleted).component?.location)
    }
    @Test
    fun repeatedQueriesReusePreparedRowsAcrossLargeSnapshot() {
        val components = (0 until 640).map { index ->
            stocked.copy(id = "part-$index", sku = "C${index + 1000}", name = "Part $index")
        }
        val projector = InventoryStateProjector(
            components, emptyList(), emptyMap(), emptyList(), emptyList(),
        )
        projector.prepare()
        val all = projector.inventory(InventoryFiltersUiState(), null)
        val rows = all.list.items.associateBy { it.id }
        repeat(80) { queryIndex ->
            val component = components[queryIndex * 7]
            val selected = projector.inventory(
                InventoryFiltersUiState(query = component.sku.lowercase()), component.id,
            )
            assertEquals(component.id, selected.list.selectedComponentId)
            kotlin.test.assertSame(rows.getValue(component.id), selected.list.items.single())
            kotlin.test.assertSame(all.availablePackages, selected.availablePackages)
        }
        assertEquals(640, projector.inventory(InventoryFiltersUiState(), null).list.items.size)
    }

    @Test
    fun lowStockComponentCountCountsOnlyActiveLowStockComponents() {
        val deletedLow = low.copy(id = "part-deleted", sku = "C9999", deleted = true)
        val projector = InventoryStateProjector(
            components = listOf(stocked, low, deletedLow),
            movements = emptyList(),
            issuedQuantities = emptyMap(),
            locations = emptyList(),
            allocations = emptyList(),
        )
        val state = projector.inventory(InventoryFiltersUiState(), null)
        assertEquals(2, state.totalComponentCount)
        assertEquals(1, state.lowStockComponentCount)
    }

    @Test
    fun restrictLocationFilterKeepsPreTreeLegacyLocationAndActiveNeedsReviewWithStock() {
        // 1. Pre-tree unregistered legacy location survives restoreLegacyLocation + restrictLocationFilter.
        val legacyProjector = InventoryStateProjector(
            components = listOf(stocked.copy(id = "legacy-part", location = "OLD-BIN")),
            movements = emptyList(),
            issuedQuantities = emptyMap(),
            locations = emptyList(),
            allocations = emptyList(),
        )
        val restored = legacyProjector.restoreLegacyLocation(InventoryFiltersUiState(), "OLD-BIN")
        assertEquals("OLD-BIN", restored.locationId)
        assertEquals("OLD-BIN", legacyProjector.restrictLocationFilter(restored).locationId)

        // 2. Active NeedsReview location holding stock remains selectable in availableLocations and filterable.
        val needsReviewLocation = StorageLocationRecord(
            id = "REV-1",
            name = "Legacy Review Shelf",
            updatedAt = "2026-10-18",
            kind = com.componentvault.android.model.StorageLocationKind.NeedsReview,
        )
        val emptyNeedsReview = StorageLocationRecord(
            id = "REV-EMPTY",
            name = "Empty Review Shelf",
            updatedAt = "2026-10-18",
            kind = com.componentvault.android.model.StorageLocationKind.NeedsReview,
        )
        val packageLocation = StorageLocationRecord(
            id = "PKG-0603",
            name = "0603",
            updatedAt = "2026-10-18",
            kind = com.componentvault.android.model.StorageLocationKind.Package,
        )
        val reviewProjector = InventoryStateProjector(
            components = listOf(stocked.copy(id = "review-part", location = "REV-1")),
            movements = emptyList(),
            issuedQuantities = emptyMap(),
            locations = listOf(needsReviewLocation, emptyNeedsReview, packageLocation),
            allocations = listOf(ComponentAllocationRecord("review-part", "REV-1", "Legacy Review Shelf", 8)),
            warehouseFilter = WarehouseTreeRepository.ComponentFilterSnapshot(
                categories = listOf("IC"),
                categoryByComponentId = mapOf("review-part" to "IC"),
                packageLeafIds = setOf("PKG-0603"),
            ),
        )
        val projected = reviewProjector.inventory(InventoryFiltersUiState(), null)
        assertEquals(listOf("REV-1"), projected.availableLocations)
        assertEquals(
            "REV-1",
            reviewProjector.restrictLocationFilter(InventoryFiltersUiState(locationId = "REV-1")).locationId,
        )
        assertNull(
            reviewProjector.restrictLocationFilter(InventoryFiltersUiState(locationId = "PKG-0603")).locationId,
        )
    }
}
