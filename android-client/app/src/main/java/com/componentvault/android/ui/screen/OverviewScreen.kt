package com.componentvault.android.ui.screen

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import com.componentvault.android.R
import com.componentvault.android.ui.theme.LocalVaultWarning
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.componentvault.android.model.OverviewUiState
import com.componentvault.android.model.SyncConfiguration
import com.componentvault.android.model.StorageLocationRecord

@Composable
internal fun OverviewScreen(
    contentPadding: PaddingValues,
    uiState: OverviewUiState,
    syncConfiguration: SyncConfiguration,
    statusMessage: String,
    onOpenLowStock: () -> Unit,
    onSelectLowStockComponent: (String) -> Unit,
    onOpenMovements: () -> Unit,
    onSelectMovement: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenSyncSettings: () -> Unit,
    storageLocations: List<StorageLocationRecord> = emptyList(),
    onOpenInventory: () -> Unit = onOpenLowStock,
    onOpenTypedInventory: (InventoryDestination) -> Unit = {},
) {
    OverviewContent(
        contentPadding = contentPadding,
        uiState = uiState,
        syncConfiguration = syncConfiguration,
        statusMessage = statusMessage,
        onOpenLowStock = onOpenLowStock,
        onSelectLowStockComponent = onSelectLowStockComponent,
        onOpenMovements = onOpenMovements,
        onSelectMovement = onSelectMovement,
        onOpenSettings = onOpenSettings,
        onOpenSyncSettings = onOpenSyncSettings,
        storageLocations = storageLocations,
        onOpenInventory = onOpenInventory,
        onOpenTypedInventory = onOpenTypedInventory,
    )
}

@Composable
internal fun OverviewContent(
    contentPadding: PaddingValues,
    uiState: OverviewUiState,
    syncConfiguration: SyncConfiguration,
    statusMessage: String,
    onOpenLowStock: () -> Unit,
    onSelectLowStockComponent: (String) -> Unit,
    onOpenMovements: () -> Unit,
    onSelectMovement: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenSyncSettings: () -> Unit,
    storageLocations: List<StorageLocationRecord> = emptyList(),
    onOpenInventory: () -> Unit = onOpenLowStock,
    onOpenTypedInventory: (InventoryDestination) -> Unit = {},
    onScanInventory: (() -> Unit)? = null,
    onScanMovement: (() -> Unit)? = null,
    onOpenBom: (() -> Unit)? = null,
    includeFilament: Boolean = false,
) {
    val strings = vaultStrings()
    val colors = MaterialTheme.colorScheme
    val visibleTypedLowStock = if (includeFilament) uiState.lowStockTypedItems
        else uiState.lowStockTypedItems.filter { it.inventoryType != "filament" }
    val visibleFilamentCount = if (includeFilament) uiState.filamentRecordCount else 0
    val visibleRecentMovements = if (includeFilament) uiState.recentMovements
        else uiState.recentMovements.filter { it.inventoryType != "filament" }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(contentPadding).consumeWindowInsets(contentPadding),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 6.dp, bottom = 12.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onScanInventory != null && onScanMovement != null && onOpenBom != null) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OverviewShortcut(R.string.vault_scan_lookup, R.drawable.v2_scan_text, onScanInventory, Modifier.weight(1f))
                        OverviewShortcut(R.string.vault_scan_movement, R.drawable.v2_arrow_left_right, onScanMovement, Modifier.weight(1f))
                        OverviewShortcut(R.string.vault_bom_pick, R.drawable.v2_file_spreadsheet, onOpenBom, Modifier.weight(1f))
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OverviewMetric((uiState.componentCount + visibleFilamentCount + uiState.partsRecordCount).toString(),
                        stringResource(R.string.vault_total_stock_types),
                        Modifier.weight(1f), onClick = onOpenInventory)
                    OverviewMetric(uiState.totalUnits.toString(), stringResource(R.string.vault_component_quantity),
                        Modifier.weight(1f))
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OverviewMetric(uiState.lowStockCount.toString(), strings.overview.metricLowStock,
                        Modifier.weight(1f), onClick = onOpenLowStock, warning = uiState.lowStockCount > 0)
                    OverviewMetric(uiState.movementCount.toString(), strings.overview.metricMovements,
                        Modifier.weight(1f), onClick = onOpenMovements)
                }
            }
        }
        item {
            OverviewSectionHeading(strings.overview.metricLowStock,
                stringResource(R.string.v2_overview_view_low_stock), onOpenLowStock)
        }
        if (uiState.lowStockItems.isEmpty() && visibleTypedLowStock.isEmpty()) {
            item {
                Text(strings.common.emptyAllComponentsHealthy, color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 8.dp))
            }
        } else {
            items(uiState.lowStockItems.size) { index ->
                val part = uiState.lowStockItems[index]
                OverviewLowStockRow(
                    title = part.name,
                    description = stringResource(R.string.v2_overview_low_stock_caption, part.sku, part.quantity, part.minStock),
                    zero = part.quantity == 0,
                    onClick = { onSelectLowStockComponent(part.id) },
                )
            }
        }
        items(minOf(visibleTypedLowStock.size, 3)) { index ->
            val item = visibleTypedLowStock[index]
            val destination = if (item.inventoryType == "filament") InventoryDestination.FilamentInventory
                else InventoryDestination.PartsInventory
            val warehouse = stringResource(if (destination == InventoryDestination.FilamentInventory)
                R.string.feature_filament_21 else R.string.feature_parts_23)
            OverviewLowStockRow(
                title = item.name,
                description = "$warehouse · ${item.quantity} ${item.unit} / ${item.minimum} ${item.unit}",
                zero = item.quantity.toBigDecimalOrNull()?.signum() == 0,
                onClick = { onOpenTypedInventory(destination) },
            )
        }
        item {
            OverviewSectionHeading(stringResource(R.string.v2_overview_recent),
                stringResource(R.string.v2_overview_view_records, uiState.movementCount), onOpenMovements)
        }
        if (visibleRecentMovements.isEmpty()) {
            item {
                Text(strings.common.emptyNoMovements, color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 8.dp))
            }
        } else {
            val recent = visibleRecentMovements.take(3)
            items(recent.size) { index ->
                val movement = recent[index]
                VaultMovementLogRow(movement, storageLocations = storageLocations,
                    showDivider = index < recent.lastIndex, onClick = { onSelectMovement(movement.id) })
            }
        }
        item {
            TextButton(onClick = onOpenInventory) {
                Text(stringResource(R.string.v2_overview_open_inventory))
            }
        }
    }
}

