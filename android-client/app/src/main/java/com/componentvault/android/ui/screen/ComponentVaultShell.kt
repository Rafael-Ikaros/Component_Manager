package com.componentvault.android.ui.screen

import androidx.activity.compose.BackHandler

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffoldDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import com.componentvault.android.R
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
    onPackageChange: (String?) -> Unit = {},
    onClearFilters: () -> Unit = {},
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
    onOpenBom: () -> Unit = {},
    onOpenWarehouseTree: () -> Unit = {},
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
    settingsTwoPane: Boolean = layoutMode.showsListDetail,
    onDetailAction: ((String, InventoryDetailAction) -> Unit)? = null,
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
        onPackageChange = onPackageChange,
        onClearFilters = onClearFilters,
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
        onOpenBom = onOpenBom,
        onOpenWarehouseTree = onOpenWarehouseTree,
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
        settingsTwoPane = settingsTwoPane,
        onDetailAction = onDetailAction,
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
    onPackageChange: (String?) -> Unit = {},
    onClearFilters: () -> Unit = {},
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
    onOpenBom: () -> Unit = {},
    onOpenWarehouseTree: () -> Unit = {},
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
    settingsTwoPane: Boolean = layoutMode.showsListDetail,
    onDetailAction: ((String, InventoryDetailAction) -> Unit)? = null,
) {
    val strings = vaultStrings()
    val inventoryLabel = stringResource(R.string.vault_inventory_tab)
    val settingsDetail = selectedSettingsSection.takeIf {
        destination == InventoryDestination.Settings && !settingsTwoPane
    }
    val title = settingsDetail?.title(strings) ?: strings.shell.destinationLabel(destination)
    val colors = MaterialTheme.colorScheme
    val effectiveSnackbarHostState = snackbarHostState ?: remember { SnackbarHostState() }
    val destinationStateHolder = rememberSaveableStateHolder()
    val quotePageVisible = rememberSaveable(destination) { mutableStateOf(false) }
    BackHandler(enabled = quotePageVisible.value) { quotePageVisible.value = false }
    val selectionMode = rememberSaveable { mutableStateOf(false) }
    val filamentEnabled = uiState.appPreferences.enableFilamentInventory
    val effectiveDestination = if (!filamentEnabled && destination == InventoryDestination.FilamentInventory) {
        InventoryDestination.Inventory
    } else destination
    val subTab = effectiveDestination.inventorySubTab
    val lastInventoryTab = rememberSaveable { mutableStateOf(InventorySubTab.Components) }
    androidx.compose.runtime.LaunchedEffect(subTab) { if (subTab != null) lastInventoryTab.value = subTab }
    androidx.compose.runtime.LaunchedEffect(filamentEnabled, destination, quotePageVisible.value) {
        if (!filamentEnabled) {
            if (lastInventoryTab.value == InventorySubTab.Filament) {
                lastInventoryTab.value = InventorySubTab.Components
            }
            if (quotePageVisible.value) quotePageVisible.value = false
            if (destination == InventoryDestination.FilamentInventory) {
                onDestinationChange(InventoryDestination.Inventory)
            }
        }
    }
    val navigateTo: (InventoryDestination) -> Unit = { item ->
        quotePageVisible.value = false
        onDestinationChange(
            if (!filamentEnabled && item == InventoryDestination.FilamentInventory) InventoryDestination.Inventory else item,
        )
    }
    val navigatePrimary: (InventoryDestination) -> Unit = { item ->
        val savedTab = lastInventoryTab.value.takeUnless { !filamentEnabled && it == InventorySubTab.Filament }
            ?: InventorySubTab.Components
        navigateTo(if (item == InventoryDestination.Inventory) (subTab ?: savedTab).destination else item)
    }
    val dockAddRequested = remember(destination, quotePageVisible.value) { mutableStateOf(false) }
    val fabExpanded = remember(destination, quotePageVisible.value) { mutableStateOf(true) }

    val topBar: @Composable () -> Unit = {
        Column {
            VaultCompactTopBar(
                title = when {
                    quotePageVisible.value -> stringResource(R.string.quote_calculator_title)
                    subTab != null -> stringResource(R.string.vault_inventory_tab)
                    else -> title
                },
                subtitle = settingsDetail?.caption(),
                onBack = if (quotePageVisible.value) ({ quotePageVisible.value = false })
                    else onBackFromSettingsSection.takeIf { settingsDetail != null },
                actions = {
                    if (!quotePageVisible.value) {
                        when (subTab) {
                            InventorySubTab.Components -> ComponentInventoryTopActions(
                                onScanInventory, onOpenBom, onOpenBluetoothPrint, selectionMode,
                                onBatchTransfer != null || onPrintSelectedComponents != null,
                            )
                            InventorySubTab.Filament -> if (filamentEnabled) {
                                IconButton(onClick = { quotePageVisible.value = true }) {
                                    Icon(painterResource(R.drawable.v2_file_spreadsheet), stringResource(R.string.quote_calculator_action))
                                }
                            }
                            InventorySubTab.Parts -> IconButton(onClick = onOpenWarehouseTree) {
                                Icon(painterResource(R.drawable.v2_warehouse), stringResource(R.string.vault_warehouse_groups))
                            }
                            null -> Unit
                        }
                    }
                    if (uiState.isBusy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                },
            )
            if (subTab != null && !quotePageVisible.value) InventorySubTabs(subTab, uiState, navigateTo, showFilament = filamentEnabled)
        }
    }

    val adaptiveNavigationType = NavigationSuiteScaffoldDefaults.calculateFromAdaptiveInfo(currentWindowAdaptiveInfo())
    // IME padding belongs to the page. Release the bottom bar's layout space while the
    // keyboard covers it, otherwise that reserved space becomes a gap above the IME.
    val density = LocalDensity.current
    val imeOccludesBottom = WindowInsets.isImeVisible &&
        WindowInsets.ime.getBottom(density) > WindowInsets.navigationBars.getBottom(density)
    val usesBottomNavigation = adaptiveNavigationType == NavigationSuiteType.NavigationBar
    val showPhoneNavigation = usesBottomNavigation && !imeOccludesBottom && settingsDetail == null
    val navigationType = if (usesBottomNavigation) NavigationSuiteType.None else adaptiveNavigationType
    val showInventoryAction = subTab != null && !quotePageVisible.value && !imeOccludesBottom &&
        (subTab != InventorySubTab.Components || !selectionMode.value)
    val navigationItemColors = NavigationSuiteDefaults.itemColors(
        navigationRailItemColors = NavigationRailItemDefaults.colors(
            indicatorColor = colors.primaryContainer,
            selectedIconColor = colors.onPrimaryContainer,
            selectedTextColor = colors.primary,
        ),
    )
    NavigationSuiteScaffold(
        layoutType = navigationType,
        navigationSuiteItems = {
            primaryInventoryDestinations.forEach { item ->
                val label = if (item == InventoryDestination.Inventory) inventoryLabel else strings.shell.destinationLabel(item)
                item(
                    selected = destination.primaryDestination == item,
                    onClick = { navigatePrimary(item) },
                    icon = { Icon(item.icon, contentDescription = label) },
                    label = { Text(label) },
                    colors = navigationItemColors,
                )
            }
        },
        containerColor = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
    ) {
        Scaffold(
            topBar = topBar,
            bottomBar = {
                if (showPhoneNavigation) {
                    VaultBottomNavigation(destination, navigatePrimary)
                }
            },
            floatingActionButton = {
                if (showInventoryAction) {
                    InventoryAddImportFloatingActionButton(
                        onClick = if (subTab == InventorySubTab.Components) onAddComponent else {
                            { dockAddRequested.value = true }
                        },
                        expanded = fabExpanded.value,
                    )
                }
            },
            snackbarHost = { SnackbarHost(effectiveSnackbarHostState) },
            containerColor = MaterialTheme.colorScheme.background,
        ) { padding ->
            Box(Modifier.fillMaxSize().then(pageEntranceMotion(effectiveDestination))) {
                destinationStateHolder.SaveableStateProvider(effectiveDestination.name) {
                    if (quotePageVisible.value && filamentEnabled) {
                        FilamentQuoteWorkspaceScreen(modifier = Modifier.padding(padding))
                    } else ShellContent(
                        contentPadding = padding,
                        uiState = uiState,
                        destination = effectiveDestination,
                        inventorySelectionMode = selectionMode,
                        layoutMode = layoutMode,
                        onAddActionExpandedChange = { fabExpanded.value = it },
                        dockAddRequested = dockAddRequested.value,
                        onDockAddHandled = { dockAddRequested.value = false },
                        snackbarHostState = effectiveSnackbarHostState,
                        onQueryChange = onQueryChange,
                        onStockFilterChange = onStockFilterChange,
                        onCategoryChange = onCategoryChange,
                        onLocationChange = onLocationChange,
                        onPackageChange = onPackageChange,
                        onClearFilters = onClearFilters,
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
                        onDetailAction = onDetailAction,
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
                        onOpenInventory = { navigateTo(InventoryDestination.Inventory) },
                        onOpenBomFromOverview = onOpenBom,
                        onOpenTypedInventory = navigateTo,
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
internal fun VaultScreenHeader(
    title: String, caption: String? = null, onBack: (() -> Unit)? = null,
    horizontalPadding: Dp? = null, actions: @Composable () -> Unit = {},
) = VaultCompactTopBar(title, onBack, caption, horizontalPadding = horizontalPadding ?: 12.dp) { actions() }

@Composable
private fun ComponentInventoryTopActions(
    onScan: () -> Unit, onBom: () -> Unit, onPrint: () -> Unit, selection: MutableState<Boolean>, canSelect: Boolean,
) {
    val expanded = remember { mutableStateOf(false) }
    IconButton(onClick = onScan, modifier = Modifier.testTag("inventory_header_scan")) {
        Icon(painterResource(R.drawable.v2_scan_text), stringResource(R.string.vault_scan_lookup), Modifier.size(21.dp))
    }
    if (canSelect) {
        IconButton(onClick = { selection.value = !selection.value }, modifier = Modifier.testTag("inventory_header_select")) {
            Icon(painterResource(if (selection.value) R.drawable.v2_x else R.drawable.v2_check),
                stringResource(if (selection.value) R.string.action_cancel else R.string.inventory_ui_select), Modifier.size(21.dp))
        }
    }
    Box {
        IconButton(onClick = { expanded.value = true }) {
            Icon(painterResource(R.drawable.v2_ellipsis_vertical), stringResource(R.string.vault_inventory_tools), Modifier.size(21.dp))
        }
        DropdownMenu(expanded = expanded.value, onDismissRequest = { expanded.value = false }) {
            DropdownMenuItem(text = { Text(stringResource(R.string.vault_bom_pick)) }, onClick = { expanded.value = false; onBom() })
            DropdownMenuItem(text = { Text(stringResource(R.string.label_tool_title)) }, onClick = { expanded.value = false; onPrint() })
        }
    }
}

@Composable
private fun InventorySubTabs(
    selected: InventorySubTab,
    ui: InventoryUiState,
    navigate: (InventoryDestination) -> Unit,
    showFilament: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    val visibleTabs = if (showFilament) InventorySubTab.entries else InventorySubTab.entries.filter { it != InventorySubTab.Filament }
    Row(Modifier.fillMaxWidth().padding(start = inventoryContentEdge(), end = inventoryContentEdge(), bottom = 6.dp)
        .background(colors.surfaceContainer, RoundedCornerShape(11.dp)).selectableGroup().testTag("inventory_subtabs")) {
        visibleTabs.forEach { tab ->
            val count = when (tab) {
                InventorySubTab.Components -> ui.inventory.totalComponentCount
                InventorySubTab.Filament -> ui.overview.filamentRecordCount
                InventorySubTab.Parts -> ui.overview.partsRecordCount
            }
            val active = tab == selected
            val label = stringResource(R.string.vault_warehouse_segment, stringResource(tab.label), count)
            Box(Modifier.weight(1f).padding(2.dp).heightIn(min = 36.dp)
                .background(if (active) colors.primaryContainer else colors.surfaceContainer, RoundedCornerShape(9.dp))
                .selectable(active, role = Role.Tab, onClick = { navigate(tab.destination) })
                .testTag("inventory_subtab_" + tab.name).padding(horizontal = 3.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center) {
                Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium,
                    color = if (active) colors.onPrimaryContainer else colors.onSurfaceVariant)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun VaultBottomNavigation(destination: InventoryDestination, onDestinationChange: (InventoryDestination) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val strings = vaultStrings()
    Column(Modifier.fillMaxWidth().background(colors.background).windowInsetsPadding(WindowInsets.navigationBars)
        .testTag("vault_bottom_navigation")) {
        HorizontalDivider(color = colors.outlineVariant)
        Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            primaryInventoryDestinations.forEach { item ->
                val selected = destination.primaryDestination == item
                val label = if (item == InventoryDestination.Inventory) stringResource(R.string.vault_inventory_tab)
                    else strings.shell.destinationLabel(item)
                val tint = if (selected) colors.primary else colors.onSurfaceVariant
                val icon = when (item) {
                    InventoryDestination.Overview -> R.drawable.v2_home
                    InventoryDestination.Inventory -> R.drawable.v2_boxes
                    InventoryDestination.Movements -> R.drawable.v2_arrow_left_right
                    InventoryDestination.Settings -> R.drawable.v2_sliders_horizontal
                    InventoryDestination.FilamentInventory, InventoryDestination.PartsInventory -> R.drawable.v2_boxes
                }
                Column(Modifier.weight(1f).heightIn(min = 56.dp)
                    .selectable(selected, role = Role.Tab, onClick = { onDestinationChange(item) })
                    .semantics { contentDescription = label }.padding(vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Box(Modifier.width(50.dp).height(26.dp)
                        .background(if (selected) colors.primaryContainer else colors.background, RoundedCornerShape(16.dp)),
                        contentAlignment = Alignment.Center) {
                        Icon(painterResource(icon), null, Modifier.size(17.dp), tint = tint)
                    }
                    Text(label, modifier = Modifier.fillMaxWidth(), color = tint,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, lineHeight = 15.sp),
                        maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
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
    inventorySelectionMode: MutableState<Boolean>,
    layoutMode: InventoryLayoutMode,
    onAddActionExpandedChange: (Boolean) -> Unit,
    dockAddRequested: Boolean,
    onDockAddHandled: () -> Unit,
    snackbarHostState: SnackbarHostState,
    onQueryChange: (String) -> Unit,
    onStockFilterChange: (InventoryStockFilter) -> Unit,
    onCategoryChange: (String?) -> Unit,
    onLocationChange: (String?) -> Unit,
    onPackageChange: (String?) -> Unit = {},
    onClearFilters: () -> Unit = {},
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
    onDetailAction: ((String, InventoryDetailAction) -> Unit)?,
    onOpenInventory: () -> Unit,
    onOpenTypedInventory: (InventoryDestination) -> Unit,
    onOpenBomFromOverview: () -> Unit,
) {
    when (destination) {
        InventoryDestination.FilamentInventory -> TypedInventoryScreen(
            contentPadding = contentPadding,
            inventoryType = "filament",
            dockAction = true,
            dockAddRequested = dockAddRequested,
            onDockAddHandled = onDockAddHandled,
            onAddActionExpandedChange = onAddActionExpandedChange,
            snackbarHostState = snackbarHostState,
            onPrintGroupLabel = onPrintInventoryGroupLabel,
            onPrintTypedItemLabel = onPrintTypedItemLabel,
            onInventoryChanged = onTypedInventoryChanged,
        )

        InventoryDestination.PartsInventory -> TypedInventoryScreen(
            contentPadding = contentPadding,
            inventoryType = "parts",
            dockAction = true,
            dockAddRequested = dockAddRequested,
            onDockAddHandled = onDockAddHandled,
            onAddActionExpandedChange = onAddActionExpandedChange,
            snackbarHostState = snackbarHostState,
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
            onPackageChange = onPackageChange,
            onClearFilters = onClearFilters,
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
            onDetailAction = onDetailAction,
            onRecordMovement = { componentId -> onRecordMovement(componentId) },
            lowStockCount = uiState.inventory.lowStockComponentCount ?: uiState.overview.lowStockCount,
            selectionModeState = inventorySelectionMode,
            onAddActionExpandedChange = onAddActionExpandedChange,
            headerActionsAvailable = true,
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
            onOpenInventory = onOpenInventory,
            storageLocations = uiState.inventory.storageLocations,
            includeFilament = uiState.appPreferences.enableFilamentInventory,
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
            onOpenInventory = onOpenInventory,
            onOpenTypedInventory = onOpenTypedInventory,
            onScanInventory = onScanInventory,
            onScanMovement = onScanMovementLabel,
            onOpenBom = onOpenBomFromOverview,
            includeFilament = uiState.appPreferences.enableFilamentInventory,
        )

        InventoryDestination.Settings -> settingsContent(contentPadding)
    }
}
