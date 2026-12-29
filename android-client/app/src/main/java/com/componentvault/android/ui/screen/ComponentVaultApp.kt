package com.componentvault.android.ui.screen

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.res.stringResource
import com.componentvault.android.R
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import com.componentvault.android.data.ComponentImportParser
import com.componentvault.android.data.LabelPrintQueueCodec
import com.componentvault.android.data.LocationQrCodec
import com.componentvault.android.data.WarehouseTreeRepository
import com.componentvault.android.model.ComponentDraft
import com.componentvault.android.model.ComponentRecord
import com.componentvault.android.model.ComponentImportCandidate
import com.componentvault.android.model.ComponentLabelSeed
import com.componentvault.android.model.InventoryStockFilter
import com.componentvault.android.model.OperationResult
import com.componentvault.android.model.StorageLocationRecord
import com.componentvault.android.model.toLabelSeed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject

private val LabelSeedSaver = Saver<ComponentLabelSeed?, String>(
    save = { seed -> seed?.let { LabelPrintQueueCodec.encodeSeed(it).toString() } ?: "" },
    restore = { json -> json.takeIf(String::isNotEmpty)?.let { LabelPrintQueueCodec.decodeSeed(JSONObject(it)) } },
)

@Composable
fun ComponentVaultApp(viewModel: InventoryViewModel) {
    ComponentVaultApp(viewModel, rememberInventoryLayoutMode())
}

