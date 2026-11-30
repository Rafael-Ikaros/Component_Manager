package com.componentvault.android.ui.screen

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.History
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import com.componentvault.android.model.StorageLocationRecord
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.layout.AnimatedPane
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffoldRole
import androidx.compose.material3.adaptive.navigation.NavigableListDetailPaneScaffold
import androidx.compose.material3.adaptive.navigation.rememberListDetailPaneScaffoldNavigator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.componentvault.android.R
import com.componentvault.android.model.MovementBatchQueueItemUiState
import com.componentvault.android.model.MovementQuickAction
import com.componentvault.android.model.MovementScanMatchStatus
import com.componentvault.android.model.MovementScanUiState
import com.componentvault.android.model.MovementsUiState
import com.componentvault.android.model.StockMovementRecord
import com.componentvault.android.ui.theme.LocalVaultWarning
import kotlinx.coroutines.launch

internal fun visibleMovementsForActiveComponents(
    items: List<StockMovementRecord>,
    activeComponentIds: Set<String>?,
    includeDeletedComponents: Boolean,
): List<StockMovementRecord> =
    if (includeDeletedComponents || activeComponentIds == null) items
    else items.filter { it.inventoryType != "component" || it.componentId in activeComponentIds }
@Composable
internal fun MovementsScreen(
    contentPadding: PaddingValues,
    uiState: MovementsUiState,
    statusMessage: String,
    layoutMode: InventoryLayoutMode,
    onSelectMovement: (String) -> Unit,
    onOpenMovementDetail: (String) -> Unit,
    onScanMovementLabel: () -> Unit,
    onRetryMovementScan: () -> Unit,
    onDismissMovementScanResult: () -> Unit,
    onDiscardMovementBatch: () -> Unit,
    onOpenMovementBatchReview: () -> Unit,
    onUpdateMovementBatchItemMovementType: (String, String) -> Unit,
    onUpdateMovementBatchItemQuantity: (String, String) -> Unit,
    onUpdateMovementBatchItemReason: (String, String) -> Unit,
    onUpdateMovementBatchItemNote: (String, String) -> Unit,
    onUpdateMovementBatchItemPurchaseAmount: (String, String) -> Unit = { _, _ -> },
    onRemoveMovementBatchItem: (String) -> Unit,
    onSearchInventoryBySku: (String) -> Unit,
    onImportComponent: () -> Unit,
    onRecordMovement: () -> Unit,
) {
    MovementsContent(
        contentPadding = contentPadding,
        uiState = uiState,
        statusMessage = statusMessage,
        layoutMode = layoutMode,
        onSelectMovement = onSelectMovement,
        onOpenMovementDetail = onOpenMovementDetail,
        onScanMovementLabel = onScanMovementLabel,
        onRetryMovementScan = onRetryMovementScan,
        onDismissMovementScanResult = onDismissMovementScanResult,
        onDiscardMovementBatch = onDiscardMovementBatch,
        onOpenMovementBatchReview = onOpenMovementBatchReview,
        onUpdateMovementBatchItemMovementType = onUpdateMovementBatchItemMovementType,
        onUpdateMovementBatchItemQuantity = onUpdateMovementBatchItemQuantity,
        onUpdateMovementBatchItemReason = onUpdateMovementBatchItemReason,
        onUpdateMovementBatchItemNote = onUpdateMovementBatchItemNote,
        onUpdateMovementBatchItemPurchaseAmount = onUpdateMovementBatchItemPurchaseAmount,
        onRemoveMovementBatchItem = onRemoveMovementBatchItem,
        onSearchInventoryBySku = onSearchInventoryBySku,
        onImportComponent = onImportComponent,
        onRecordMovement = onRecordMovement,
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3AdaptiveApi::class)
@Composable
internal fun MovementsContent(
    contentPadding: PaddingValues,
    uiState: MovementsUiState,
    statusMessage: String,
    layoutMode: InventoryLayoutMode,
    onSelectMovement: (String) -> Unit,
    onOpenMovementDetail: (String) -> Unit,
    onScanMovementLabel: () -> Unit,
    onRetryMovementScan: () -> Unit,
    onDismissMovementScanResult: () -> Unit,
    onDiscardMovementBatch: () -> Unit,
    onOpenMovementBatchReview: () -> Unit,
    onUpdateMovementBatchItemMovementType: (String, String) -> Unit,
    onUpdateMovementBatchItemQuantity: (String, String) -> Unit,
    onUpdateMovementBatchItemReason: (String, String) -> Unit,
    onUpdateMovementBatchItemNote: (String, String) -> Unit,
    onUpdateMovementBatchItemPurchaseAmount: (String, String) -> Unit = { _, _ -> },
    onRemoveMovementBatchItem: (String) -> Unit,
    onSearchInventoryBySku: (String) -> Unit,
    onImportComponent: () -> Unit,
    onRecordMovement: () -> Unit,
    storageLocations: List<StorageLocationRecord> = emptyList(),
    onOpenInventory: (() -> Unit)? = null,
) {
    var includeDeletedComponents by rememberSaveable { mutableStateOf(false) }
    val visibleItems = visibleMovementsForActiveComponents(uiState.items, uiState.activeComponentIds, includeDeletedComponents)
    val hiddenDeletedCount = uiState.items.size -
        visibleMovementsForActiveComponents(uiState.items, uiState.activeComponentIds, false).size
    val visibleState = uiState.copy(
        items = visibleItems,
        selectedMovementId = uiState.selectedMovementId?.takeIf { selectedId ->
            visibleItems.any { it.id == selectedId }
        },
    )
    val effectiveSelectedMovement = visibleItems.firstOrNull { it.id == uiState.selectedMovementId }
        ?: visibleItems.firstOrNull()

    if (layoutMode.showsListDetail) {
        val navigator = rememberListDetailPaneScaffoldNavigator<String>()
        val scope = rememberCoroutineScope()

        LaunchedEffect(effectiveSelectedMovement?.id) {
            val movementId = effectiveSelectedMovement?.id ?: return@LaunchedEffect
            navigator.navigateTo(ListDetailPaneScaffoldRole.Detail, movementId)
        }

        NavigableListDetailPaneScaffold(
            modifier = Modifier
                .fillMaxSize()
                .consumeWindowInsets(contentPadding)
                .padding(rememberContentPadding(contentPadding, horizontal = 20.dp, vertical = 20.dp)),
            navigator = navigator,
            listPane = {
                AnimatedPane {
                    MovementMasterPane(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(),
                        uiState = visibleState,
                        hiddenDeletedCount = hiddenDeletedCount,
                        includeDeletedComponents = includeDeletedComponents,
                        onIncludeDeletedChange = { includeDeletedComponents = it },
                        statusMessage = statusMessage,
                        onSelectMovement = { movementId ->
                            onSelectMovement(movementId)
                            scope.launch {
                                navigator.navigateTo(ListDetailPaneScaffoldRole.Detail, movementId)
                            }
                        },
                        onScanMovementLabel = onScanMovementLabel,
                        onRetryMovementScan = onRetryMovementScan,
                        onDismissMovementScanResult = onDismissMovementScanResult,
                        onDiscardMovementBatch = onDiscardMovementBatch,
                        onOpenMovementBatchReview = onOpenMovementBatchReview,
                        onUpdateMovementBatchItemMovementType = onUpdateMovementBatchItemMovementType,
                        onUpdateMovementBatchItemQuantity = onUpdateMovementBatchItemQuantity,
                        onUpdateMovementBatchItemReason = onUpdateMovementBatchItemReason,
                        onUpdateMovementBatchItemNote = onUpdateMovementBatchItemNote,
                        onUpdateMovementBatchItemPurchaseAmount = onUpdateMovementBatchItemPurchaseAmount,
                        onRemoveMovementBatchItem = onRemoveMovementBatchItem,
                        onSearchInventoryBySku = onSearchInventoryBySku,
                        onImportComponent = onImportComponent,
                        onRecordMovement = onRecordMovement,
                        storageLocations = storageLocations,
                        onOpenInventory = onOpenInventory,
                    )
                }
            },
            detailPane = {
                AnimatedPane {
                    MovementDetailPane(
                        movement = effectiveSelectedMovement,
                        storageLocations = storageLocations,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            },
        )
    } else {
        MovementMasterPane(
            modifier = Modifier
                .fillMaxSize()
                .consumeWindowInsets(contentPadding),
            contentPadding = rememberContentPadding(contentPadding, horizontal = 18.dp, vertical = 0.dp, bottom = 18.dp),
            uiState = visibleState,
            hiddenDeletedCount = hiddenDeletedCount,
            includeDeletedComponents = includeDeletedComponents,
            onIncludeDeletedChange = { includeDeletedComponents = it },
            statusMessage = statusMessage,
            onSelectMovement = { movementId ->
                onSelectMovement(movementId)
                onOpenMovementDetail(movementId)
            },
            onScanMovementLabel = onScanMovementLabel,
            onRetryMovementScan = onRetryMovementScan,
            onDismissMovementScanResult = onDismissMovementScanResult,
            onDiscardMovementBatch = onDiscardMovementBatch,
            onOpenMovementBatchReview = onOpenMovementBatchReview,
            onUpdateMovementBatchItemMovementType = onUpdateMovementBatchItemMovementType,
            onUpdateMovementBatchItemQuantity = onUpdateMovementBatchItemQuantity,
            onUpdateMovementBatchItemReason = onUpdateMovementBatchItemReason,
            onUpdateMovementBatchItemNote = onUpdateMovementBatchItemNote,
            onUpdateMovementBatchItemPurchaseAmount = onUpdateMovementBatchItemPurchaseAmount,
            onRemoveMovementBatchItem = onRemoveMovementBatchItem,
            onSearchInventoryBySku = onSearchInventoryBySku,
            onImportComponent = onImportComponent,
            onRecordMovement = onRecordMovement,
            storageLocations = storageLocations,
            onOpenInventory = onOpenInventory,
        )
    }
}

@Composable
internal fun MovementDetailRoute(
    movement: StockMovementRecord?,
    storageLocations: List<StorageLocationRecord> = emptyList(),
    onDismiss: () -> Unit,
) {
    val strings = vaultStrings()
    SettingsRouteScaffold(title = strings.movements.detailTitle, onBack = onDismiss) { padding ->
        MovementDetailPane(
            movement = movement,
            storageLocations = storageLocations,
            modifier = Modifier
                .fillMaxSize()
                .consumeWindowInsets(padding),
            contentPadding = rememberContentPadding(padding, horizontal = 18.dp, vertical = 12.dp),
        )
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
internal fun MovementBatchReviewRoute(
    uiState: MovementsUiState,
    onDismiss: () -> Unit,
    onScanMovementLabel: () -> Unit,
    onCommitMovementBatch: () -> Unit,
    onDiscardMovementBatch: () -> Unit,
    onUpdateMovementBatchItemMovementType: (String, String) -> Unit,
    onUpdateMovementBatchItemQuantity: (String, String) -> Unit,
    onUpdateMovementBatchItemReason: (String, String) -> Unit,
    onUpdateMovementBatchItemNote: (String, String) -> Unit,
    onUpdateMovementBatchItemPurchaseAmount: (String, String) -> Unit = { _, _ -> },
    onRemoveMovementBatchItem: (String) -> Unit,
    onUpdateMovementBatchItemLocation: (String, String) -> Unit = { _, _ -> },
) {
    val strings = vaultStrings()
    BackHandler(onBack = onDismiss)
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(strings.movements.batchReviewTitle) },
                navigationIcon = {
                    TextButton(onClick = onDismiss) { Text(strings.common.actionBack) }
                },
            )
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().consumeWindowInsets(padding),
            contentPadding = rememberContentPadding(padding, horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                MovementBatchReviewSummaryPane(
                    uiState = uiState,
                    onScanMovementLabel = onScanMovementLabel,
                    onCommitMovementBatch = onCommitMovementBatch,
                    onDiscardMovementBatch = onDiscardMovementBatch,
                )
            }
            items(uiState.batchSession.queuedItems, key = { it.componentId }) { item ->
                MovementBatchQueueItemCard(
                    item = item,
                    onMovementTypeChange = { onUpdateMovementBatchItemMovementType(item.componentId, it) },
                    onQuantityChange = { onUpdateMovementBatchItemQuantity(item.componentId, it) },
                    onReasonChange = { onUpdateMovementBatchItemReason(item.componentId, it) },
                    onNoteChange = { onUpdateMovementBatchItemNote(item.componentId, it) },
                    onPurchaseChange = { onUpdateMovementBatchItemPurchaseAmount(item.componentId, it) },
                    onLocationChange = { onUpdateMovementBatchItemLocation(item.componentId, it) },
                    onRemove = { onRemoveMovementBatchItem(item.componentId) },
                )
            }
        }
    }
}

@Composable
private fun MovementMasterPane(
    modifier: Modifier,
    contentPadding: PaddingValues,
    uiState: MovementsUiState,
    hiddenDeletedCount: Int,
    includeDeletedComponents: Boolean,
    onIncludeDeletedChange: (Boolean) -> Unit,
    statusMessage: String,
    onSelectMovement: (String) -> Unit,
    onScanMovementLabel: () -> Unit,
    onRetryMovementScan: () -> Unit,
    onDismissMovementScanResult: () -> Unit,
    onDiscardMovementBatch: () -> Unit,
    onOpenMovementBatchReview: () -> Unit,
    onUpdateMovementBatchItemMovementType: (String, String) -> Unit,
    onUpdateMovementBatchItemQuantity: (String, String) -> Unit,
    onUpdateMovementBatchItemReason: (String, String) -> Unit,
    onUpdateMovementBatchItemNote: (String, String) -> Unit,
    onUpdateMovementBatchItemPurchaseAmount: (String, String) -> Unit = { _, _ -> },
    onRemoveMovementBatchItem: (String) -> Unit,
    onSearchInventoryBySku: (String) -> Unit,
    onImportComponent: () -> Unit,
    onRecordMovement: () -> Unit,
    storageLocations: List<StorageLocationRecord>,
    onOpenInventory: (() -> Unit)?,
) {
    val strings = vaultStrings()

    LazyColumn(
        modifier = modifier.testTag("movements_master_list"),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        item {
            MovementQuickEntryPane(
                statusMessage = statusMessage,
                scanState = uiState.scan,
                hasBatchItems = uiState.batchSession.queuedItems.isNotEmpty(),
                onScanMovementLabel = onScanMovementLabel,
                onRetryMovementScan = onRetryMovementScan,
                onDismissMovementScanResult = onDismissMovementScanResult,
                onSearchInventoryBySku = onSearchInventoryBySku,
                onImportComponent = onImportComponent,
                onRecordMovement = onRecordMovement,
            )
        }

        if (uiState.batchSession.queuedItems.isNotEmpty()) {
            item {
                OutlinedButton(onClick = onOpenMovementBatchReview, modifier = Modifier.fillMaxWidth()) {
                    Text(strings.movements.batchReviewTitle)
                }
            }
        }

        item {
            val showDeletedFilter = uiState.activeComponentIds != null &&
                (hiddenDeletedCount > 0 || includeDeletedComponents)
            Row(
                Modifier.fillMaxWidth().padding(bottom = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(strings.movements.resultsSummary(uiState.items.size, uiState.componentCount),
                    Modifier.weight(1f), fontSize = 12.sp, lineHeight = 18.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (showDeletedFilter) {
                    androidx.compose.material3.FilterChip(
                        selected = includeDeletedComponents,
                        onClick = { onIncludeDeletedChange(!includeDeletedComponents) },
                        label = { Text(stringResource(R.string.movements_include_deleted_components, hiddenDeletedCount),
                            fontSize = 12.sp) },
                        modifier = Modifier.testTag("movements_include_deleted_components"),
                    )
                }
            }
        }

        if (uiState.items.isEmpty()) {
            item { RecordsEmpty(onOpenInventory) }

        } else {
            items(uiState.items, key = { it.id }) { movement ->
                VaultMovementLogRow(
                    movement = movement,
                    showRecordMetadata = true,
                    selected = movement.id == uiState.selectedMovementId,
                    storageLocations = storageLocations,
                    showDivider = movement.id != uiState.items.lastOrNull()?.id,
                    componentDeleted = movement.inventoryType == "component" && uiState.activeComponentIds?.let { movement.componentId !in it } == true,
                    onClick = { onSelectMovement(movement.id) },
                )
            }
        }
    }
}

@Composable
private fun MovementQuickEntryPane(
    statusMessage: String,
    scanState: MovementScanUiState,
    hasBatchItems: Boolean,
    onScanMovementLabel: () -> Unit,
    onRetryMovementScan: () -> Unit,
    onDismissMovementScanResult: () -> Unit,
    onSearchInventoryBySku: (String) -> Unit,
    onImportComponent: () -> Unit,
    onRecordMovement: () -> Unit,
) {
    val strings = vaultStrings()
    val colors = MaterialTheme.colorScheme
    val scanActionLabel = if (hasBatchItems) {
        strings.movements.batchContinueAction
    } else {
        strings.movements.quickScanAction
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilledTonalButton(
                onClick = onScanMovementLabel,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                shape = RoundedCornerShape(13.dp),
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = colors.primaryContainer, contentColor = colors.onPrimaryContainer,
                ),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
            ) {
                Icon(androidx.compose.ui.res.painterResource(R.drawable.v2_scan_text), contentDescription = null,
                    modifier = Modifier.padding(end = 5.dp).size(20.dp))
                Text(scanActionLabel, fontSize = 13.sp, textAlign = TextAlign.Center)
            }
            OutlinedButton(
                onClick = onRecordMovement,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                shape = RoundedCornerShape(13.dp),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
            ) {
                Icon(androidx.compose.ui.res.painterResource(R.drawable.v2_pencil), contentDescription = null,
                    modifier = Modifier.padding(end = 5.dp).size(20.dp))
                Text(strings.movements.quickManualAction, fontSize = 13.sp, textAlign = TextAlign.Center)
            }
        }

        when {
            scanState.isResolving -> {
                SectionPane(
                    title = strings.movements.scanResolvingTitle,
                    supporting = strings.movements.scanResolvingSubtitle,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(strokeWidth = 2.dp)
                        Text(
                            text = strings.movements.scanResolvingSubtitle,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            scanState.resolution.matchStatus == MovementScanMatchStatus.InvalidLabel -> {
                SectionPane(
                    title = strings.movements.invalidLabelTitle,
                    supporting = strings.movements.invalidLabelDescription,
                ) {
                    OutlinedButton(
                        onClick = onRetryMovementScan,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(strings.importer.actionRetryScan)
                    }
                    OutlinedButton(
                        onClick = onImportComponent,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(strings.common.actionImport)
                    }
                    OutlinedButton(
                        onClick = {
                            onDismissMovementScanResult()
                            onRecordMovement()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(strings.common.actionRecordMovement)
                    }
                }
            }

            scanState.resolution.matchStatus == MovementScanMatchStatus.NotFound -> {
                SectionPane(
                    title = strings.movements.notFoundTitle,
                    supporting = strings.movements.notFoundDescription,
                ) {
                    scanState.resolution.parsedSku.takeIf { it.isNotBlank() }?.let { sku ->
                        ValueBlock(label = strings.common.fieldSku, value = sku)
                    }
                    scanState.resolution.parsedName.takeIf { it.isNotBlank() }?.let { name ->
                        ValueBlock(label = strings.common.fieldName, value = name)
                    }
                    scanState.resolution.parsedPackageName.takeIf { it.isNotBlank() }?.let { packageName ->
                        ValueBlock(label = strings.common.fieldPackage, value = packageName)
                    }
                    scanState.resolution.parsedLocation.takeIf { it.isNotBlank() }?.let { location ->
                        ValueBlock(label = strings.common.fieldLocation, value = location)
                    }
                    OutlinedButton(
                        onClick = onRetryMovementScan,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(strings.importer.actionRetryScan)
                    }
                    scanState.resolution.parsedSku.takeIf { it.isNotBlank() }?.let { sku ->
                        OutlinedButton(
                            onClick = { onSearchInventoryBySku(sku) },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(strings.common.actionViewInventory)
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            onDismissMovementScanResult()
                            onRecordMovement()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(strings.common.actionRecordMovement)
                    }
                }
            }

            scanState.resolution.matchStatus == MovementScanMatchStatus.Ambiguous -> {
                SectionPane(
                    title = strings.movements.ambiguousTitle,
                    supporting = strings.movements.ambiguousDescription,
                ) {
                    scanState.resolution.parsedSku.takeIf { it.isNotBlank() }?.let { sku ->
                        ValueBlock(label = strings.common.fieldSku, value = sku)
                    }
                    OutlinedButton(
                        onClick = onRetryMovementScan,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(strings.importer.actionRetryScan)
                    }
                    OutlinedButton(
                        onClick = {
                            onDismissMovementScanResult()
                            onRecordMovement()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(strings.common.actionRecordMovement)
                    }
                }
            }

            else -> Unit
        }
    }
}

@Composable
private fun MovementBatchReviewSummaryPane(
    uiState: MovementsUiState,
    onScanMovementLabel: () -> Unit,
    onCommitMovementBatch: () -> Unit,
    onDiscardMovementBatch: () -> Unit,
) {
    val strings = vaultStrings()
    val batchSession = uiState.batchSession

    SectionPane(
        title = strings.movements.batchReviewTitle,
        supporting = strings.movements.batchSummary(
            batchSession.queuedItems.size,
            batchSession.totalScans,
        ),
    ) {
        batchSession.lastQueuedComponentName.takeIf { it.isNotBlank() }?.let { componentName ->
            Text(
                text = strings.movements.batchLastQueued(
                    componentName,
                    batchSession.lastQueuedComponentSku,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        FilledTonalButton(
            onClick = onCommitMovementBatch,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(strings.movements.batchSaveAction)
        }
        OutlinedButton(
            onClick = onScanMovementLabel,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(strings.movements.batchContinueAction)
        }
        OutlinedButton(
            onClick = onDiscardMovementBatch,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(strings.movements.batchDiscardAction)
        }
    }
}

@Composable
private fun MovementBatchQueueItemCard(
    item: MovementBatchQueueItemUiState,
    onMovementTypeChange: (String) -> Unit,
    onQuantityChange: (String) -> Unit,
    onReasonChange: (String) -> Unit,
    onNoteChange: (String) -> Unit,
    onPurchaseChange: (String) -> Unit = {},
    onLocationChange: (String) -> Unit,
    onRemove: () -> Unit,
) {
    val strings = vaultStrings()
    val projectedQuantity = projectedQuantity(item)

    SectionPane(
        title = item.componentName,
        supporting = item.componentSku,
    ) {
        Text(
            text = strings.movements.batchQueuedScanCount(item.scanCount),
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        ValueBlock(label = strings.common.fieldCategory, value = localizedCategoryLabel(item.category))
        ValueBlock(label = strings.common.fieldPackage, value = item.packageName)
        var locationMenuExpanded by rememberSaveable { mutableStateOf(false) }
        androidx.compose.foundation.layout.Box {
            OutlinedButton(onClick = { locationMenuExpanded = true }) {
                Text("${strings.common.fieldLocation}: ${item.locationNames[item.location] ?: item.location} (${item.locationQuantities[item.location] ?: 0})")
            }
            androidx.compose.material3.DropdownMenu(
                expanded = locationMenuExpanded,
                onDismissRequest = { locationMenuExpanded = false },
                modifier = Modifier.heightIn(max = 280.dp),
            ) {
                item.locationQuantities.forEach { (location, quantity) ->
                    androidx.compose.material3.DropdownMenuItem(
                        text = { Text("${item.locationNames[location] ?: location} ($quantity)") },
                        onClick = { onLocationChange(location); locationMenuExpanded = false },
                    )
                }
            }
        }
        ValueBlock(label = strings.movements.currentStockLabel, value = item.currentStock.toString())
        ValueBlock(label = strings.movements.minimumStockLabel, value = item.minStock.toString())
        projectedQuantity?.let { quantity ->
            ValueBlock(label = strings.movements.batchProjectedStockLabel, value = quantity.toString())
        }
        MovementTypeSelector(
            movementType = item.movementType,
            onMovementTypeChange = onMovementTypeChange,
        )
        QuantityInputField(
            value = item.quantityText,
            onValueChange = onQuantityChange,
            modifier = Modifier.fillMaxWidth(),
            label = strings.common.fieldQuantity,
            minimum = if (item.movementType == MovementQuickAction.Adjustment.movementType) Int.MIN_VALUE else 1,
            maximum = if (item.movementType == MovementQuickAction.Outbound.movementType)
                (item.locationQuantities[item.location] ?: 0).coerceAtLeast(0) else Int.MAX_VALUE,
            skipZero = item.movementType == MovementQuickAction.Adjustment.movementType,
        )
        if (item.movementType == "inbound") OutlinedTextField(item.purchaseAmount, onPurchaseChange, label = { Text("实际采购总额（CNY，留空未知）") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(
            value = item.reason,
            onValueChange = onReasonChange,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(strings.common.fieldReason) },
            singleLine = true,
        )
        OutlinedTextField(
            value = item.note,
            onValueChange = onNoteChange,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(strings.common.fieldNote) },
            minLines = 2,
        )
        Text(
            text = strings.forms.movementEditorInstruction,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        item.errorMessage?.takeIf { it.isNotBlank() }?.let { message ->
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        OutlinedButton(
            onClick = onRemove,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(strings.movements.batchRemoveAction)
        }
    }
}

private fun projectedQuantity(
    item: MovementBatchQueueItemUiState,
): Int? {
    val quantity = item.quantityText.toIntOrNull() ?: return null
    return when (item.movementType) {
        MovementQuickAction.Inbound.movementType -> item.currentStock + quantity
        MovementQuickAction.Outbound.movementType -> item.currentStock - quantity
        MovementQuickAction.Adjustment.movementType -> item.currentStock + quantity
        else -> null
    }
}

@Composable
private fun MovementDetailPane(
    movement: StockMovementRecord?,
    storageLocations: List<StorageLocationRecord>,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
) {
    val strings = vaultStrings()

    LazyColumn(
        modifier = modifier.testTag("movement_detail_list"),
        contentPadding = contentPadding,
    ) {
        if (movement == null) {
            item {
                EmptyPane(strings.movements.detailEmpty)
            }
            return@LazyColumn
        }

        item {
            val colors = MaterialTheme.colorScheme
            val transfer = movement.movementType.equals("transfer", ignoreCase = true)
            val unrecorded = stringResource(R.string.movement_detail_unrecorded)
            val source = if (movement.inventoryType == "component") displayLocationName(movement.locationId.orEmpty(), storageLocations, unrecorded)
                else movement.sourceWarehousePath ?: movement.destinationWarehousePath ?: unrecorded
            Column(Modifier.padding(bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(movement.componentName.ifBlank { movement.componentSku }, style = MaterialTheme.typography.titleLarge)
                if (movement.inventoryType == "component" && movement.componentSku.isNotBlank()) Text(movement.componentSku, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = colors.surfaceVariant,
                shape = RoundedCornerShape(15.dp),
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    val quantity = movementRecordQuantity(movement)
                    Text(if (transfer) quantity else "${movementTypeLabel(movement.movementType)} · $quantity",
                        style = MaterialTheme.typography.titleMedium)
                    if (transfer) {
                        Text(stringResource(R.string.movement_detail_total_unchanged),
                            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                }
            }
            SettingsStatusRow(stringResource(if (transfer) R.string.batch_transfer_source
                else R.string.movement_source_location), source)
            if (transfer) {
                SettingsStatusRow(stringResource(R.string.batch_transfer_destination),
                    displayLocationName(movement.destinationLocationId.orEmpty(), storageLocations, unrecorded))
            }
            val unknown = stringResource(R.string.movement_detail_unknown_amount)
            SettingsStatusRow(stringResource(R.string.movement_detail_paid), movement.purchaseAmount ?: unknown)
            SettingsStatusRow(stringResource(R.string.movement_detail_valuation), movement.costAmount ?: unknown)
            SettingsStatusRow(strings.movements.detailHappenedAt, formatShortLocalTimestamp(movement.happenedAt))
            SettingsStatusRow(strings.common.fieldReason, rememberFeatureText().displayStockReason(movement.reason).ifBlank { strings.common.labelNoReasonRecorded })
            SettingsStatusRow(strings.common.fieldNote, movement.note.ifBlank { strings.common.labelNoNote })
            Text(
                strings.movements.updatedAt(formatShortLocalTimestamp(movement.updatedAt)),
                Modifier.padding(vertical = 12.dp), style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun RecordsEmpty(onOpenInventory: (() -> Unit)?) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 37.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Outlined.History, contentDescription = null, modifier = Modifier.size(35.dp),
            tint = colors.onSurfaceVariant)
        Text(stringResource(R.string.v2_records_empty), Modifier.padding(top = 13.dp, bottom = 7.dp),
            fontSize = 16.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
        Text(stringResource(R.string.v2_records_empty_note), fontSize = 13.sp, lineHeight = 19.sp,
            color = colors.onSurfaceVariant, textAlign = TextAlign.Center)
        if (onOpenInventory != null) {
            Button(onClick = onOpenInventory, modifier = Modifier.padding(top = 18.dp).heightIn(min = 48.dp),
                shape = RoundedCornerShape(15.dp)) {
                Text(stringResource(R.string.v2_records_find_component))
            }
        }
    }
}

@Composable
private fun movementRecordQuantity(movement: StockMovementRecord): String =
    rememberFeatureText().movementQuantity(movement) ?: if (movement.movementType.equals("transfer", ignoreCase = true)) {
        stringResource(R.string.v2_log_transfer, movement.quantity)
    } else {
        formatMovementQuantity(movement.quantityChange)
    }

@Composable
internal fun VaultMovementLogRow(
    movement: StockMovementRecord,
    storageLocations: List<StorageLocationRecord>,
    onClick: (() -> Unit)? = null,
    selected: Boolean = false,
    componentDeleted: Boolean = false,
    showDivider: Boolean = true,
    showRecordMetadata: Boolean = false,
) {
    val strings = vaultStrings()
    val colors = MaterialTheme.colorScheme
    val source = if (movement.inventoryType == "component") movement.locationId?.let { displayLocationName(it, storageLocations, "") }.orEmpty() else movement.sourceWarehousePath.orEmpty()
    val destination = if (movement.inventoryType == "component") movement.destinationLocationId?.let { displayLocationName(it, storageLocations, "") }.orEmpty() else movement.destinationWarehousePath.orEmpty()
    val location = listOf(source, destination).filter { it.isNotBlank() }.joinToString(" → ")
    val reason = rememberFeatureText().displayStockReason(movement.reason).ifBlank { strings.common.labelNoReasonRecorded }
    val quantity = movementRecordQuantity(movement)
    Surface(color = if (selected) colors.primaryContainer else colors.background) {
        Column(Modifier.fillMaxWidth().then(if (onClick == null) Modifier else Modifier.clickable(onClick = onClick))) {
            Column(Modifier.padding(vertical = if (showRecordMetadata) 12.dp else 16.dp),
                verticalArrangement = Arrangement.spacedBy(if (showRecordMetadata) 4.dp else 6.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text(movement.componentName.ifBlank { movement.componentSku }, Modifier.weight(1f),
                        fontSize = 14.sp, lineHeight = 21.sp, fontWeight = FontWeight.Medium,
                        maxLines = if (showRecordMetadata) 2 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis)
                    Text(quantity, fontSize = 14.sp, lineHeight = 21.sp,
                        fontWeight = if (showRecordMetadata) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (movement.quantityChange > 0) colors.primary else colors.onSurface)
                }
                val timestamp = formatShortLocalTimestamp(movement.happenedAt)
                if (showRecordMetadata) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (movement.inventoryType == "component" && movement.componentSku.isNotBlank()) Text(movement.componentSku, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        MovementRecordTypeBadge(movement.movementType)
                    }
                    Text(listOf(timestamp, location).filter { it.isNotBlank() }.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    val remarks = listOf(reason, movement.note).filter { it.isNotBlank() }.joinToString(" · ")
                    if (remarks.isNotEmpty()) Text(remarks, style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                } else {
                    val metadata = listOf(location, reason).filter { it.isNotBlank() }.joinToString(" · ")
                    Text(metadata, fontSize = 12.sp, lineHeight = 18.sp, color = colors.onSurfaceVariant)
                    val kind = movementTypeLabel(movement.movementType)
                    Text("$timestamp · $kind", fontSize = 12.sp, lineHeight = 18.sp, color = colors.onSurfaceVariant)
                    if (movement.note.isNotBlank()) Text(movement.note, fontSize = 12.sp, lineHeight = 18.sp, color = colors.onSurfaceVariant)
                }
                if (componentDeleted) {
                    Text(stringResource(R.string.movements_deleted_component), fontSize = 12.sp,
                        lineHeight = 18.sp, color = colors.onSurfaceVariant)
                }
            }
            if (showDivider) HorizontalDivider(color = colors.outlineVariant)
        }
    }
}

@Composable
private fun MovementRecordTypeBadge(type: String) {
    val colors = MaterialTheme.colorScheme
    val warning = LocalVaultWarning.current
    val (background, foreground) = when (type.lowercase()) {
        "inbound" -> colors.primaryContainer to colors.onPrimaryContainer
        "outbound" -> warning.container to warning.foreground
        "transfer" -> colors.secondaryContainer to colors.onSecondaryContainer
        else -> colors.surfaceVariant to colors.onSurfaceVariant
    }
    Surface(shape = RoundedCornerShape(6.dp), color = background, contentColor = foreground) {
        Text(movementTypeLabel(type), modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall)
    }
}
