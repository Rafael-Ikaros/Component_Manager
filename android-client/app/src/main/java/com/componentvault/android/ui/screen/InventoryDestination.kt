package com.componentvault.android.ui.screen

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.Construction
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.ui.graphics.vector.ImageVector
import com.componentvault.android.R

internal enum class InventoryDestination(
    @StringRes val labelResId: Int,
    val icon: ImageVector,
) {
    Overview(R.string.destination_overview, Icons.Outlined.Home),
    Inventory(R.string.destination_inventory, Icons.Outlined.Inventory2),
    FilamentInventory(R.string.destination_filament, Icons.Outlined.Category),
    PartsInventory(R.string.destination_parts, Icons.Outlined.Construction),
    Movements(R.string.destination_movements, Icons.Outlined.SwapHoriz),
    Settings(R.string.destination_settings, Icons.Outlined.Settings),
}

internal enum class InventorySubTab(val destination: InventoryDestination, @StringRes val label: Int) {
    Components(InventoryDestination.Inventory, R.string.navigation_component),
    Filament(InventoryDestination.FilamentInventory, R.string.navigation_filament),
    Parts(InventoryDestination.PartsInventory, R.string.navigation_parts),
}

internal val InventoryDestination.inventorySubTab: InventorySubTab?
    get() = InventorySubTab.entries.firstOrNull { it.destination == this }

internal val InventoryDestination.primaryDestination: InventoryDestination
    get() = if (inventorySubTab == null) this else InventoryDestination.Inventory

internal val primaryInventoryDestinations = listOf(
    InventoryDestination.Overview, InventoryDestination.Inventory, InventoryDestination.Movements, InventoryDestination.Settings,
)