@Composable
internal fun ComponentVaultApp(
    viewModel: InventoryViewModel,
    layoutMode: InventoryLayoutMode,
) {
    val uiState = viewModel.uiState
    val strings = runtimeComponentVaultStrings()
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val shellStateHolder = rememberSaveableStateHolder()
    val componentSaveCoordinator = remember(viewModel) {
        ComponentSaveCoordinator(
            saveComponent = viewModel::saveComponent,
            saveImportedComponent = { draft, candidate, complete ->
                viewModel.saveImportedComponent(draft, candidate, complete)
            },
            findExistingImportTarget = viewModel::findExistingImportTarget,
            appendImportedStock = viewModel::appendImportedStock,
        )
    }
    var lastHandledStatusMessage by rememberSaveable { mutableStateOf(uiState.statusMessage) }

    LaunchedEffect(uiState.statusMessage) {
        val message = uiState.statusMessage
        if (message.isNotBlank() && message != lastHandledStatusMessage) {
            lastHandledStatusMessage = message
            snackbarHostState.showSnackbar(message)
        }
    }

    var destination by rememberSaveable { mutableStateOf(InventoryDestination.Overview) }
    var compactDetailComponentId by rememberSaveable { mutableStateOf<String?>(null) }
    var compactMovementDetailId by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedSettingsSectionName by rememberSaveable { mutableStateOf<String?>(null) }
    var settingsTwoPane by remember(layoutMode) { mutableStateOf(false) }
    var componentEditorVisible by rememberSaveable { mutableStateOf(false) }
    var componentEditorTargetId by rememberSaveable { mutableStateOf<String?>(null) }
    var componentEditorExpectedUpdatedAt by rememberSaveable { mutableStateOf<String?>(null) }
    var movementEditorVisible by rememberSaveable { mutableStateOf(false) }
    var movementBatchReviewVisible by rememberSaveable { mutableStateOf(false) }
    var movementScanModeVisible by rememberSaveable { mutableStateOf(false) }
    var lastObservedBatchScans by rememberSaveable {
        mutableIntStateOf(uiState.movements.batchSession.totalScans)
    }
    var movementEditorTargetId by rememberSaveable { mutableStateOf<String?>(null) }
    var movementEditorInitialType by rememberSaveable { mutableStateOf<String?>(null) }
    var movementEditorAllowManualSelection by rememberSaveable { mutableStateOf(true) }
    var importSurfaceVisible by rememberSaveable { mutableStateOf(false) }
    var bomImportVisible by rememberSaveable { mutableStateOf(false) }
    var bomImportInitialMode by rememberSaveable { mutableStateOf<BomImportMode?>(null) }
    var storageLocationsVisible by rememberSaveable { mutableStateOf(false) }
    var warehouseManagementPage by key("warehouse-management-page") {
        rememberSaveable { mutableStateOf(WarehouseManagementPage.Components) }
    }
    var inventoryScannerVisible by rememberSaveable { mutableStateOf(false) }
    var inventoryScanMessage by remember { mutableStateOf<String?>(null) }
    var inventoryBackupVisible by rememberSaveable { mutableStateOf(false) }
    var stockMigrationVisible by rememberSaveable { mutableStateOf(false) }
    var warehouseBatchVisible by rememberSaveable { mutableStateOf(false) }
    var brandSuffixVisible by rememberSaveable { mutableStateOf(false) }
    var stockMigrationOffer by rememberSaveable { mutableStateOf(false) }
    var stockMigrationOfferChecked by rememberSaveable { mutableStateOf(false) }
    var syncConflictReviewVisible by rememberSaveable { mutableStateOf(false) }
    var batchJlcVisible by rememberSaveable { mutableStateOf(false) }
    var deleteTargetId by rememberSaveable { mutableStateOf<String?>(null) }
    var showAddEntrySheet by rememberSaveable { mutableStateOf(false) }
    var componentEditorPhotoFirst by rememberSaveable { mutableStateOf(false) }
    var componentEditorInitialDraft by rememberSaveable(stateSaver = ComponentDraftSaver) { mutableStateOf<ComponentDraft?>(null) }
    var componentEditorImportCandidate by rememberSaveable(stateSaver = ComponentImportCandidateSaver) { mutableStateOf<ComponentImportCandidate?>(null) }
    var labelPrintSeed by rememberSaveable(stateSaver = LabelSeedSaver) { mutableStateOf<ComponentLabelSeed?>(null) }
    var labelPrintVisible by rememberSaveable { mutableStateOf(false) }
    var labelPrintEntry by rememberSaveable { mutableStateOf(LabelPrintEntry.Default) }
    var labelPrintComponentIds by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var labelToolPickerVisible by rememberSaveable { mutableStateOf(false) }
    var locationLabelPickerVisible by rememberSaveable { mutableStateOf(false) }
    var labelToolTemplate by rememberSaveable { mutableStateOf(LabelToolTemplate.Component) }
    var labelPrintFromToolPicker by rememberSaveable { mutableStateOf(false) }
    var locationLabelTargetId by rememberSaveable { mutableStateOf<String?>(null) }
    var inventoryGroupLabelTitle by rememberSaveable { mutableStateOf<String?>(null) }
    var inventoryGroupLabelPayload by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(uiState.inventory.isLoaded, uiState.isBusy) {
        if (uiState.inventory.isLoaded && !uiState.isBusy && !stockMigrationOfferChecked) {
            try {
                stockMigrationOffer = viewModel.stockMigration.shouldOfferUpgrade()
                stockMigrationOfferChecked = true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                stockMigrationOfferChecked = true
                snackbarHostState.showSnackbar(error.message ?: context.getString(R.string.stock_migration_failed))
            }
        }
    }

    LaunchedEffect(inventoryScanMessage) {
        inventoryScanMessage?.let { message ->
            snackbarHostState.showSnackbar(message)
            inventoryScanMessage = null
        }
    }

    LaunchedEffect(uiState.movements.batchSession.totalScans) {
        val totalScans = uiState.movements.batchSession.totalScans
        if (totalScans > lastObservedBatchScans &&
            uiState.movements.batchSession.queuedItems.isNotEmpty() &&
            !uiState.movements.scan.isScannerVisible
        ) {
            movementBatchReviewVisible = true
        }
        lastObservedBatchScans = totalScans
    }

    val editingComponent = uiState.availableComponents.firstOrNull { it.id == componentEditorTargetId }
    val compactDetail = viewModel.componentDetail(compactDetailComponentId)
    val compactMovementDetail = uiState.movements.items.firstOrNull { it.id == compactMovementDetailId }
    val selectedSettingsSection = SettingsSection.entries.firstOrNull { it.name == selectedSettingsSectionName }

    LaunchedEffect(uiState.inventory.isLoaded, uiState.availableComponents, compactDetailComponentId, deleteTargetId) {
        if (!uiState.inventory.isLoaded) return@LaunchedEffect
        if (compactDetailComponentId != null && compactDetail.component == null) compactDetailComponentId = null
        if (deleteTargetId != null && uiState.availableComponents.none { it.id == deleteTargetId && !it.deleted }) {
            deleteTargetId = null
        }
    }

    fun resetSecondaryRoutes() {
        compactDetailComponentId = null
        compactMovementDetailId = null
        selectedSettingsSectionName = null
    }

    fun openSettingsRoute(section: SettingsSection? = null) {
        destination = InventoryDestination.Settings
        compactDetailComponentId = null
        compactMovementDetailId = null
        selectedSettingsSectionName = section?.name
    }

    fun closeComponentEditor() {
        componentEditorPhotoFirst = false
        componentEditorVisible = false
        componentEditorTargetId = null
        componentEditorExpectedUpdatedAt = null
        componentEditorInitialDraft = null
        componentEditorImportCandidate = null
    }

    fun closeMovementEditor() {
        movementEditorVisible = false
        movementEditorTargetId = null
        movementEditorInitialType = null
        movementEditorAllowManualSelection = true
    }

    fun closeImportSurface() {
        importSurfaceVisible = false
    }

    fun applyScannedLocation(raw: String) {
        inventoryScannerVisible = false
        closeImportSurface()
        val locationId = LocationQrCodec.decode(raw)
        val location = uiState.inventory.storageLocations.firstOrNull {
            it.id == locationId && !it.deleted
        }
        if (locationId == null) {
            inventoryScanMessage = context.getString(R.string.location_qr_invalid)
        } else if (location == null) {
            inventoryScanMessage = context.getString(R.string.location_qr_unknown)
        } else if (!location.isSelectablePhysical) {
            inventoryScanMessage = context.getString(R.string.location_qr_not_physical)
        } else {
            destination = InventoryDestination.Inventory
            resetSecondaryRoutes()
            viewModel.focusScannedLocation(location.id)
        }
    }

    fun openComponentEditor(
        componentId: String?,
        initialDraft: ComponentDraft? = null,
        importCandidate: ComponentImportCandidate? = null,
        photoFirst: Boolean = false,
    ) {
        componentEditorPhotoFirst = photoFirst
        componentEditorTargetId = componentId
        componentEditorExpectedUpdatedAt =
            uiState.availableComponents.firstOrNull { it.id == componentId }?.updatedAt
        componentEditorInitialDraft = initialDraft
        componentEditorImportCandidate = importCandidate
        componentEditorVisible = true
    }

    fun openMovementEditor(
        componentId: String?,
        initialMovementType: String? = null,
        allowManualSelection: Boolean = true,
    ) {
        movementEditorTargetId = componentId
        movementEditorInitialType = initialMovementType
        movementEditorAllowManualSelection = allowManualSelection
        movementEditorVisible = true
    }

    fun openDetailAction(componentId: String, action: InventoryDetailAction) {
        val type = when (action) {
            InventoryDetailAction.Inbound -> "inbound"
            InventoryDetailAction.Outbound -> "outbound"
            InventoryDetailAction.Transfer -> "transfer"
        }
        openMovementEditor(componentId, type, allowManualSelection = false)
    }

    fun openLabelTools() {
        locationLabelTargetId = null
        labelPrintSeed = null
        labelPrintComponentIds = emptyList()
        labelPrintFromToolPicker = false
        labelToolPickerVisible = true
    }

    fun openCompactMovementDetail(movementId: String) {
        viewModel.selectMovement(movementId)
        if (!layoutMode.showsListDetail) {
            compactMovementDetailId = movementId
        }
    }

    fun revealSavedComponent(result: OperationResult) {
        result.entityId?.let { componentId ->
            viewModel.selectComponent(componentId)
            if (!layoutMode.showsListDetail) {
                compactDetailComponentId = componentId
            }
        }
    }

    fun submitComponentEditorDraft(
        draft: ComponentDraft,
        generateLabelAfterSave: Boolean,
        onComplete: (OperationResult) -> Unit,
    ) {
        componentSaveCoordinator.submitEditorDraft(
            draft = draft,
            importedDraft = componentEditorTargetId == null && componentEditorInitialDraft != null,
            importCandidate = componentEditorImportCandidate,
            onComplete = onComplete,
            onSaved = { result ->
                closeComponentEditor()
                revealSavedComponent(result)
                if (generateLabelAfterSave) {
                    labelPrintSeed = draft.toLabelSeed()
                    labelPrintVisible = true
                }
            },
        )
    }

    fun submitImportedDraft(
        draft: ComponentDraft,
        sourceCandidate: ComponentImportCandidate,
        onComplete: (OperationResult) -> Unit,
    ) {
        componentSaveCoordinator.submitImportedDraft(draft, sourceCandidate, onComplete) { result ->
            closeImportSurface()
            revealSavedComponent(result)
            labelPrintSeed = draft.toLabelSeed()
            labelPrintVisible = true
        }
    }

    BackHandler(enabled = importSurfaceVisible && !layoutMode.prefersDialogForms) {
        closeImportSurface()
    }
    BackHandler(enabled = destination == InventoryDestination.Settings) {
        focusManager.clearFocus()
        keyboardController?.hide()
        if (selectedSettingsSection != null && !settingsTwoPane) {
            selectedSettingsSectionName = selectedSettingsSection.parent?.name
        } else {
            destination = InventoryDestination.Inventory
            resetSecondaryRoutes()
        }
    }
    BackHandler(enabled = destination == InventoryDestination.Inventory && compactDetailComponentId != null && !layoutMode.showsListDetail) {
        compactDetailComponentId = null
    }
    BackHandler(enabled = destination == InventoryDestination.Movements && compactMovementDetailId != null && !layoutMode.showsListDetail) {
        compactMovementDetailId = null
    }

    ProvideComponentVaultStrings(strings) {
        if (movementScanModeVisible) {
            MovementScanModeDialog(
                onDismiss = { movementScanModeVisible = false },
                onSelect = { action ->
                    movementScanModeVisible = false
                    viewModel.startMovementScan(action)
                },
            )
        }
        when {
            inventoryScannerVisible -> {
                JlcQrScannerSurface(
                    onDismiss = { inventoryScannerVisible = false },
                    onScanResult = { raw ->
                        inventoryScannerVisible = false
                        if (LocationQrCodec.isLocationCode(raw)) {
                            applyScannedLocation(raw)
                        } else {
                            val candidate = runCatching { ComponentImportParser.parseScannedQr(raw) }.getOrNull()
                            val component = candidate?.let { match -> uiState.availableComponents.firstOrNull {
                                it.sku.equals(match.sku, ignoreCase = true) && !it.deleted
                            } }
                            if (component == null) {
                                inventoryScanMessage = context.getString(
                                    if (candidate == null) R.string.location_qr_unrecognized
                                    else R.string.location_qr_component_unknown,
                                )
                            } else {
                                destination = InventoryDestination.Inventory
                                resetSecondaryRoutes()
                                viewModel.focusScannedComponent(component.sku)
                                viewModel.selectComponent(component.id)
                                if (!layoutMode.showsListDetail) compactDetailComponentId = component.id
                            }
                        }
                    },
                    title = context.getString(R.string.location_qr_scan_title),
                    scanningHint = context.getString(R.string.location_qr_scan_hint),
                    scannerMode = JlcQrScannerMode.InventoryLookup,
                )
            }

            uiState.movements.scan.isScannerVisible -> {
                JlcQrScannerSurface(
                    onDismiss = {
                        viewModel.dismissMovementScanner()
                        movementBatchReviewVisible = uiState.movements.batchSession.queuedItems.isNotEmpty()
                    },
                    onScanResult = viewModel::resolveMovementComponentFromLabel,
                    scanSessionToken = uiState.movements.scan.scanSessionToken,
                    title = strings.movements.quickScanAction,
                    permissionTitle = strings.movements.scannerPermissionTitle,
                    permissionDescription = strings.movements.scannerPermissionDescription,
                    permissionDeniedTitle = strings.movements.scannerPermissionDeniedTitle,
                    permissionDeniedDescription = strings.movements.scannerPermissionDeniedDescription,
                    startingMessage = strings.movements.scannerStarting,
                    scanningHint = if (uiState.movements.batchSession.queuedItems.isNotEmpty()) {
                        strings.movements.batchScannerHint(
                            uiState.movements.batchSession.queuedItems.size,
                            uiState.movements.batchSession.totalScans,
                        )
                    } else {
                        strings.movements.scannerScanningHint
                    },
                    failedTitle = strings.movements.scannerFailedTitle,
                    failedDescription = strings.movements.scannerFailedDescription,
                    returnActionLabel = if (uiState.movements.batchSession.queuedItems.isNotEmpty()) {
                        strings.movements.batchReviewAction
                    } else {
                        strings.common.actionBack
                    },
                    scannerMode = JlcQrScannerMode.MovementSmallLabel,
                )
            }

            movementBatchReviewVisible && uiState.movements.batchSession.queuedItems.isNotEmpty() -> {
                MovementBatchReviewRoute(
                    uiState = uiState.movements,
                    onDismiss = { movementBatchReviewVisible = false },
                    onScanMovementLabel = {
                        movementBatchReviewVisible = false
                        viewModel.openMovementScanner()
                    },
                    onCommitMovementBatch = {
                        viewModel.commitMovementBatch { result ->
                            if (result.isSuccess) movementBatchReviewVisible = false
                        }
                    },
                    onDiscardMovementBatch = {
                        viewModel.discardMovementBatchSession()
                        movementBatchReviewVisible = false
                    },
                    onUpdateMovementBatchItemMovementType = viewModel::updateMovementBatchItemMovementType,
                    onUpdateMovementBatchItemQuantity = viewModel::updateMovementBatchItemQuantity,
                    onUpdateMovementBatchItemReason = viewModel::updateMovementBatchItemReason,
                    onUpdateMovementBatchItemNote = viewModel::updateMovementBatchItemNote,
                    onUpdateMovementBatchItemPurchaseAmount = viewModel::updateMovementBatchItemPurchaseAmount,
                    onUpdateMovementBatchItemLocation = viewModel::updateMovementBatchItemLocation,
                    onRemoveMovementBatchItem = viewModel::removeMovementBatchItem,
                )
            }

            componentEditorVisible && !layoutMode.prefersDialogForms -> Unit

            movementEditorVisible && !layoutMode.prefersDialogForms -> Unit

            importSurfaceVisible && !layoutMode.prefersDialogForms -> {
                JlcImportSurface(
                    layoutMode = layoutMode,
                    syncConfiguration = uiState.syncConfiguration,
                    appPreferences = uiState.appPreferences,
                    storageLocations = uiState.inventory.storageLocations,
                    onDismiss = ::closeImportSurface,
                    onLocationCodeScan = ::applyScannedLocation,
                    onSaveImportedComponent = { draft, sourceCandidate, onComplete ->
                        submitImportedDraft(
                            draft = draft,
                            sourceCandidate = sourceCandidate,
                            onComplete = onComplete,
                        )
                    },
                    onOpenFullEditor = { draft, sourceCandidate ->
                        closeImportSurface()
                        openComponentEditor(
                            componentId = null,
                            initialDraft = draft,
                            importCandidate = sourceCandidate,
                        )
                    },
                )
            }

            bomImportVisible -> {
                BomImportScreen(
                    viewModel = viewModel,
                    onDismiss = { bomImportVisible = false },
                    initialMode = bomImportInitialMode,
                )
            }

            storageLocationsVisible && !labelPrintVisible -> {
                val includeFilament = uiState.appPreferences.enableFilamentInventory
                val selectedWarehousePage = warehouseManagementPage.takeUnless {
                    it == WarehouseManagementPage.Filament && !includeFilament
                } ?: WarehouseManagementPage.Components
                val tabs: @Composable (Boolean) -> Unit = { enabled ->
                    WarehouseManagementTabs(selectedWarehousePage, enabled, includeFilament) { warehouseManagementPage = it }
                }
                val dismiss = {
                    storageLocationsVisible = false
                    warehouseManagementPage = WarehouseManagementPage.Components
                }
                val printGroupLabel: (String, String) -> Unit = { groupId, path ->
                    inventoryGroupLabelTitle = path
                    inventoryGroupLabelPayload = "component-vault://inventory-group/$groupId"
                    labelPrintSeed = null
                    labelToolTemplate = LabelToolTemplate.Qr
                    labelPrintFromToolPicker = false
                    labelPrintVisible = true
                }
                if (selectedWarehousePage == WarehouseManagementPage.Tree) {
                    shellStateHolder.SaveableStateProvider("storage-locations") {
                        WarehouseTreeScreen(
                            onDismiss = dismiss,
                            onInventoryChanged = viewModel::refresh,
                            includeFilament = includeFilament,
                            tabs = tabs,
                            onPrintLabel = printGroupLabel,
                        )
                    }
                } else if (selectedWarehousePage == WarehouseManagementPage.Parts || selectedWarehousePage == WarehouseManagementPage.Filament) {
                    val isFilament = selectedWarehousePage == WarehouseManagementPage.Filament
                    shellStateHolder.SaveableStateProvider(if (isFilament) "filament-locations" else "parts-locations") {
                        TypedWarehouseLocationsScreen(
                            rootId = if (isFilament) WarehouseTreeRepository.FILAMENT_ROOT_ID else WarehouseTreeRepository.PARTS_ROOT_ID,
                            onDismiss = dismiss,
                            tabs = tabs,
                            onPrintLabel = printGroupLabel,
                            onInventoryChanged = viewModel::refresh,
                        )
                    }
                } else {
                    shellStateHolder.SaveableStateProvider("physical-locations") {
                        StorageLocationsScreen(
                            locations = uiState.inventory.storageLocations.filter { it.isSelectablePhysical },
                            onDismiss = dismiss,
                            onSave = viewModel::saveStorageLocation,
                            onDelete = viewModel::deleteStorageLocation,
                            tabs = tabs,
                            onPrintLabel = { location ->
                                locationLabelTargetId = location.id
                                labelPrintSeed = null
                                labelToolTemplate = LabelToolTemplate.Qr
                                labelPrintFromToolPicker = false
                                labelPrintVisible = true
                            },
                        )
                    }
                }
            }

            inventoryBackupVisible -> InventoryBackupScreen(
                viewModel = viewModel,
                components = uiState.availableComponents,
                onDismiss = { inventoryBackupVisible = false; viewModel.clearInventoryBackupState() },
            )

            stockMigrationVisible -> StockMigrationScreen(
                service = viewModel.stockMigration,
                onDismiss = { stockMigrationVisible = false },
                onInventoryChanged = viewModel::refresh,
            )

            brandSuffixVisible -> BrandSuffixScreen(
                service = viewModel.brandSuffix,
                allowPublicLookup = uiState.appPreferences.enablePublicJlcLookup,
                onDismiss = { brandSuffixVisible = false },
                onChanged = { viewModel.refresh() },
            )

            warehouseBatchVisible -> WarehouseBatchMenu(
                onDismiss = { warehouseBatchVisible = false },
                onMigration = { stockMigrationVisible = true },
                onBrandSuffix = { brandSuffixVisible = true },
            )

            syncConflictReviewVisible -> InventoryConflictReviewScreen(
                viewModel = viewModel,
                onDismiss = { syncConflictReviewVisible = false },
            )

            batchJlcVisible -> BatchJlcInboundScreen(
                appPreferences=uiState.appPreferences,
                syncConfiguration=uiState.syncConfiguration,
                onDismiss={batchJlcVisible=false},
                onCommitted=viewModel::onBatchJlcCommitted,
            )

            labelToolPickerVisible -> LabelToolTemplatePicker(
                onSelect = { template ->
                    locationLabelTargetId = null
                    labelToolTemplate = template
                    labelPrintFromToolPicker = true
                    labelToolPickerVisible = false
                    labelPrintVisible = true
                },
                onBack = { labelToolPickerVisible = false; labelPrintFromToolPicker = false },
                onOpenPrinters = {
                    labelPrintEntry = LabelPrintEntry.Printers
                    labelPrintFromToolPicker = true
                    labelToolPickerVisible = false
                    labelPrintVisible = true
                },
                onOpenQueue = {
                    labelPrintEntry = LabelPrintEntry.Queue
                    labelPrintFromToolPicker = true
                    labelToolPickerVisible = false
                    labelPrintVisible = true
                },
                onOpenLocationLabels = {
                    labelToolPickerVisible = false
                    locationLabelPickerVisible = true
                },
            )

            locationLabelPickerVisible && !labelPrintVisible -> LocationLabelPicker(
                locations = uiState.inventory.storageLocations.filter { it.isSelectablePhysical },
                onSelect = { location ->
                    locationLabelTargetId = location.id
                    labelPrintSeed = null
                    labelToolTemplate = LabelToolTemplate.Qr
                    labelPrintFromToolPicker = false
                    labelPrintVisible = true
                },
                onBack = {
                    locationLabelPickerVisible = false
                    labelToolPickerVisible = true
                },
            )

            labelPrintVisible -> BluetoothLabelPrintScreen(
                components = uiState.availableComponents,
                initialSeed = labelPrintSeed,
                initialComponentIds = labelPrintComponentIds,
                entry = when {
                    labelPrintEntry != LabelPrintEntry.Default -> labelPrintEntry
                    labelPrintFromToolPicker || locationLabelTargetId != null -> LabelPrintEntry.Template
                    else -> LabelPrintEntry.Default
                },
                initialToolTemplate = if (labelPrintSeed != null) LabelToolTemplate.Component else labelToolTemplate,
                initialFreeTitle = inventoryGroupLabelTitle ?: locationLabelTargetId?.let { id ->
                    uiState.inventory.storageLocations.firstOrNull { it.id == id }?.let { location ->
                        context.getString(R.string.location_qr_label_description, location.name, location.id)
                    }
                },
                initialFreeQrPayload = inventoryGroupLabelPayload ?: locationLabelTargetId?.let(LocationQrCodec::encode),
                onDismiss = {
                    labelPrintVisible = false
                    labelPrintEntry = LabelPrintEntry.Default
                    labelPrintSeed = null
                    labelPrintComponentIds = emptyList()
                    locationLabelTargetId = null
                    inventoryGroupLabelTitle = null
                    inventoryGroupLabelPayload = null
                    if (labelPrintFromToolPicker) labelToolPickerVisible = true
                },
            )

            destination == InventoryDestination.Inventory && compactDetailComponentId != null && !layoutMode.showsListDetail -> {
                InventoryDetailRoute(
                    component = compactDetail.component,
                    recentMovements = compactDetail.recentMovements,
                    issuedQuantity = compactDetail.issuedQuantity,
                    allocations = compactDetail.allocations,
                    storageLocations = uiState.inventory.storageLocations,
                    onDismiss = { compactDetailComponentId = null },
                    onEditComponent = { componentId -> openComponentEditor(componentId) },
                    onEditPhoto = { componentId -> openComponentEditor(componentId, photoFirst = true) },
                    onGenerateLabel = { component ->
                        labelPrintSeed = component.toLabelSeed()
                        labelPrintVisible = true
                    },
                    onRequestDeleteComponent = { deleteTargetId = it },
                    onRecordMovement = { componentId -> openMovementEditor(componentId) },
                    onDetailAction = ::openDetailAction,
                    onAddComponent = { showAddEntrySheet = true },
                )
            }

            destination == InventoryDestination.Movements && compactMovementDetailId != null && !layoutMode.showsListDetail -> {
                MovementDetailRoute(
                    movement = compactMovementDetail,
                    storageLocations = uiState.inventory.storageLocations,
                    onDismiss = { compactMovementDetailId = null },
                )
            }

            else -> {
                shellStateHolder.SaveableStateProvider("main_shell") {
                    ComponentVaultAppShell(
                        uiState = uiState,
                        destination = destination,
                        layoutMode = layoutMode,
                        onDestinationChange = { nextDestination ->
                            focusManager.clearFocus()
                            keyboardController?.hide()
                            destination = nextDestination
                            resetSecondaryRoutes()
                        },
                        onQueryChange = viewModel::updateComponentQuery,
                        onStockFilterChange = { stockFilter ->
                            viewModel.setLowStockOnly(stockFilter == InventoryStockFilter.LowStock)
                        },
                        onCategoryChange = viewModel::updateCategoryFilter,
                        onLocationChange = viewModel::updateLocationFilter,
                        onPackageChange = viewModel::updatePackageFilter,
                        onClearFilters = viewModel::clearInventoryFilters,
                        onScanInventory = { inventoryScannerVisible = true },
                        onSortChange = viewModel::updateSort,
                        onSelectComponent = { componentId ->
                            viewModel.selectComponent(componentId)
                            if (layoutMode.showsListDetail && compactDetailComponentId != null) {
                                compactDetailComponentId = componentId
                            }
                        },
                        onOpenComponentDetail = { componentId -> compactDetailComponentId = componentId },
                        onAddComponent = { showAddEntrySheet = true },
                        onOpenBom = {
                            bomImportInitialMode = BomImportMode.Bom
                            bomImportVisible = true
                        },
                        onOpenWarehouseTree = { storageLocationsVisible = true },
                        onImportComponent = { importSurfaceVisible = true },
                        onGenerateLabel = { componentId ->
                            uiState.availableComponents.firstOrNull { it.id == componentId }?.let { component ->
                                labelPrintSeed = component.toLabelSeed()
                                labelPrintVisible = true
                            }
                        },
                        onTypedInventoryChanged = viewModel::refresh,
                        onPrintTypedItemLabel = { seed ->
                            inventoryGroupLabelTitle = null
                            inventoryGroupLabelPayload = null
                            locationLabelTargetId = null
                            labelPrintComponentIds = emptyList()
                            labelPrintSeed = seed
                            labelToolTemplate = LabelToolTemplate.Component
                            labelPrintFromToolPicker = false
                            labelPrintVisible = true
                        },
                        onPrintInventoryGroupLabel = { groupId, path ->
                            inventoryGroupLabelTitle = path
                            inventoryGroupLabelPayload = "component-vault://inventory-group/$groupId"
                            locationLabelTargetId = null
                            labelPrintSeed = null
                            labelPrintComponentIds = emptyList()
                            labelToolTemplate = LabelToolTemplate.Qr
                            labelPrintFromToolPicker = false
                            labelPrintVisible = true
                        },
                        onOpenBluetoothPrint = {
                            locationLabelTargetId = null
                            labelPrintSeed = null
                            labelPrintFromToolPicker = false
                            labelToolPickerVisible = true
                        },
                        onDetailAction = ::openDetailAction,
                        onPrintSelectedComponents = { ids ->
                            locationLabelTargetId = null
                            labelPrintSeed = null
                            labelPrintComponentIds = ids
                            labelToolTemplate = LabelToolTemplate.Component
                            labelPrintFromToolPicker = false
                            labelPrintVisible = true
                        },
                        onEditComponent = { componentId ->
                            viewModel.selectComponent(componentId)
                            openComponentEditor(componentId)
                        },
                        onRequestDeleteComponent = { deleteTargetId = it },
                        onBatchTransfer = viewModel::transferComponentsBatch,
                        onQuickMovement = viewModel::recordMovement,
                        onScanMovementLabel = {
                            destination = InventoryDestination.Movements
                            movementBatchReviewVisible = false
                            if (uiState.movements.batchSession.isActive) viewModel.openMovementScanner()
                            else movementScanModeVisible = true
                        },
                        onRetryMovementScan = viewModel::openMovementScanner,
                        onDismissMovementScanResult = viewModel::clearMovementScanState,
                        onDiscardMovementBatch = {
                            viewModel.discardMovementBatchSession()
                            movementBatchReviewVisible = false
                        },
                        onOpenMovementBatchReview = { movementBatchReviewVisible = true },
                        onUpdateMovementBatchItemMovementType = viewModel::updateMovementBatchItemMovementType,
                        onUpdateMovementBatchItemQuantity = viewModel::updateMovementBatchItemQuantity,
                        onUpdateMovementBatchItemReason = viewModel::updateMovementBatchItemReason,
                        onUpdateMovementBatchItemNote = viewModel::updateMovementBatchItemNote,
                        onUpdateMovementBatchItemPurchaseAmount = viewModel::updateMovementBatchItemPurchaseAmount,
                        onRemoveMovementBatchItem = viewModel::removeMovementBatchItem,
                        onSearchInventoryBySku = { sku ->
                            destination = InventoryDestination.Inventory
                            compactDetailComponentId = null
                            compactMovementDetailId = null
                            selectedSettingsSectionName = null
                            viewModel.updateComponentQuery(sku)
                        },
                        onRecordMovement = { componentId ->
                            componentId?.let(viewModel::selectComponent)
                            openMovementEditor(componentId)
                        },
                        onOpenLowStockInventory = {
                            destination = InventoryDestination.Inventory
                            compactDetailComponentId = null
                            compactMovementDetailId = null
                            selectedSettingsSectionName = null
                            viewModel.focusLowStockInventory()
                        },
                        onSelectOverviewComponent = { componentId ->
                            destination = InventoryDestination.Inventory
                            compactMovementDetailId = null
                            selectedSettingsSectionName = null
                            viewModel.focusLowStockInventory(componentId)
                            if (!layoutMode.showsListDetail) {
                                compactDetailComponentId = componentId
                            }
                        },
                        onOpenMovements = { movementId ->
                            destination = InventoryDestination.Movements
                            compactDetailComponentId = null
                            selectedSettingsSectionName = null
                            viewModel.selectMovement(movementId)
                            compactMovementDetailId = movementId?.takeIf { !layoutMode.showsListDetail }
                        },
                        onSelectMovement = { movementId ->
                            viewModel.selectMovement(movementId)
                        },
                        onOpenMovementDetail = ::openCompactMovementDetail,
                        onOpenSettingsHome = { openSettingsRoute() },
                        onOpenSyncSettings = { openSettingsRoute(SettingsSection.Sync) },
                        onOpenQuotePricingSettings = { openSettingsRoute(SettingsSection.QuotePricing) },
                        selectedSettingsSection = selectedSettingsSection,
                        onBackFromSettingsSection = { selectedSettingsSectionName = selectedSettingsSection?.parent?.name },
                        settingsTwoPane = settingsTwoPane,
                        settingsContent = { padding ->
                            SettingsContent(
                                contentPadding = padding,
                                syncConfiguration = uiState.syncConfiguration,
                                appPreferences = uiState.appPreferences,
                                storageLocations = uiState.inventory.storageLocations,
                                importLearningSummary = uiState.importLearningSummary,
                                isBusy = uiState.isBusy,
                                statusMessage = "",
                                layoutMode = layoutMode,
                                selectedSection = selectedSettingsSection,
                                onSelectSection = { section -> selectedSettingsSectionName = section?.name },
                                onSaveSyncSettings = viewModel::saveSyncConfiguration,
                                onSaveAppPreferences = viewModel::saveAppPreferences,
                                onTestConnection = viewModel::testConnection,
                                onSyncNow = viewModel::runSync,
                                onSyncBomPresets = viewModel::syncBomPresetsOnly,
                                onPushInventory = { viewModel.prepareInventoryTransfer(com.componentvault.android.model.InventoryTransferDirection.Push) },
                                onPullInventory = { viewModel.prepareInventoryTransfer(com.componentvault.android.model.InventoryTransferDirection.Pull) },
                                onReviewSyncConflict = { syncConflictReviewVisible = true },
                                onClearImportLearningMappings = viewModel::clearImportLearningMappings,
                                onManageLocations = { storageLocationsVisible = true },
                                onBackupRestore = { inventoryBackupVisible = true },
                                onOpenStockMigration = {
                                    stockMigrationOffer = false
                                    warehouseBatchVisible = true
                                },
                                onOpenLabelTools = ::openLabelTools,
                                onSplitLayoutChanged = { settingsTwoPane = it },
                                localComponentCount = uiState.inventory.totalComponentCount.takeIf { uiState.inventory.isLoaded },
                            )
                        },
                        snackbarHostState = snackbarHostState,
                    )
                }
            }
        }

        uiState.inventoryTransferReview?.let { review ->
            InventoryTransferConfirmDialog(review, viewModel::dismissInventoryTransfer,
                { mode -> viewModel.transferInventory(review, mode) })
        }

        if (stockMigrationOffer && !stockMigrationVisible && uiState.inventoryTransferReview == null) {
            StockMigrationUpgradeDialog(
                onOpen = {
                    stockMigrationOffer = false
                    stockMigrationVisible = true
                },
                onSkip = { stockMigrationOffer = false },
                onDismissPermanently = {
                    scope.launch {
                        try {
                            viewModel.stockMigration.dismissUpgrade()
                            stockMigrationOffer = false
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            stockMigrationOffer = false
                            snackbarHostState.showSnackbar(error.message ?: context.getString(R.string.stock_migration_failed))
                        }
                    }
                },
            )
        }

        ComponentEditorRoute(
            visible = componentEditorVisible,
            scannerVisible = uiState.movements.scan.isScannerVisible,
            existing = editingComponent,
            editingId = componentEditorTargetId,
            expectedUpdatedAt = componentEditorExpectedUpdatedAt,
            photoFirst = componentEditorPhotoFirst,
            initialDraft = componentEditorInitialDraft,
            suggestedImportLocation = uiState.appPreferences.suggestedImportLocation,
            availableCategories = uiState.inventory.availableCategories,
            storageLocations = uiState.inventory.storageLocations,
            layoutMode = layoutMode,
            onDismiss = ::closeComponentEditor,
            onSave = { draft, onComplete ->
                submitComponentEditorDraft(draft, generateLabelAfterSave = false, onComplete)
            },
            onSaveAndGenerateLabel = { draft, onComplete ->
                submitComponentEditorDraft(draft, generateLabelAfterSave = true, onComplete)
            },
        )

        // Keep the draft in the same composition when the form moves between page and dialog.
        if (movementEditorVisible && !uiState.movements.scan.isScannerVisible &&
            (layoutMode.prefersDialogForms || (!inventoryScannerVisible && !componentEditorVisible &&
                !(movementBatchReviewVisible && uiState.movements.batchSession.queuedItems.isNotEmpty())))
        ) {
            MovementEditorSurface(
                components = uiState.availableComponents,
                selectedComponentId = movementEditorTargetId ?: uiState.inventory.list.selectedComponentId,
                layoutMode = layoutMode,
                initialMovementType = movementEditorInitialType,
                allowManualComponentSelection = movementEditorAllowManualSelection,
                onDismiss = ::closeMovementEditor,
                onSave = { draft, onComplete ->
                    viewModel.recordMovement(draft) { result ->
                        onComplete(result)
                        if (result.isSuccess) closeMovementEditor()
                    }
                },
                storageLocations = uiState.inventory.storageLocations,
                allocations = uiState.inventory.allocations,
            )
        }

        if (!uiState.movements.scan.isScannerVisible && layoutMode.prefersDialogForms) {
            if (importSurfaceVisible) {
                JlcImportSurface(
                    layoutMode = layoutMode,
                    syncConfiguration = uiState.syncConfiguration,
                    appPreferences = uiState.appPreferences,
                    storageLocations = uiState.inventory.storageLocations,
                    onDismiss = ::closeImportSurface,
                    onLocationCodeScan = ::applyScannedLocation,
                    onSaveImportedComponent = { draft, sourceCandidate, onComplete ->
                        submitImportedDraft(
                            draft = draft,
                            sourceCandidate = sourceCandidate,
                            onComplete = onComplete,
                        )
                    },
                    onOpenFullEditor = { draft, sourceCandidate ->
                        closeImportSurface()
                        openComponentEditor(
                            componentId = null,
                            initialDraft = draft,
                            importCandidate = sourceCandidate,
                        )
                    },
                )
            }

        }

        if (showAddEntrySheet) {
            AddComponentEntrySheet(
                onDismiss = { showAddEntrySheet = false },
                onImportComponent = {
                    showAddEntrySheet = false
                    importSurfaceVisible = true
                },
                onBatchJlc = {
                    showAddEntrySheet = false
                    batchJlcVisible = true
                },
                onManual = {
                    showAddEntrySheet = false
                    openComponentEditor(null)
                },
            )
        }

        val pendingDelete = deleteTargetId?.takeIf { uiState.inventory.isLoaded }?.let { id ->
            uiState.availableComponents.firstOrNull { it.id == id && !it.deleted }
        }
        if (pendingDelete != null) {
            DeleteComponentConfirmationDialog(
                component = pendingDelete,
                onDismiss = { deleteTargetId = null },
                onConfirm = {
                    viewModel.deleteComponent(pendingDelete.id)
                    deleteTargetId = null
                    if (compactDetailComponentId == pendingDelete.id) compactDetailComponentId = null
                },
            )
        }
        SingleAppendConfirmationDialog(
            coordinator = componentSaveCoordinator,
            storageLocations = uiState.inventory.storageLocations,
            onSaved = { result ->
                closeImportSurface()
                revealSavedComponent(result)
            },
        )
    }
}

