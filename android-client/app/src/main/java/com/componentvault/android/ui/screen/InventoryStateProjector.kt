package com.componentvault.android.ui.screen

import com.componentvault.android.model.ComponentAllocationRecord
import com.componentvault.android.model.ComponentRecord
import com.componentvault.android.model.DashboardSnapshot
import com.componentvault.android.model.InventoryDetailUiState
import com.componentvault.android.model.InventoryFiltersUiState
import com.componentvault.android.model.InventoryListItemUiState
import com.componentvault.android.model.InventoryListUiState
import com.componentvault.android.model.InventoryScreenUiState
import com.componentvault.android.model.InventorySortOption
import com.componentvault.android.model.InventoryStockFilter
import com.componentvault.android.model.OverviewUiState
import com.componentvault.android.model.StockMovementRecord
import com.componentvault.android.model.StorageLocationKind
import com.componentvault.android.model.StorageLocationRecord
import com.componentvault.android.data.WarehouseTreeRepository
import com.componentvault.android.model.officialRclSpecificationSummary

/** Builds the inventory and overview screens from one loaded repository snapshot. */
internal class InventoryStateProjector(
    private val components: List<ComponentRecord>,
    private val movements: List<StockMovementRecord>,
    private val issuedQuantities: Map<String, Long>,
    private val locations: List<StorageLocationRecord>,
    private val allocations: List<ComponentAllocationRecord>,
    private val warehouseFilter: WarehouseTreeRepository.ComponentFilterSnapshot =
        WarehouseTreeRepository.ComponentFilterSnapshot(emptyList(), emptyMap(), emptySet()),
) {
    private val allocationsByComponent by lazy { allocations.groupBy { it.componentId } }
    private val activeComponents by lazy { components.filterNot { it.deleted } }
    private val lowStockComponentCount by lazy { activeComponents.count { it.isLowStock } }
    private val availableLocationIds by lazy {
        val activeComponentIds = activeComponents.mapTo(mutableSetOf()) { it.id }
        val activeStockLocationIds = buildSet {
            activeComponents.forEach { if (it.location.isNotBlank()) add(it.location) }
            allocations.forEach {
                if (it.quantity > 0 && it.componentId in activeComponentIds && it.locationId.isNotBlank()) {
                    add(it.locationId)
                }
            }
        }
        val registeredIds = locations.mapTo(mutableSetOf()) { it.id }
        val eligibleLocations = locations.asSequence()
            .filter { location ->
                location.isSelectablePhysical ||
                    (!location.deleted && location.kind == StorageLocationKind.NeedsReview && location.id in activeStockLocationIds)
            }
            .map(StorageLocationRecord::id)
        val legacyUnregistered = if (!warehouseFilter.hasTree) {
            activeStockLocationIds.asSequence().filter { it !in registeredIds }
        } else emptySequence()
        (eligibleLocations + legacyUnregistered)
            .filter(String::isNotBlank)
            .distinct()
            .sortedBy { it.lowercase() }
            .toList()
    }

    fun restrictLocationFilter(filters: InventoryFiltersUiState): InventoryFiltersUiState =
        if (filters.locationId == null || filters.locationId in availableLocationIds) filters
        else filters.copy(locationId = null)

    private val searchIndexes by lazy { activeComponents.associate { it.id to InventorySearch.index(it) } }
    private val projectedItems by lazy { activeComponents.associate { it.id to listItem(it) } }
    private val categories by lazy {
        if (warehouseFilter.hasTree) {
            (warehouseFilter.categories + if (activeComponents.any { it.id !in warehouseFilter.categoryByComponentId })
                listOf("待分配分类") else emptyList()).distinct().sortedBy { it.lowercase() }
        } else CategoryFilterSemantics.options(components.map { it.category })
    }
    private val packageOptions = java.util.concurrent.ConcurrentHashMap<String, List<String>>()

    fun prepare() {
        searchIndexes.size
        projectedItems.size
        categories.size
        availableLocationIds.size
    }

    private fun availablePackages(category: String?): List<String> = packageOptions.computeIfAbsent(category.orEmpty()) { activeComponents
        .asSequence()
        .filter { matchesCategory(it, category) }
        .map { it.packageName.trim() }
        .filter { it.isNotBlank() }
        .distinctBy { it.lowercase() }
        .sortedBy { it.lowercase() }
        .toList()
    }

    fun changeCategory(current: InventoryFiltersUiState, category: String?): InventoryFiltersUiState {
        val selectedPackage = current.packageName?.takeIf { selected ->
            availablePackages(category).any { it.equals(selected, ignoreCase = true) }
        }
        return current.copy(category = category, packageName = selectedPackage)
    }

    /** The old key stored package names and physical IDs in the same slot. */
    fun restoreLegacyLocation(current: InventoryFiltersUiState, legacyValue: String): InventoryFiltersUiState {
        // Pre-tree inventories stored free-text locations outside the location registry.
        val isLegacyUnregisteredLocation = !warehouseFilter.hasTree &&
            locations.none { it.id == legacyValue } && activeComponents.any { it.location == legacyValue }
        val isPhysicalLocation = legacyValue in availableLocationIds || isLegacyUnregisteredLocation
        val isPackage = warehouseFilter.hasTree && availablePackages(null).any {
            it.equals(legacyValue, ignoreCase = true)
        }
        return when {
            isPhysicalLocation && !isPackage -> current.copy(locationId = legacyValue)
            isPackage && !isPhysicalLocation && availablePackages(current.category).any {
                it.equals(legacyValue, ignoreCase = true)
            } -> current.copy(packageName = legacyValue)
            else -> current
        }
    }

    fun overview(snapshot: DashboardSnapshot): OverviewUiState = OverviewUiState(
        componentCount = snapshot.componentCount,
        totalUnits = snapshot.totalUnits,
        lowStockCount = snapshot.lowStockCount,
        movementCount = snapshot.movementCount,
        lowStockItems = components.filter { it.isLowStock }
            .sortedWith(compareBy<ComponentRecord> { it.quantity }.thenBy { it.name.lowercase() })
            .take(6)
            .map(::listItem),
        lowStockTypedItems = snapshot.typedLowStockItems,
        recentMovements = movements.take(8),
        filamentRecordCount = snapshot.filamentRecordCount,
        partsRecordCount = snapshot.partsRecordCount,
    )

    fun inventory(
        filters: InventoryFiltersUiState,
        selectedComponentId: String?,
    ): InventoryScreenUiState {
        val filtered = filter(filters)
        val selected = filtered.firstOrNull { it.id == selectedComponentId }
        return InventoryScreenUiState(
            totalComponentCount = activeComponents.size,
            lowStockComponentCount = lowStockComponentCount,
            filters = filters,
            availableCategories = categories,
            availableLocations = availableLocationIds,
            availablePackages = availablePackages(filters.category),
            list = InventoryListUiState(
                items = filtered.map { projectedItems.getValue(it.id) },
                selectedComponentId = selected?.id,
            ),
            detail = detail(selected),
            storageLocations = locations,
            allocations = allocations,
        )
    }

    fun detail(component: ComponentRecord?): InventoryDetailUiState = InventoryDetailUiState(
        component = component,
        recentMovements = component?.let { selected ->
            movements.filter { it.componentId == selected.id }.take(5)
        }.orEmpty(),
        issuedQuantity = component?.let { issuedQuantities[it.id] } ?: 0,
        allocations = component?.let { selected ->
            allocationsByComponent[selected.id].orEmpty().filter { it.quantity > 0 }
        }.orEmpty(),
    )

    fun filtersRevealing(componentId: String, current: InventoryFiltersUiState): InventoryFiltersUiState =
        if (filter(current).any { it.id == componentId }) current else current.copy(
            query = "",
            stockFilter = InventoryStockFilter.All,
            category = null,
            locationId = null,
            packageName = null,
        )

    private fun matchesCategory(component: ComponentRecord, category: String?): Boolean {
        if (category.isNullOrBlank()) return true
        return if (warehouseFilter.hasTree) {
            (warehouseFilter.categoryByComponentId[component.id] ?: "待分配分类").equals(category, ignoreCase = true)
        } else CategoryFilterSemantics.sameCategory(component.category, category)
    }

    private fun filter(filters: InventoryFiltersUiState): List<ComponentRecord> {
        val query = InventorySearch.prepare(filters.query)
        val filtered = activeComponents.filter { component ->
            val matchesLowStock = filters.stockFilter != InventoryStockFilter.LowStock || component.isLowStock
            val componentAllocations = allocationsByComponent[component.id].orEmpty()
            val matchesLocation = filters.locationId.isNullOrBlank() ||
                (component.quantity == 0 && component.location == filters.locationId) ||
                if (componentAllocations.isEmpty()) {
                    component.location == filters.locationId && component.quantity > 0
                } else {
                    componentAllocations.any { it.locationId == filters.locationId && it.quantity > 0 }
                }
            val matchesPackage = filters.packageName.isNullOrBlank() ||
                component.packageName.trim().equals(filters.packageName, ignoreCase = true)
            matchesLowStock && matchesLocation && matchesPackage && matchesCategory(component, filters.category) &&
                (query.terms.isEmpty() || InventorySearch.matches(searchIndexes.getValue(component.id), query))
        }
        return when (filters.sort) {
            InventorySortOption.UpdatedNewest -> filtered.sortedWith(
                compareByDescending<ComponentRecord> { it.updatedAt }.thenBy { it.name.lowercase() },
            )
            InventorySortOption.Name -> filtered.sortedBy { it.name.lowercase() }
            InventorySortOption.QuantityLowToHigh -> filtered.sortedWith(
                compareBy<ComponentRecord> { it.quantity }.thenBy { it.name.lowercase() },
            )
            InventorySortOption.QuantityHighToLow -> filtered.sortedWith(
                compareByDescending<ComponentRecord> { it.quantity }.thenBy { it.name.lowercase() },
            )
        }
    }

    private fun listItem(component: ComponentRecord): InventoryListItemUiState = InventoryListItemUiState(
        id = component.id,
        name = component.name,
        sku = component.sku,
        category = if (warehouseFilter.hasTree) {
            warehouseFilter.categoryByComponentId[component.id] ?: "待分配分类"
        } else component.category,
        packageName = component.packageName,
        location = component.location,
        quantity = component.quantity,
        minStock = component.minStock,
        isLowStock = component.isLowStock,
        updatedAt = component.updatedAt,
        productImageUrl = component.productImageUrl,
        description = component.description,
        specificationSummary = component.officialRclSpecificationSummary(),
        issuedQuantity = issuedQuantities[component.id] ?: 0,
        inStockLocationIds = allocationsByComponent[component.id].orEmpty()
            .filter { it.quantity > 0 }
            .map { it.locationId }
            .distinct()
            .sortedBy { it != component.location },
    )
}
