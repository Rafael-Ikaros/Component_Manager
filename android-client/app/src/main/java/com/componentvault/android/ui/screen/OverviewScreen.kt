package com.componentvault.android.ui.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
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
) {
    val strings = vaultStrings()

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .consumeWindowInsets(contentPadding),
        contentPadding = rememberContentPadding(contentPadding, horizontal = 20.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                MetricTile(
                    label = strings.overview.metricComponents,
                    value = uiState.componentCount.toString(),
                    modifier = Modifier.weight(1f),
                )
                MetricTile(
                    label = strings.overview.metricUnits,
                    value = uiState.totalUnits.toString(),
                    modifier = Modifier.weight(1f),
                )
            }
        }
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                MetricTile(
                    label = strings.overview.metricLowStock,
                    value = uiState.lowStockCount.toString(),
                    modifier = Modifier.weight(1f),
                )
                MetricTile(
                    label = strings.overview.metricMovements,
                    value = uiState.movementCount.toString(),
                    modifier = Modifier.weight(1f),
                )
            }
        }
        item {
            SectionPane(
                title = strings.overview.lowStockSectionTitle,
                supporting = strings.overview.lowStockSupporting,
            ) {
                if (uiState.lowStockItems.isEmpty() && uiState.lowStockTypedItems.isEmpty()) {
                    EmptyPane(strings.common.emptyAllComponentsHealthy)
                } else {
                    uiState.lowStockItems.take(3).forEach { item ->
                        InventoryListRow(
                            item = item,
                            storageLocations = storageLocations,
                            selected = false,
                            onClick = { onSelectLowStockComponent(item.id) },
                        )
                    }
                    uiState.lowStockTypedItems.take(3).forEach { item ->
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(item.name, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                                    Text(if (item.inventoryType == "filament") "耗材" else "零件", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Text("${item.quantity} ${item.unit} / ${item.minimum} ${item.unit}", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
                TextButton(onClick = onOpenLowStock) {
                    Text(strings.common.actionViewInventory)
                }
            }
        }
        item {
            SectionPane(
                title = strings.overview.recentActivitySectionTitle,
                supporting = strings.overview.recentActivitySupporting,
            ) {
                if (uiState.recentMovements.isEmpty()) {
                    EmptyPane(strings.common.emptyNoMovements)
                } else {
                    uiState.recentMovements.take(4).forEach { movement ->
                        MovementHistoryRow(
                            movement = movement,
                            selected = false,
                            onClick = { onSelectMovement(movement.id) },
                        )
                    }
                }
                TextButton(onClick = onOpenMovements) {
                    Text(strings.common.actionViewMovements)
                }
            }
        }
    }
}