@Composable
private fun OverviewShortcut(label: Int, icon: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    VaultCard(onClick = onClick, modifier = modifier) {
        Column(Modifier.fillMaxWidth().heightIn(min = 57.dp).padding(6.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically)) {
            Icon(painterResource(icon), null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
            Text(stringResource(label), style = MaterialTheme.typography.labelSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun OverviewLowStockRow(title: String, description: String, zero: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val warning = LocalVaultWarning.current
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(onClick = onClick).padding(vertical = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(description, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Surface(color = warning.container, contentColor = warning.foreground, shape = RoundedCornerShape(6.dp)) {
            Text(if (zero) stringResource(R.string.inventory_zero_stock) else vaultStrings().common.statusLowStock,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp), style = MaterialTheme.typography.labelSmall)
        }
        Icon(painterResource(R.drawable.v2_chevron_right), null, Modifier.size(16.dp), tint = colors.onSurfaceVariant)
    }
    HorizontalDivider(color = colors.outlineVariant)
}

@Composable
private fun OverviewMetric(
    value: String,
    label: String,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    warning: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val warningColors = LocalVaultWarning.current
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(13.dp),
        color = if (warning) warningColors.container else colors.surface,
        border = BorderStroke(1.dp, if (warning) warningColors.container else colors.outlineVariant),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth()
                .then(if (onClick == null) Modifier else Modifier.clickable(onClick = onClick))
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(value, fontSize = 24.sp, lineHeight = 29.sp, fontWeight = FontWeight.SemiBold,
                color = if (warning) warningColors.foreground else colors.onSurface,
                style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"))
            Text(label, style = MaterialTheme.typography.bodySmall,
                color = if (warning) warningColors.foreground else colors.onSurfaceVariant)
        }
    }
}

@Composable
private fun OverviewSectionHeading(title: String, actionLabel: String, onAction: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(top = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        TextButton(onClick = onAction) { Text(actionLabel) }
    }
}
