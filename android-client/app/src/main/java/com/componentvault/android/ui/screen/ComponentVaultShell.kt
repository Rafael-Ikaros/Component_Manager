package com.componentvault.android.ui.screen

import androidx.activity.compose.BackHandler

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.Icons
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffoldDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import com.componentvault.android.model.InventorySortOption
import com.componentvault.android.model.InventoryStockFilter
import com.componentvault.android.model.InventoryUiState
import com.componentvault.android.model.ComponentLabelSeed

@Composable
internal fun ComponentVaultAppShell(
    uiState: InventoryUiState,
    destination: InventoryDestination,
    layoutMode: InventoryLayoutMode,
    onDestinationChange: (InventoryDestination) -> Unit,
    onQueryChange: (String) -> Unit,
    onStockFilterChange: (InventoryStockFilter) -> Unit,
    onCategoryChange: (String?) -> Unit,
    onLocationChange: (String?) -> Unit,
    onScanInventory: () -> Unit = {},
    onSortChange: (InventorySortOption) -> Unit,
    onSelectComponent: (String) -> Unit,
    onOpenComponentDetail: (String) -> Unit,
    onAddComponent: () -> Unit,
    onImportComponent: () -> Unit,
    onGenerateLabel: (String) -> Unit,
    onPrintInventoryGroupLabel: (String, String) -> Unit = { _, _ -> },
    onPrintTypedItemLabel: (ComponentLabelSeed) -> Unit = {},
    onTypedInventoryChanged: () -> Unit = {},
    onOpenBluetoothPrint: () -> Unit = {},
    onPrintSelectedComponents: ((List<String>) -> Unit)? = null,
    onEditComponent: (String) -> Unit,
    onRequestDeleteComponent: (String) -> Unit,
    onBatchTransfer: BatchTransferAction? = null,
    onQuickMovement: QuickMovementAction? = null,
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
    onRecordMovement: (String?) -> Unit,
    onOpenLowStockInventory: () -> Unit,
    onSelectOverviewComponent: (String) -> Unit,
    onOpenMovements: (String?) -> Unit,
    onSelectMovement: (String) -> Unit,
    onOpenMovementDetail: (String) -> Unit,
    onOpenSettingsHome: () -> Unit,
    onOpenSyncSettings: () -> Unit,
    onOpenQuotePricingSettings: () -> Unit = {},
    selectedSettingsSection: SettingsSection?,
    onBackFromSettingsSection: () -> Unit,
    settingsContent: @Composable (PaddingValues) -> Unit,
    snackbarHostState: SnackbarHostState,
) {
    ComponentVaultAppShellContent(
        uiState = uiState,
        destination = destination,
        layoutMode = layoutMode,
        onDestinationChange = onDestinationChange,
        onQueryChange = onQueryChange,
        onStockFilterChange = onStockFilterChange,
        onCategoryChange = onCategoryChange,
        onLocationChange = onLocationChange,
        onScanInventory = onScanInventory,
        onSortChange = onSortChange,
        onSelectComponent = onSelectComponent,
        onOpenComponentDetail = onOpenComponentDetail,
        onAddComponent = onAddComponent,
        onImportComponent = onImportComponent,
        onGenerateLabel = onGenerateLabel,
        onPrintInventoryGroupLabel = onPrintInventoryGroupLabel,
        onPrintTypedItemLabel = onPrintTypedItemLabel,
        onTypedInventoryChanged = onTypedInventoryChanged,
        onOpenBluetoothPrint = onOpenBluetoothPrint,
        onPrintSelectedComponents = onPrintSelectedComponents,
        onEditComponent = onEditComponent,
        onRequestDeleteComponent = onRequestDeleteComponent,
        onBatchTransfer = onBatchTransfer,
        onQuickMovement = onQuickMovement,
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
        onRecordMovement = onRecordMovement,
        onOpenLowStockInventory = onOpenLowStockInventory,
        onSelectOverviewComponent = onSelectOverviewComponent,
        onOpenMovements = onOpenMovements,
        onSelectMovement = onSelectMovement,
        onOpenMovementDetail = onOpenMovementDetail,
        onOpenSettingsHome = onOpenSettingsHome,
        onOpenSyncSettings = onOpenSyncSettings,
        onOpenQuotePricingSettings = onOpenQuotePricingSettings,
        selectedSettingsSection = selectedSettingsSection,
        onBackFromSettingsSection = onBackFromSettingsSection,
        settingsContent = settingsContent,
        snackbarHostState = snackbarHostState,
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun ComponentVaultAppShellContent(
    uiState: InventoryUiState,
    destination: InventoryDestination,
    layoutMode: InventoryLayoutMode,
    onDestinationChange: (InventoryDestination) -> Unit,
    onQueryChange: (String) -> Unit,
    onStockFilterChange: (InventoryStockFilter) -> Unit,
    onCategoryChange: (String?) -> Unit,
    onLocationChange: (String?) -> Unit,
    onScanInventory: () -> Unit = {},
    onSortChange: (InventorySortOption) -> Unit,
    onSelectComponent: (String) -> Unit,
    onOpenComponentDetail: (String) -> Unit,
    onAddComponent: () -> Unit,
    onImportComponent: () -> Unit,
    onGenerateLabel: (String) -> Unit,
    onPrintInventoryGroupLabel: (String, String) -> Unit = { _, _ -> },
    onPrintTypedItemLabel: (ComponentLabelSeed) -> Unit = {},
    onTypedInventoryChanged: () -> Unit = {},
    onOpenBluetoothPrint: () -> Unit = {},
    onPrintSelectedComponents: ((List<String>) -> Unit)? = null,
    onEditComponent: (String) -> Unit,
    onRequestDeleteComponent: (String) -> Unit,
    onBatchTransfer: BatchTransferAction? = null,
    onQuickMovement: QuickMovementAction? = null,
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
    onRecordMovement: (String?) -> Unit,
    onOpenLowStockInventory: () -> Unit,
    onSelectOverviewComponent: (String) -> Unit,
    onOpenMovements: (String?) -> Unit,
    onSelectMovement: (String) -> Unit,
    onOpenMovementDetail: (String) -> Unit,
    onOpenSettingsHome: () -> Unit,
    onOpenSyncSettings: () -> Unit,
    onOpenQuotePricingSettings: () -> Unit = {},
    selectedSettingsSection: SettingsSection? = null,
    onBackFromSettingsSection: () -> Unit = {},
    settingsContent: @Composable (PaddingValues) -> Unit = {},
    snackbarHostState: SnackbarHostState? = null,
) {
    val strings = vaultStrings()
    val title = if (
        destination == InventoryDestination.Settings &&
        selectedSettingsSection != null &&
        !layoutMode.showsListDetail
    ) {
        selectedSettingsSection.title(strings)
    } else {
        strings.shell.destinationLabel(destination)
    }
    val effectiveSnackbarHostState = snackbarHostState ?: remember { SnackbarHostState() }
    val destinationStateHolder = rememberSaveableStateHolder()
    val quotePageVisible = remember { mutableStateOf(false) }
    BackHandler(enabled = quotePageVisible.value) { quotePageVisible.value = false }

    val topBar: @Composable () -> Unit = {
        TopAppBar(
            title = { Text(if (quotePageVisible.value) "3D 打印报价计算器" else title,
                style = if (quotePageVisible.value) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge) },
            navigationIcon = {
                if (quotePageVisible.value) {
                    androidx.compose.material3.TextButton(onClick = { quotePageVisible.value = false }) { Text(strings.common.actionBack) }
                } else if (destination == InventoryDestination.Settings && selectedSettingsSection != null && !layoutMode.showsListDetail) {
                    androidx.compose.material3.TextButton(onClick = onBackFromSettingsSection) {
                        Text(strings.common.actionBack)
                    }
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.background,
            ),
            actions = {
                if (destination == InventoryDestination.FilamentInventory && !quotePageVisible.value) {
                    androidx.compose.material3.TextButton(onClick = { quotePageVisible.value = true }) {
                        Text("报价计算器", style = MaterialTheme.typography.labelLarge)
                    }
                }
                if (uiState.isBusy) {
                    CircularProgressIndicator(
                        modifier = Modifier
                            .padding(end = 8.dp)
                            .size(20.dp),
                        strokeWidth = 2.dp,
                    )
                }
            },
        )
    }

    val floatingActionButton: @Composable () -> Unit = {
        when (destination) {
            InventoryDestination.Inventory -> {
                ExtendedFloatingActionButton(
                    onClick = onAddComponent,
                    text = { Text(strings.common.actionImport) },
                    icon = { Icon(destination.icon, contentDescription = null) },
                )
            }

            else -> Unit
        }
    }

    val adaptiveNavigationType = NavigationSuiteScaffoldDefaults.calculateFromAdaptiveInfo(currentWindowAdaptiveInfo())
    // IME padding belongs to the page. Release the bottom bar's layout space while the
    // keyboard covers it, otherwise that reserved space becomes a gap above the IME.
    val density = LocalDensity.current
    val imeOccludesBottom = WindowInsets.isImeVisible &&
        WindowInsets.ime.getBottom(density) > WindowInsets.navigationBars.getBottom(density)
    val navigationType = if (adaptiveNavigationType == NavigationSuiteType.NavigationBar && imeOccludesBottom) {
        NavigationSuiteType.None
    } else {
        adaptiveNavigationType
    }
    NavigationSuiteScaffold(
        layoutType = navigationType,
        navigationSuiteItems = {
            InventoryDestination.entries.forEach { item ->
                val label = strings.shell.destinationLabel(item)
                item(
                    selected = destination == item,
                    onClick = { quotePageVisible.value = false; onDestinationChange(item) },
                    icon = { Icon(item.icon, contentDescription = label) },
                    label = { Text(label) },
                )
            }
        },
        containerColor = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
    ) {
        Scaffold(
            topBar = topBar,
            floatingActionButton = floatingActionButton,
            snackbarHost = { SnackbarHost(effectiveSnackbarHostState) },
            containerColor = MaterialTheme.colorScheme.background,
        ) { padding ->
            Box(Modifier.fillMaxSize().then(pageEntranceMotion(destination))) {
                destinationStateHolder.SaveableStateProvider(destination.name) {
                    if (quotePageVisible.value) {
                        FilamentQuoteWorkspaceScreen(onOpenPricingSettings = { quotePageVisible.value = false; onOpenQuotePricingSettings() }, modifier = Modifier.padding(padding))
                    } else ShellContent(
                        contentPadding = padding,
                        uiState = uiState,
                        destination = destination,
                        layoutMode = layoutMode,
                        onQueryChange = onQueryChange,
                        onStockFilterChange = onStockFilterChange,
                        onCategoryChange = onCategoryChange,
                        onLocationChange = onLocationChange,
                        onScanInventory = onScanInventory,
                        onSortChange = onSortChange,
                        onSelectComponent = onSelectComponent,
                        onOpenComponentDetail = onOpenComponentDetail,
                        onImportComponent = onImportComponent,
                        onGenerateLabel = onGenerateLabel,
                        onPrintInventoryGroupLabel = onPrintInventoryGroupLabel,
                        onPrintTypedItemLabel = onPrintTypedItemLabel,
                        onTypedInventoryChanged = onTypedInventoryChanged,
                        onOpenBluetoothPrint = onOpenBluetoothPrint,
                        onPrintSelectedComponents = onPrintSelectedComponents,
                        onEditComponent = onEditComponent,
                        onRequestDeleteComponent = onRequestDeleteComponent,
                        onBatchTransfer = onBatchTransfer,
                        onQuickMovement = onQuickMovement,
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
                        onRecordMovement = onRecordMovement,
                        onOpenLowStockInventory = onOpenLowStockInventory,
                        onSelectOverviewComponent = onSelectOverviewComponent,
                        onOpenMovements = onOpenMovements,
                        onSelectMovement = onSelectMovement,
                        onOpenMovementDetail = onOpenMovementDetail,
                        onOpenSettings = onOpenSettingsHome,
                        onOpenSyncSettings = onOpenSyncSettings,
                        settingsContent = settingsContent,
                    )
                }
            }
        }
    }
}

@Composable
private fun ShellContent(
    contentPadding: PaddingValues,
    uiState: InventoryUiState,
    destination: InventoryDestination,
    layoutMode: InventoryLayoutMode,
    onQueryChange: (String) -> Unit,
    onStockFilterChange: (InventoryStockFilter) -> Unit,
    onCategoryChange: (String?) -> Unit,
    onLocationChange: (String?) -> Unit,
    onScanInventory: () -> Unit,
    onSortChange: (InventorySortOption) -> Unit,
    onSelectComponent: (String) -> Unit,
    onOpenComponentDetail: (String) -> Unit,
    onImportComponent: () -> Unit,
    onGenerateLabel: (String) -> Unit,
    onPrintInventoryGroupLabel: (String, String) -> Unit,
    onPrintTypedItemLabel: (ComponentLabelSeed) -> Unit,
    onTypedInventoryChanged: () -> Unit,
    onOpenBluetoothPrint: () -> Unit,
    onPrintSelectedComponents: ((List<String>) -> Unit)?,
    onEditComponent: (String) -> Unit,
    onRequestDeleteComponent: (String) -> Unit,
    onBatchTransfer: BatchTransferAction?,
    onQuickMovement: QuickMovementAction?,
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
    onRecordMovement: (String?) -> Unit,
    onOpenLowStockInventory: () -> Unit,
    onSelectOverviewComponent: (String) -> Unit,
    onOpenMovements: (String?) -> Unit,
    onSelectMovement: (String) -> Unit,
    onOpenMovementDetail: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenSyncSettings: () -> Unit,
    settingsContent: @Composable (PaddingValues) -> Unit,
) {
    when (destination) {
        InventoryDestination.FilamentInventory -> TypedInventoryScreen(
            contentPadding = contentPadding,
            inventoryType = "filament",
            onPrintGroupLabel = onPrintInventoryGroupLabel,
            onPrintTypedItemLabel = onPrintTypedItemLabel,
            onInventoryChanged = onTypedInventoryChanged,
        )

        InventoryDestination.PartsInventory -> TypedInventoryScreen(
            contentPadding = contentPadding,
            inventoryType = "parts",
            onPrintGroupLabel = onPrintInventoryGroupLabel,
            onPrintTypedItemLabel = onPrintTypedItemLabel,
            onInventoryChanged = onTypedInventoryChanged,
        )

        InventoryDestination.Inventory -> InventoryContent(
            contentPadding = contentPadding,
            uiState = uiState.inventory,
            statusMessage = uiState.statusMessage,
            layoutMode = layoutMode,
            onQueryChange = onQueryChange,
            onStockFilterChange = onStockFilterChange,
            onCategoryChange = onCategoryChange,
            onLocationChange = onLocationChange,
            onScanInventory = onScanInventory,
            onSortChange = onSortChange,
            onSelectComponent = onSelectComponent,
            onOpenComponentDetail = onOpenComponentDetail,
            onImportComponent = onImportComponent,
            onGenerateLabel = onGenerateLabel,
            onOpenBluetoothPrint = onOpenBluetoothPrint,
            onPrintSelectedComponents = onPrintSelectedComponents,
            onEditComponent = onEditComponent,
            onRequestDeleteComponent = onRequestDeleteComponent,
            onBatchTransfer = onBatchTransfer,
            onQuickMovement = onQuickMovement,
            onRecordMovement = { componentId -> onRecordMovement(componentId) },
        )

        InventoryDestination.Movements -> MovementsContent(
            contentPadding = contentPadding,
            uiState = uiState.movements,
            statusMessage = uiState.statusMessage,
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
            onRecordMovement = { onRecordMovement(uiState.inventory.list.selectedComponentId) },
        )

        InventoryDestination.Overview -> OverviewContent(
            contentPadding = contentPadding,
            uiState = uiState.overview,
            storageLocations = uiState.inventory.storageLocations,
            syncConfiguration = uiState.syncConfiguration,
            statusMessage = uiState.statusMessage,
            onOpenLowStock = onOpenLowStockInventory,
            onSelectLowStockComponent = onSelectOverviewComponent,
            onOpenMovements = { onOpenMovements(null) },
            onSelectMovement = { movementId -> onOpenMovements(movementId) },
            onOpenSettings = onOpenSettings,
            onOpenSyncSettings = onOpenSyncSettings,
        )

        InventoryDestination.Settings -> settingsContent(contentPadding)
    }
}