// Keep one composition slot for the editor when its adaptive presentation changes.
@Composable
internal fun ComponentEditorRoute(
    visible: Boolean,
    scannerVisible: Boolean,
    existing: ComponentRecord?,
    initialDraft: ComponentDraft?,
    availableCategories: List<String>,
    storageLocations: List<StorageLocationRecord>,
    layoutMode: InventoryLayoutMode,
    onDismiss: () -> Unit,
    onSave: (ComponentDraft, (OperationResult) -> Unit) -> Unit,
    onSaveAndGenerateLabel: (ComponentDraft, (OperationResult) -> Unit) -> Unit,
    editingId: String? = existing?.id,
    expectedUpdatedAt: String? = existing?.updatedAt,
    photoFirst: Boolean = false,
    suggestedImportLocation: String = "",
) {
    if (visible && !scannerVisible) {
        ComponentEditorSurface(
            existing = existing,
            editingId = editingId,
            expectedUpdatedAt = expectedUpdatedAt,
            photoFirst = photoFirst,
            initialDraft = initialDraft,
            suggestedImportLocation = suggestedImportLocation,
            availableCategories = availableCategories,
            storageLocations = storageLocations,
            layoutMode = layoutMode,
            onDismiss = onDismiss,
            onSave = onSave,
            onSaveAndGenerateLabel = onSaveAndGenerateLabel,
        )
    }
}
