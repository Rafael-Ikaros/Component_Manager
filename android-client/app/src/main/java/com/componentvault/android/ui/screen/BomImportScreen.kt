package com.componentvault.android.ui.screen

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.painterResource
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.FilledTonalButton
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Surface
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel as composeViewModel
import com.componentvault.android.R
import com.componentvault.android.data.bom.BomReleasePreview
import com.componentvault.android.data.bom.BomColumnMapping
import com.componentvault.android.data.bom.BomTableInspection
import com.componentvault.android.data.bom.BomShortageCsvExporter
import com.componentvault.android.data.bom.BomPreset
import com.componentvault.android.data.bom.BomPresetStore
import com.componentvault.android.data.bom.BomProcurementStatus
import com.componentvault.android.data.bom.BomProcurementStore
import com.componentvault.android.data.bom.LocalImportLimits
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

internal enum class BomImportMode { Bom, Migration }

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BomImportScreen(
    viewModel: InventoryViewModel,
    onDismiss: () -> Unit,
    initialMode: BomImportMode? = null,
) {
    val currentContext = LocalContext.current
    val context = currentContext.applicationContext
    val presetStore = remember(context) { BomPresetStore(File(context.filesDir, "bom-presets.json")) }
    val initialPresets = remember(presetStore) { runCatching { presetStore.list() } }
    var presets by remember { mutableStateOf(initialPresets.getOrDefault(emptyList())) }
    val session: BomImportSession = composeViewModel()
    val procurement: BomProcurementViewModel = composeViewModel()
    LaunchedEffect(procurement) { procurement.refresh() }
    val refreshRetainedPreview = remember(session) { session.consumeRetainedPreviewRefresh(initialMode) }
    val activity = remember(currentContext) {
        generateSequence(currentContext as Context?) { (it as? ContextWrapper)?.baseContext }
            .filterIsInstance<Activity>().firstOrNull()
    }
    DisposableEffect(session, activity) {
        session.retainOnExit = false
        onDispose {
            if (activity?.isChangingConfigurations != true && !session.retainOnExit) session.resetSession()
        }
    }
    if (session.initialized && session.entryMode != initialMode) session.resetSession()
    if (!session.initialized) {
        session.entryMode = initialMode
        session.selectedMode.value = initialMode
        session.message.value = initialPresets.exceptionOrNull()?.message.orEmpty()
        session.messageIsError.value = initialPresets.isFailure
        session.initialized = true
    }
    var activePreset by session.activePreset
    var presetToDelete by session.presetToDelete
    var presetToSave by session.presetToSave
    var fileBytes by session.fileBytes
    var fileName by session.fileName
    var projectName by session.projectName
    var productionSets by session.productionSets
    var sheets by session.sheets
    var selectedSheet by session.selectedSheet
    var inspection by session.inspection
    var columnMapping by session.columnMapping
    var preview by session.preview
    var showBomSetup by session.showBomSetup
    var hubPreview by session.hubPreview
    var selections by session.selections
    var searchQueries by session.searchQueries
    var expandedSearches by session.expandedSearches
    var excludedKeys by session.excludedKeys
    var mappingExpanded by session.mappingExpanded
    var showAllLines by session.showAllLines
    var message by session.message
    var messageIsError by session.messageIsError
    var busy by session.busy
    var releaseId by session.releaseId
    var batchId by session.batchId
    var releaseApplied by session.releaseApplied
    var confirmKind by session.confirmKind
    var clearSelectionKeys by session.clearSelectionKeys
    var exitPending by session.exitPending
    var procurementOffer by session.procurementOffer
    var selectedMode by session.selectedMode
    var materialQuery by session.materialQuery
    var showSavedPresets by session.showSavedPresets
    var replaceSourceAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var showMaterialSearch by rememberSaveable { mutableStateOf(false) }
    var showCostDetails by rememberSaveable { mutableStateOf(false) }
    var requestedResultScroll by rememberSaveable { mutableStateOf(false) }
    val resultListState = rememberLazyListState()

    LaunchedEffect(requestedResultScroll, preview != null, showBomSetup) {
        if (requestedResultScroll && preview != null && !showBomSetup) {
            resultListState.scrollToItem(0)
            requestedResultScroll = false
        }
    }

    fun openBomSetup() {
        showBomSetup = true
        if (!releaseApplied) {
            message = ""
            messageIsError = false
        }
    }

    fun newMaterialDraft() = emptyProjectMaterials(context.getString(R.string.bom_task_bom), context.getString(R.string.materials_manual))

    fun replaceSource(action: () -> Unit) {
        if (fileBytes != null || activePreset != null) replaceSourceAction = action else action()
    }

    fun editableDraft(): BomPreset {
        val draft = activePreset ?: newMaterialDraft()
        return draft.copy(parsed = preview?.parsed ?: draft.parsed,
            selections = selections, excludedKeys = excludedKeys)
    }

    fun resetFile() {
        session.invalidatePending()
        fileBytes = null
        activePreset = null
        fileName = ""
        sheets = emptyList()
        selectedSheet = null
        inspection = null
        columnMapping = null
        preview = null
        hubPreview = null
        selections = emptyMap()
        searchQueries = emptyMap()
        expandedSearches = emptySet()
        excludedKeys = emptySet()
        mappingExpanded = false
        showAllLines = false
        message = ""
        messageIsError = false
        releaseApplied = false
        procurementOffer = null
    }

    fun requestPreview() {
        val bytes = fileBytes
        if (selectedMode == BomImportMode.Migration) {
            val migrationBytes = bytes ?: return
            busy = true
            val token = session.token()
            viewModel.previewComponentHub(migrationBytes, skipDuplicates = false) { result ->
                if (!session.isCurrent(token)) return@previewComponentHub
                busy = false
                result.onSuccess {
                    hubPreview = it
                    message = context.getString(R.string.migration_preview_counts, it.components.size, it.conflicts.size)
                    messageIsError = false
                }.onFailure { message = it.message ?: context.getString(R.string.migration_parse_failed); messageIsError = true }
            }
            return
        }
        val sets = productionSets.toIntOrNull()
        if (projectName.isBlank() || sets == null || sets <= 0) {
            message = context.getString(R.string.bom_project_and_sets_required)
            messageIsError = true
            return
        }
        val mapping = columnMapping
        if (activePreset == null && inspection != null &&
            (mapping?.quantity == null || mapping.sku == null && mapping.model == null && mapping.name == null)) {
            mappingExpanded = true
            message = context.getString(R.string.bom_mapping_required)
            messageIsError = true
            return
        }
        busy = true
        val token = session.token()
        val onResult: (Result<BomReleasePreview>) -> Unit = { result ->
            if (session.isCurrent(token)) {
                busy = false
                result.onSuccess {
                    preview = it
                    if (showBomSetup) requestedResultScroll = true
                    showBomSetup = false
                    message = context.getString(R.string.bom_matching_done)
                    messageIsError = false
                }
                    .onFailure {
                        preview = null
                        message = it.message ?: context.getString(R.string.bom_parse_failed)
                        messageIsError = true
                    }
            }
        }
        val preset = activePreset
        if (preset != null) {
            runCatching { preset.reconfigure(sets).parsed.copy(projectName = projectName.trim()) }
                .onSuccess { viewModel.previewBomPreset(it, selections, searchQueries, excludedKeys, onResult) }
                .onFailure { onResult(Result.failure(it)) }
        } else {
            val sourceBytes = bytes ?: run { busy = false; return }
            viewModel.previewBom(
                bytes = sourceBytes, fileName = fileName, projectName = projectName,
                productionSets = sets, sheetName = selectedSheet, mapping = columnMapping,
                selections = selections, searchQueries = searchQueries, excludedKeys = excludedKeys,
                onComplete = onResult,
            )
        }
    }

    LaunchedEffect(refreshRetainedPreview) {
        if (refreshRetainedPreview) requestPreview()
    }

    fun openPreset(preset: BomPreset) {
        session.invalidatePending()
        activePreset = preset
        fileBytes = null
        fileName = preset.name
        projectName = preset.parsed.projectName
        productionSets = preset.parsed.productionSets.toString()
        selectedSheet = preset.parsed.selectedSheet.name
        inspection = null
        columnMapping = null
        selections = preset.selections
        searchQueries = emptyMap()
        excludedKeys = preset.excludedKeys
        expandedSearches = emptySet()
        showAllLines = false
        showSavedPresets = false
        releaseId = UUID.randomUUID().toString()
        batchId = UUID.randomUUID().toString()
        releaseApplied = false
        preview = null
        procurementOffer = null
        requestPreview()
    }

    fun inspectSelected(bytes: ByteArray? = fileBytes) {
        val selectedBytes = bytes ?: return
        busy = true
        val token = session.token()
        viewModel.inspectBom(selectedBytes, fileName, selectedSheet) { result ->
            if (!session.isCurrent(token)) return@inspectBom
            busy = false
            result.onSuccess {
                inspection = it
                columnMapping = it.automaticMapping
                mappingExpanded = it.automaticMapping.quantity == null ||
                    it.automaticMapping.sku == null && it.automaticMapping.model == null && it.automaticMapping.name == null
                message = ""
                messageIsError = false
            }
                .onFailure { message = it.message ?: context.getString(R.string.bom_read_headers_failed); messageIsError = true }
        }
    }

    val exportPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        val current = preview
        if (uri == null || current == null) return@rememberLauncherForActivityResult
        busy = true
        session.launchTask { token ->
            runCatching { withContext(Dispatchers.IO) {
                context.contentResolver.openOutputStream(uri, "w")!!.use { it.write(BomShortageCsvExporter.export(current)) }
            } }.also { if (!session.isCurrent(token) || !currentCoroutineContext().isActive) return@launchTask }
                .onSuccess {
                busy = false
                val count = BomShortageCsvExporter.shortageCount(current)
                message = if (count == 0) context.getString(R.string.bom_export_no_shortages) else context.getString(R.string.bom_export_summary, count)
                messageIsError = false
                val eligible = bomProcurementEligible(current)
                if (eligible.isNotEmpty()) procurementOffer = BomProcurementOffer(current.parsed, eligible)
            }.onFailure { busy = false; message = it.message ?: context.getString(R.string.bom_export_failed); messageIsError = true }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val pickingMode = selectedMode
        busy = true
        session.launchTask { token ->
        runCatching { withContext(Dispatchers.IO) {
            val name = context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    cursor.getString(cursor.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME))
                } else null
            } ?: error(context.getString(R.string.bom_missing_file_name))
            if (pickingMode == BomImportMode.Bom) {
                require(name.endsWith(".csv", true) || name.endsWith(".xlsx", true)) {
                    context.getString(R.string.bom_unsupported_file_type)
                }
            }
            val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    require(output.size() + count <= LocalImportLimits.MAX_FILE_BYTES) {
                        context.getString(R.string.bom_file_size_limit)
                    }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            } ?: error(context.getString(R.string.bom_read_file_failed))
            name to bytes
        } }.also { if (!session.isCurrent(token) || !currentCoroutineContext().isActive) return@launchTask }
            .onSuccess { (name, bytes) ->
            fileName = name
            if (projectName.isBlank()) projectName = name.substringBeforeLast('.').ifBlank { name }
            fileBytes = bytes
            activePreset = null
            preview = null
            procurementOffer = null
            hubPreview = null
            selections = emptyMap()
            searchQueries = emptyMap()
            expandedSearches = emptySet()
            excludedKeys = emptySet()
            mappingExpanded = false
            showAllLines = false
            inspection = null
            columnMapping = null
            releaseId = UUID.randomUUID().toString()
            batchId = UUID.randomUUID().toString()
            releaseApplied = false
            sheets = emptyList()
            selectedSheet = null
            if (name.endsWith(".xlsx", true)) {
                viewModel.listBomSheets(bytes) { result ->
                    if (!session.isCurrent(token)) return@listBomSheets
                    busy = false
                    result.onSuccess {
                        sheets = it
                        selectedSheet = it.firstOrNull { sheet -> !sheet.hidden }?.name
                        inspectSelected(bytes)
                    }.onFailure { message = it.message ?: context.getString(R.string.bom_read_sheet_failed); messageIsError = true }
                }
            } else {
                sheets = emptyList()
                selectedSheet = null
                inspectSelected(bytes)
            }
        }.onFailure { busy = false; message = it.message ?: context.getString(R.string.bom_read_file_failed); messageIsError = true }
        }
    }

    val releaseReview = preview?.takeIf { confirmKind == "bom" }
    if (releaseReview != null) {
        ProjectReleaseReview(
            preview = releaseReview,
            excludedCount = excludedKeys.size,
            locations = viewModel.uiState.inventory.storageLocations,
            busy = busy,
            onCancel = { confirmKind = null },
            onConfirm = {
                busy = true
                val token = session.token()
                viewModel.commitBomRelease(releaseReview, releaseId, batchId) { result ->
                    if (!session.isCurrent(token)) return@commitBomRelease
                    busy = false
                    confirmKind = null
                    message = result.message
                    requestedResultScroll = true
                    messageIsError = result.outcome == com.componentvault.android.data.bom.BomReleaseOutcome.REJECTED
                    releaseApplied = result.outcome != com.componentvault.android.data.bom.BomReleaseOutcome.REJECTED
                }
            },
        )
        return
    }

    SettingsRouteScaffold(
        title = stringResource(when (selectedMode) {
            BomImportMode.Bom -> R.string.bom_task_bom
            BomImportMode.Migration -> R.string.bom_task_migration
            null -> R.string.bom_workflow_title
        }),
        onBack = {
            when {
                selectedMode == BomImportMode.Bom && preview != null && !showBomSetup -> openBomSetup()
                session.hasExitProgress() -> exitPending = true
                initialMode == null && selectedMode != null -> {
                    resetFile()
                    projectName = ""
                    productionSets = "1"
                    selectedMode = null
                }
                else -> { session.resetSession(); onDismiss() }
            }
        },
        caption = if (selectedMode == BomImportMode.Bom) when {
            preview != null && !showBomSetup -> stringResource(R.string.v2_bom_results_caption)
            else -> stringResource(R.string.bom_task_bom_description)
        } else null,
        navigationEnabled = !busy,
    ) { scaffoldPadding ->
        if (selectedMode == null) {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(scaffoldPadding),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item { Text(stringResource(R.string.bom_task_prompt), style = MaterialTheme.typography.bodyLarge) }
                item {
                    Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surface) {
                        Column {
                            SettingsSectionCard(
                                title = stringResource(R.string.bom_task_bom),
                                supporting = stringResource(R.string.bom_task_bom_description),
                                icon = R.drawable.v2_file_spreadsheet,
                                selected = false,
                                onClick = { selectedMode = BomImportMode.Bom },
                            )
                            HorizontalDivider(Modifier.padding(start = 51.dp, end = 16.dp))
                            SettingsSectionCard(
                                title = stringResource(R.string.bom_task_migration),
                                supporting = stringResource(R.string.bom_task_migration_description),
                                icon = R.drawable.v2_database,
                                selected = false,
                                onClick = { selectedMode = BomImportMode.Migration },
                            )
                        }
                    }
                }
            }
            return@SettingsRouteScaffold
        }
        if (showBomSetup || preview == null && hubPreview == null) {
            Column(Modifier.fillMaxSize().padding(scaffoldPadding).consumeWindowInsets(scaffoldPadding).imePadding()) {
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (fileBytes == null && activePreset == null && selectedMode == BomImportMode.Migration) item {
                    Text(
                        stringResource(if (selectedMode == BomImportMode.Bom) R.string.bom_task_bom_description else R.string.bom_task_migration_description),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (selectedMode == BomImportMode.Bom && fileBytes == null && activePreset == null) {
                    item {
                        Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surface) {
                            Column {
                                SettingsSectionCard(
                                    title = stringResource(R.string.materials_import),
                                    supporting = stringResource(R.string.v2_bom_import_hint),
                                    icon = R.drawable.v2_file_spreadsheet,
                                    selected = false,
                                    enabled = !busy,
                                    onClick = { picker.launch(arrayOf("text/csv", "text/comma-separated-values", "application/csv",
                                        "application/vnd.ms-excel", "text/plain", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")) },
                                )
                                HorizontalDivider(Modifier.padding(start = 51.dp, end = 16.dp))
                                SettingsSectionCard(
                                    title = stringResource(R.string.materials_saved),
                                    supporting = stringResource(R.string.v2_bom_saved_hint),
                                    icon = R.drawable.v2_folder_open,
                                    selected = showSavedPresets,
                                    enabled = !busy,
                                    onClick = { showSavedPresets = !showSavedPresets },
                                )
                                HorizontalDivider(Modifier.padding(start = 51.dp, end = 16.dp))
                                SettingsSectionCard(
                                    title = stringResource(R.string.materials_manual),
                                    supporting = stringResource(R.string.v2_bom_manual_hint),
                                    icon = R.drawable.v2_plus,
                                    selected = false,
                                    enabled = !busy,
                                    onClick = {
                                        val draft = newMaterialDraft()
                                        activePreset = draft
                                        projectName = draft.parsed.projectName
                                        productionSets = "1"
                                        showAllLines = true
                                    },
                                )
                            }
                        }
                    }
                    if (showSavedPresets && presets.isEmpty()) item { Text(stringResource(R.string.materials_no_presets)) }
                }
                if (selectedMode == BomImportMode.Bom && fileBytes == null && activePreset == null && showSavedPresets && presets.isNotEmpty()) {
                    item { Text(stringResource(R.string.bom_saved_projects), style = MaterialTheme.typography.titleMedium) }
                    items(presets, key = { "preset:${it.id}" }) { preset ->
                        BomPanel {
                            Column(Modifier.padding(16.dp), Arrangement.spacedBy(4.dp)) {
                                Text(preset.name, style = MaterialTheme.typography.titleMedium)
                                Text(stringResource(R.string.bom_saved_project_summary, preset.parsed.requirements.size, preset.parsed.productionSets), color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(enabled = !busy, onClick = { openPreset(preset) }) { Text(stringResource(R.string.bom_open_preset)) }
                                    TextButton(enabled = !busy, onClick = { presetToDelete = preset }) { Text(stringResource(R.string.bom_delete)) }
                                }
                            }
                        }
                    }
                }
                if (selectedMode != BomImportMode.Bom || fileBytes != null || activePreset != null) item {
                    Button(
                        enabled = !busy,
                        onClick = {
                            replaceSource {
                            picker.launch(if (selectedMode == BomImportMode.Bom) {
                                arrayOf(
                                    "text/csv", "text/comma-separated-values", "application/csv",
                                    "application/vnd.ms-excel", "text/plain",
                                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                                )
                            } else arrayOf("application/json"))
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(if (fileName.isBlank() && selectedMode == BomImportMode.Bom) stringResource(R.string.materials_import) else if (fileName.isBlank()) stringResource(R.string.bom_choose_file) else "${stringResource(R.string.bom_choose_file)} · $fileName") }
                }
                if (selectedMode == BomImportMode.Bom && activePreset != null) item {
                    ProjectMaterialPicker(viewModel, materialQuery, { materialQuery = it }, !busy && !releaseApplied) { component ->
                        runCatching { editableDraft().addMaterial(component) }.onSuccess {
                            activePreset = it; selections = it.selections; materialQuery = ""; showAllLines = true
                            requestPreview()
                        }.onFailure { message = context.getString(R.string.materials_edit_failed); messageIsError = true }
                    }
                }
                if (selectedMode == BomImportMode.Bom && (fileBytes != null || activePreset != null)) {
                    item {
                        SettingsTextField(
                            value = projectName,
                            onValueChange = { projectName = it; preview = null },
                            label = { Text(stringResource(R.string.bom_project_name)) },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !busy && !releaseApplied,
                        )
                    }
                    item {
                        QuantityInputField(
                            value = productionSets,
                            onValueChange = { productionSets = it; preview = null },
                            label = stringResource(R.string.bom_production_sets),
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !busy && !releaseApplied,
                            fieldTestTag = "bom_production_sets",
                        )
                    }
                }
                if (activePreset != null) item {
                    Text(stringResource(R.string.materials_draft_hint), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (fileBytes != null) TextButton(enabled = !busy, onClick = {
                        replaceSource {
                            session.invalidatePending()
                            activePreset = null
                            preview = null
                            selections = emptyMap()
                            excludedKeys = emptySet()
                            searchQueries = emptyMap()
                            expandedSearches = emptySet()
                        }
                    }) { Text(stringResource(R.string.materials_reparse)) }
                }
                if (sheets.size > 1 && activePreset == null) item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(sheets.filterNot { it.hidden }, key = { it.name }) { sheet ->
                            FilterChip(
                                selected = selectedSheet == sheet.name,
                                enabled = !busy && !releaseApplied,
                                onClick = {
                                    selectedSheet = sheet.name
                                    inspection = null
                                    columnMapping = null
                                    selections = emptyMap()
                                    searchQueries = emptyMap()
                                    expandedSearches = emptySet()
                                    excludedKeys = emptySet()
                                    inspectSelected()
                                },
                                label = { Text(sheet.name) },
                            )
                        }
                    }
                }
                if (selectedMode == BomImportMode.Bom && inspection != null && activePreset == null) item {
                    val table = inspection!!
                    val mapping = columnMapping ?: table.automaticMapping
                    val ready = mapping.quantity != null && (mapping.sku != null || mapping.model != null || mapping.name != null)
                    BomPanel {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(stringResource(if (ready) R.string.bom_detected else R.string.bom_detection_needs_review), style = MaterialTheme.typography.titleMedium)
                            Text(
                                stringResource(R.string.bom_table_summary, table.sheet.name, table.dataRowCount, table.headerRowNumber),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                if (ready) stringResource(
                                    R.string.bom_mapping_summary,
                                    table.headers.getOrNull(mapping.quantity ?: -1).orEmpty(),
                                    listOfNotNull(mapping.sku, mapping.model, mapping.name).mapNotNull { table.headers.getOrNull(it) }.joinToString("、"),
                                ) else stringResource(R.string.bom_mapping_missing),
                                color = if (ready) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                            )
                            TextButton(onClick = { mappingExpanded = !mappingExpanded }) {
                                Text(stringResource(if (mappingExpanded) R.string.bom_mapping_collapse else R.string.bom_mapping_expand))
                            }
                            if (mappingExpanded) {
                                BomColumnMappingEditor(
                                    inspection = table,
                                    mapping = mapping,
                                    onChange = { columnMapping = it; preview = null },
                                )
                            }
                        }
                    }
                }
                if (busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                if (message.isNotBlank()) item { StatusMessage(message, messageIsError) }
            }
            if (showBomSetup && releaseApplied && preview != null) {
                Button(
                    onClick = { showBomSetup = false },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).heightIn(min = 48.dp),
                    shape = RoundedCornerShape(15.dp),
                ) { Text(stringResource(R.string.v2_bom_back_to_results)) }
            } else if (fileBytes != null || activePreset != null) {
                Button(
                    onClick = ::requestPreview,
                    enabled = !busy && !releaseApplied && (selectedMode != BomImportMode.Bom || inspection != null || activePreset != null),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).heightIn(min = 48.dp),
                    shape = RoundedCornerShape(15.dp),
                ) { Text(stringResource(if (selectedMode == BomImportMode.Bom) R.string.bom_match_inventory else R.string.bom_generate_preview)) }
            }
            }
            return@SettingsRouteScaffold
        }

        Column(
            modifier = Modifier.fillMaxSize().padding(scaffoldPadding).consumeWindowInsets(scaffoldPadding).imePadding().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val previewHeader: @Composable (Boolean) -> Unit = { showStatus ->
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        if (selectedMode == BomImportMode.Bom) {
                            stringResource(R.string.bom_preview_summary,
                                fileName.ifBlank { context.getString(R.string.materials_manual) }, projectName, productionSets)
                        } else {
                            stringResource(R.string.migration_preview_summary, fileName)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (showStatus && message.isNotBlank()) StatusMessage(message, messageIsError)
                }
            }
            preview?.let { current ->
            val skippedRequirements = current.parsed.requirements.filter { it.identity.canonicalKey in excludedKeys }
            val shortageIds = current.lines.filter {
                it.componentId != null && (it.availableQuantity < it.requirement.requiredQuantity ||
                    it.allocationPlan.sumOf { allocation -> allocation.quantity } != it.requirement.requiredQuantity)
            }.mapNotNull { it.componentId }.toSet()
            val problemLines = current.matchingLines.filter { it.componentId == null || it.componentId in shortageIds }
            val visibleLines = if (showAllLines) current.matchingLines else problemLines
            val readyCount = current.matchingLines.size - problemLines.size
            val unmatchedCount = problemLines.count { it.componentId == null }
            val procurementProjectKey = BomProcurementStore.projectKey(current.parsed)
            val procurementEntries = procurement.entries.filter { it.projectKey == procurementProjectKey }
            val procurementByRequirement = procurementEntries.associateBy { it.requirementCanonicalKey }
            val procurementEligibleKeys = bomProcurementEligible(current).mapTo(mutableSetOf()) { it.identity.canonicalKey }
            LazyColumn(
                modifier = Modifier.weight(1f).testTag("bom_preview_list"),
                state = resultListState,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item {
                    val prioritizeStatus = message.isNotBlank() && (releaseApplied || messageIsError)
                    if (prioritizeStatus) StatusMessage(message, messageIsError)
                    if (!releaseApplied) FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text(
                            stringResource(R.string.v2_bom_ready_shortage, readyCount, problemLines.size - unmatchedCount),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            stringResource(R.string.v2_bom_unmatched_skipped, unmatchedCount, skippedRequirements.size),
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                    previewHeader(!prioritizeStatus)
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                item {
                    ProjectCostSection(current, showCostDetails) { showCostDetails = !showCostDetails }
                }
                item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(onClick = { showAllLines = !showAllLines }, modifier = Modifier.weight(1f, fill = false)) {
                            Text(stringResource(if (showAllLines) R.string.bom_show_issues else R.string.bom_show_all, current.matchingLines.size))
                        }
                        if (!releaseApplied) {
                            TextButton(
                                enabled = !busy,
                                onClick = { showMaterialSearch = !showMaterialSearch },
                                modifier = Modifier.weight(1f, fill = false),
                            ) {
                                Text(stringResource(if (showMaterialSearch) R.string.v2_bom_hide_material_search else R.string.v2_bom_add_material))
                            }
                        }
                    }
                }
                if (showMaterialSearch && !releaseApplied) item {
                    ProjectMaterialPicker(viewModel, materialQuery, { materialQuery = it }, !busy) { component ->
                        runCatching { editableDraft().addMaterial(component) }.onSuccess {
                            activePreset = it; selections = it.selections; materialQuery = ""; showAllLines = true
                            requestPreview()
                        }.onFailure { message = context.getString(R.string.materials_edit_failed); messageIsError = true }
                    }
                }
                if (visibleLines.isEmpty()) item {
                    Text(stringResource(R.string.bom_no_issues), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                items(visibleLines, key = { "match:${it.requirement.identity.canonicalKey}" }) { line ->
                    val requirementKey = line.requirement.identity.canonicalKey
                    val selectionKeys = line.selectionKeys
                    val searchExpanded = requirementKey in expandedSearches
                    val statusColor = if (line.componentId == null) MaterialTheme.colorScheme.errorContainer
                        else MaterialTheme.colorScheme.primaryContainer
                    BomPanel {
                        Column(Modifier.padding(16.dp), Arrangement.spacedBy(4.dp)) {
                            BomMatchStatus(
                                stringResource(if (line.componentId == null) R.string.bom_status_unmatched else R.string.bom_status_matched),
                                statusColor,
                            )
                            Text(line.requirement.sku ?: line.requirement.model ?: stringResource(R.string.bom_unrecognized_material))
                            val details = listOfNotNull(
                                line.requirement.name?.takeIf(String::isNotBlank),
                                line.requirement.model?.takeIf { it.isNotBlank() && it != line.requirement.sku },
                                line.requirement.packageName?.takeIf(String::isNotBlank),
                                columnMapping?.reference?.let { index -> inspection?.headers?.getOrNull(index) }
                                    ?.let { header -> line.requirement.sourceRows.flatMap { it.fields[header].orEmpty().split(',', ';') }.filter(String::isNotBlank).distinct().joinToString("、").takeIf(String::isNotBlank) },
                            )
                            if (details.isNotEmpty()) Text(details.joinToString(" · "), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (line.requirement.sourceRows.isNotEmpty()) {
                                var sourceExpanded by remember(requirementKey) { mutableStateOf(false) }
                                TextButton(onClick = { sourceExpanded = !sourceExpanded }) { Text(stringResource(if (sourceExpanded) R.string.materials_source_collapse else R.string.materials_source_expand)) }
                                if (sourceExpanded) line.requirement.sourceRows.forEach { source ->
                                    Text(stringResource(R.string.materials_source_row, source.sheetName, source.rowNumber, source.quantityPerSet), style = MaterialTheme.typography.labelLarge)
                                    Text(source.fields.entries.joinToString("\n") { "${it.key}：${it.value}" }, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                            Text(stringResource(R.string.bom_line_quantity, line.requirement.quantityPerSet, line.requirement.requiredQuantity, line.availableQuantity))
                            if (!releaseApplied) {
                                var quantity by remember(requirementKey, line.requirement.quantityPerSet) { mutableStateOf(line.requirement.quantityPerSet.toString()) }
                                QuantityInputField(quantity, { quantity = it }, label = stringResource(R.string.materials_per_set), enabled = !busy, modifier = Modifier.fillMaxWidth())
                                TextButton(enabled = !busy && quantity.toIntOrNull()?.let { it > 0 } == true, onClick = {
                                    runCatching { editableDraft().changeMaterialQuantity(requirementKey, quantity.toInt()) }.onSuccess {
                                        activePreset = it
                                        requestPreview()
                                    }.onFailure { message = context.getString(R.string.materials_edit_failed); messageIsError = true }
                                }) { Text(stringResource(R.string.materials_apply_quantity)) }
                            }
                            if (line.componentId != null && line.componentId in shortageIds) {
                                Text(stringResource(R.string.bom_stock_shortage), color = MaterialTheme.colorScheme.error)
                            }
                            if (line.componentId == null) {
                                line.candidateExplanation?.let { explanation ->
                                    Text(explanation, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Text(
                                    stringResource(
                                        if (line.candidates.isEmpty()) R.string.bom_match_none
                                        else R.string.bom_match_choose,
                                    ),
                                )
                                if (!searchExpanded) line.candidates.forEach { candidate ->
                                    TextButton(enabled = !busy, onClick = {
                                        selections = selections + selectionKeys.associateWith { candidate.inventoryId }
                                        requestPreview()
                                    }) { Text(candidate.matchingLabel()) }
                                }
                            } else {
                                Text(stringResource(R.string.bom_match_selected, line.componentSku.orEmpty()))
                            }
                            OutlinedButton(
                                enabled = !busy,
                                onClick = {
                                    expandedSearches = if (searchExpanded) {
                                        expandedSearches - requirementKey
                                    } else {
                                        expandedSearches + requirementKey
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(stringResource(R.string.bom_match_manual))
                            }
                            if (searchExpanded) {
                                SettingsTextField(
                                    value = selectionKeys.firstNotNullOfOrNull(searchQueries::get).orEmpty(),
                                    onValueChange = { query ->
                                        searchQueries = searchQueries + selectionKeys.associateWith { query }
                                    },
                                    label = { Text(stringResource(R.string.bom_match_search_label)) },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Button(
                                    enabled = !busy && selectionKeys.firstNotNullOfOrNull(searchQueries::get).orEmpty().isNotBlank(),
                                    onClick = ::requestPreview,
                                    modifier = Modifier.fillMaxWidth(),
                                ) { Text(stringResource(R.string.bom_match_search_action)) }
                                line.candidates.forEach { candidate ->
                                        TextButton(
                                            enabled = !busy,
                                            onClick = {
                                                 if (candidate.inventoryId == line.componentId) {
                                                     clearSelectionKeys = selectionKeys
                                                 } else {
                                                     selections = selections + selectionKeys.associateWith { candidate.inventoryId }
                                                     requestPreview()
                                                 }
                                            },
                                         ) {
                                             Text(if (candidate.inventoryId == line.componentId) {
                                                 stringResource(R.string.bom_selected_tap_to_clear, candidate.matchingLabel())
                                             } else candidate.matchingLabel())
                                         }
                                    }
                                if (selectionKeys.firstNotNullOfOrNull(searchQueries::get).orEmpty().isNotBlank() &&
                                     line.candidates.isEmpty()
                                ) {
                                    Text(stringResource(R.string.bom_match_search_empty))
                                }
                            }
                            TextButton(enabled = !busy, onClick = {
                                excludedKeys = excludedKeys + requirementKey
                                requestPreview()
                            }) { Text(stringResource(R.string.bom_skip_item)) }
                            BomProcurementActions(
                                entry = procurementByRequirement[requirementKey],
                                eligible = requirementKey in procurementEligibleKeys,
                                enabled = !busy && !procurement.busy,
                                onMark = { procurement.mark(current.parsed, listOf(line.requirement)) },
                                onRemove = { procurementByRequirement[requirementKey]?.let(procurement::remove) },
                            )
                        }
                    }
                }
                items(skippedRequirements, key = { "skip:${it.identity.canonicalKey}" }) { requirement ->
                    BomPanel {
                        Column(Modifier.padding(16.dp), Arrangement.spacedBy(4.dp)) {
                            BomMatchStatus(stringResource(R.string.bom_status_excluded), MaterialTheme.colorScheme.secondaryContainer)
                            Text(stringResource(R.string.bom_skipped_item, requirement.sku ?: requirement.model ?: requirement.name ?: stringResource(R.string.bom_mapping_unnamed)))
                            Text(stringResource(R.string.bom_skipped_hint), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            BomProcurementActions(
                                entry = procurementByRequirement[requirement.identity.canonicalKey],
                                eligible = false,
                                enabled = !busy && !procurement.busy,
                                onMark = {},
                                onRemove = { procurementByRequirement[requirement.identity.canonicalKey]?.let(procurement::remove) },
                            )
                            TextButton(enabled = !busy, onClick = {
                                excludedKeys = excludedKeys - requirement.identity.canonicalKey
                                requestPreview()
                            }) { Text(stringResource(R.string.bom_restore_item)) }
                        }
                    }
                }
                if (!releaseApplied) item {
                    Text(
                        stringResource(if (current.canCommit) R.string.bom_ready_to_review else if (current.lines.isEmpty()) R.string.bom_restore_to_release else R.string.bom_resolve_hint),
                        color = if (current.canCommit) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                    )
                }
                item {
                    BomProcurementSummary(
                        inTransit = procurementEntries.count { it.status == BomProcurementStatus.InTransit },
                        arrived = procurementEntries.count { it.status == BomProcurementStatus.ArrivedNeedsReview },
                        error = procurement.error,
                        enabled = !procurement.busy,
                        onReload = procurement::refresh,
                    )
                }
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(enabled = !busy, onClick = ::openBomSetup) {
                            Text(stringResource(R.string.bom_exit_back_to_setup))
                        }
                        if (!releaseApplied) {
                            TextButton(enabled = !busy, onClick = { presetToSave = current }) {
                                Text(stringResource(R.string.bom_save_preset))
                            }
                        }
                        OutlinedButton(
                            enabled = !busy,
                            onClick = { exportPicker.launch(context.getString(R.string.bom_export_filename, fileName.substringBeforeLast('.').ifBlank { "bom" })) },
                            modifier = Modifier.fillMaxWidth().testTag("bom_preview_export"),
                        ) { Text(if (BomShortageCsvExporter.shortageCount(current) == 0) stringResource(R.string.bom_export_csv_no_shortages) else stringResource(R.string.bom_export_shortages)) }
                        if (releaseApplied) {
                            OutlinedButton(
                                onClick = {
                                    releaseId = UUID.randomUUID().toString()
                                    batchId = UUID.randomUUID().toString()
                                    releaseApplied = false
                                    preview = null
                                    message = context.getString(R.string.bom_new_batch_created)
                                    messageIsError = false
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text(stringResource(R.string.bom_new_batch)) }
                        }
                    }
                }
            }
            Button(
                enabled = current.canCommit && !busy && !releaseApplied,
                onClick = { confirmKind = "bom" },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                shape = RoundedCornerShape(15.dp),
            ) {
                Text(when {
                    releaseApplied -> stringResource(R.string.v2_bom_release_completed)
                    problemLines.isNotEmpty() -> stringResource(R.string.v2_bom_resolve_first, problemLines.size)
                    else -> stringResource(R.string.bom_review_release, current.lines.size)
                })
            }
            }
            hubPreview?.let { current ->
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                item { previewHeader(true) }
                items(current.components, key = { it.sourceIndex }) { item ->
                    BomPanel {
                        Column(Modifier.padding(16.dp)) {
                            Text("${item.sku} · ${item.name}")
                            Text(stringResource(R.string.migration_stock_summary, item.quantity, item.category))
                        }
                    }
                }
                items(current.conflicts, key = { "conflict-${it.sourceIndex}" }) { conflict ->
                    Text(conflict.message, color = MaterialTheme.colorScheme.error)
                }
                items(current.issues, key = { "issue-${it.sourceIndex}" }) { issue ->
                    Text(issue.message, color = MaterialTheme.colorScheme.error)
                }
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (current.conflicts.any { !it.skipped }) {
                            OutlinedButton(
                                enabled = !busy,
                                onClick = {
                                    val bytes = fileBytes ?: return@OutlinedButton
                                    busy = true
                                    val token = session.token()
                                    viewModel.previewComponentHub(bytes, skipDuplicates = true) { result ->
                                        if (!session.isCurrent(token)) return@previewComponentHub
                                        busy = false
                                        result.onSuccess { hubPreview = it; message = context.getString(R.string.migration_conflicts_skipped, it.skippedDuplicateCount); messageIsError = false }
                                            .onFailure { message = it.message ?: context.getString(R.string.migration_skip_conflicts_failed); messageIsError = true }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text(stringResource(R.string.migration_skip_duplicates)) }
                        }
                        Button(
                            enabled = current.canConfirm && !busy,
                            onClick = { confirmKind = "hub" },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(stringResource(R.string.migration_confirm)) }
                    }
                }
            }
            }
        }
    }
    procurementOffer?.let { offer ->
        AlertDialog(
            onDismissRequest = { procurementOffer = null },
            title = { Text(stringResource(R.string.bom_procurement_export_title)) },
            text = { Text(stringResource(R.string.bom_procurement_export_body, offer.requirements.size)) },
            confirmButton = {
                Button(enabled = !procurement.busy, onClick = {
                    procurement.mark(offer.parsed, offer.requirements)
                    procurementOffer = null
                }) { Text(stringResource(R.string.bom_procurement_mark)) }
            },
            dismissButton = {
                TextButton(onClick = { procurementOffer = null }) {
                    Text(stringResource(R.string.bom_procurement_not_now))
                }
            },
        )
    }
    if (exitPending) {
        AlertDialog(
            onDismissRequest = { exitPending = false },
            title = { Text(stringResource(if (selectedMode == BomImportMode.Bom) {
                R.string.bom_exit_project_title
            } else R.string.bom_exit_title)) },
            text = {
                Column {
                    Text(stringResource(R.string.bom_exit_message))
                    if (hubPreview != null) {
                        TextButton(onClick = {
                            preview = null
                            hubPreview = null
                            message = ""
                            messageIsError = false
                            exitPending = false
                        }) { Text(stringResource(R.string.bom_exit_back_to_setup)) }
                    }
                }
            },
            confirmButton = {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Button(
                        onClick = {
                            exitPending = false
                            session.retainOnExit = true
                            onDismiss()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(R.string.bom_exit_keep)) }
                    TextButton(
                        onClick = { exitPending = false }, modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(R.string.bom_exit_cancel)) }
                    TextButton(
                        onClick = { session.resetSession(); onDismiss() },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.bom_exit_discard), color = MaterialTheme.colorScheme.error)
                    }
                }
            },
        )
    }
    clearSelectionKeys?.let { keys ->
        AlertDialog(
            onDismissRequest = { clearSelectionKeys = null },
            title = { Text(stringResource(R.string.bom_clear_match_title)) },
            text = { Text(stringResource(R.string.bom_clear_match_message)) },
            confirmButton = {
                TextButton(onClick = {
                    selections = clearBomSelections(selections, keys)
                    clearSelectionKeys = null
                    requestPreview()
                }) { Text(stringResource(R.string.bom_clear_match_confirm)) }
            },
            dismissButton = { TextButton(onClick = { clearSelectionKeys = null }) { Text(stringResource(R.string.bom_clear_match_cancel)) } },
        )
    }
    if (confirmKind == "hub") {
        val hub = hubPreview
        AlertDialog(
            onDismissRequest = { if (!busy) confirmKind = null },
            title = { Text(stringResource(R.string.migration_confirm_title)) },
            text = { Text(stringResource(R.string.migration_confirm_counts, hub?.components?.size ?: 0, hub?.skippedDuplicateCount ?: 0)) },
            confirmButton = {
                Button(enabled = !busy && hub != null, onClick = {
                    if (hub != null) {
                        busy = true
                        val token = session.token()
                        viewModel.importComponentHub(hub) { result ->
                            if (!session.isCurrent(token)) return@importComponentHub
                            busy = false
                            confirmKind = null
                            message = result.message
                            messageIsError = result.outcome == com.componentvault.android.data.bom.ComponentHubImportOutcome.REJECTED
                        }
                    }
                }) { Text(stringResource(R.string.v2_bom_confirm)) }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = { confirmKind = null }) {
                Text(stringResource(R.string.action_cancel))
            } },
        )
    }
    replaceSourceAction?.let { action ->
        AlertDialog(
            onDismissRequest = { replaceSourceAction = null },
            title = { Text(stringResource(R.string.materials_replace_title)) },
            text = { Text(stringResource(R.string.materials_replace_message)) },
            confirmButton = { TextButton(onClick = { replaceSourceAction = null; action() }) { Text(stringResource(R.string.materials_replace_confirm)) } },
            dismissButton = { TextButton(onClick = { replaceSourceAction = null }) { Text(stringResource(R.string.bom_clear_match_cancel)) } },
        )
    }
    presetToSave?.let { current ->
        val presetName = presets.firstOrNull { it.id == activePreset?.id }?.name ?: current.parsed.projectName
        val replacesExisting = presets.any { it.name.equals(presetName, ignoreCase = true) }
        AlertDialog(
            onDismissRequest = { presetToSave = null },
            title = { Text(stringResource(R.string.bom_save_preset)) },
            text = { Text(stringResource(if (replacesExisting) R.string.bom_preset_overwrite_notice else R.string.bom_preset_save_notice, presetName)) },
            confirmButton = {
                TextButton(onClick = {
                    runCatching {
                        val saved = presetStore.save(BomPreset(
                            id = activePreset?.id ?: UUID.randomUUID().toString(),
                            name = presetName,
                            parsed = current.parsed.copy(sourceName = current.parsed.sourceName.ifBlank { fileName }),
                            selections = selections,
                            excludedKeys = excludedKeys,
                        ))
                        saved to presetStore.list()
                    }.onSuccess { (saved, updated) ->
                        if (activePreset != null) activePreset = saved
                        presets = updated
                        message = context.getString(R.string.bom_preset_saved)
                        messageIsError = false
                        viewModel.refreshSyncConfiguration()
                    }.onFailure {
                        message = it.message ?: context.getString(R.string.bom_preset_save_failed)
                        messageIsError = true
                    }
                    presetToSave = null
                }) { Text(stringResource(R.string.bom_save_preset)) }
            },
            dismissButton = { TextButton(onClick = { presetToSave = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    presetToDelete?.let { preset ->
        AlertDialog(
            onDismissRequest = { presetToDelete = null },
            title = { Text(stringResource(R.string.bom_delete_preset_title)) },
            text = { Text(stringResource(R.string.bom_delete_preset_message, preset.name)) },
            confirmButton = {
                TextButton(onClick = {
                    runCatching {
                        presetStore.delete(preset.id)
                        presetStore.list()
                    }.onSuccess {
                        presets = it
                        message = context.getString(R.string.bom_preset_deleted)
                        messageIsError = false
                        viewModel.refreshSyncConfiguration()
                    }.onFailure {
                        message = it.message ?: context.getString(R.string.bom_preset_delete_failed)
                        messageIsError = true
                    }
                    presetToDelete = null
                }) { Text(stringResource(R.string.bom_delete)) }
            },
            dismissButton = { TextButton(onClick = { presetToDelete = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

@Composable
private fun ProjectReleaseReview(
    preview: BomReleasePreview,
    excludedCount: Int,
    locations: List<com.componentvault.android.model.StorageLocationRecord>,
    busy: Boolean,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
) {
    val summary = stringResource(R.string.bom_confirm_summary, preview.parsed.projectName,
        preview.parsed.productionSets, preview.lines.size, excludedCount,
        preview.lines.sumOf { it.requirement.requiredQuantity.toLong() })
    SettingsRouteScaffold(
        title = stringResource(R.string.v2_bom_release_title),
        caption = stringResource(R.string.v2_bom_release_confirm_hint),
        onBack = onCancel,
        navigationEnabled = !busy,
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).padding(horizontal = 18.dp)) {
            LazyColumn(Modifier.weight(1f).testTag("bom_release_review"),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item { if (busy) LinearProgressIndicator(Modifier.fillMaxWidth()) }
                item { SettingsFormNote(summary) }
                items(preview.lines, key = { it.requirement.identity.canonicalKey }) { line ->
                    Column {
                        SettingsStatusRow(
                            line.componentSku ?: stringResource(R.string.v2_bom_release_missing_sku),
                            "× ${line.requirement.requiredQuantity}",
                        )
                        line.allocationPlan.forEach { allocation ->
                            SettingsStatusRow(
                                displayLocationName(allocation.locationId, locations, allocation.locationId),
                                allocation.quantity.toString(),
                            )
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                FilledTonalButton(
                    enabled = !busy, onClick = onCancel, shape = RoundedCornerShape(15.dp),
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) { Text(stringResource(R.string.action_cancel)) }
                Button(
                    enabled = !busy && preview.canCommit, onClick = onConfirm, shape = RoundedCornerShape(15.dp),
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("bom_release_confirm"),
                ) { Text(stringResource(R.string.v2_bom_confirm)) }
            }
        }
    }
}

@Composable
private fun ProjectMaterialPicker(
    viewModel: InventoryViewModel,
    query: String,
    onQuery: (String) -> Unit,
    enabled: Boolean,
    onAdd: (com.componentvault.android.model.ComponentRecord) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SettingsTextField(query, onQuery, label = { Text(stringResource(R.string.materials_search)) },
            placeholder = { Text(stringResource(R.string.materials_search_hint)) }, enabled = enabled, modifier = Modifier.fillMaxWidth())
        if (query.isNotBlank()) {
            val matches = viewModel.projectMaterialComponents().filter {
                InventorySearch.matches(it, query)
            }.take(30)
            if (matches.isEmpty()) Text(stringResource(R.string.materials_search_empty))
            matches.forEach { component ->
                TextButton(onClick = { onAdd(component) }, enabled = enabled) {
                    Text(stringResource(R.string.materials_search_result, component.sku, component.name, component.quantity))
                }
            }
        }
    }
}

@Composable
private fun BomMatchStatus(text: String, color: androidx.compose.ui.graphics.Color) {
    Surface(color = color, shape = MaterialTheme.shapes.small) {
        Text(text, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium)
    }
}

private fun com.componentvault.android.data.bom.InventoryMatchCandidate.matchingLabel(): String =
    listOfNotNull(
        sku,
        model?.takeIf(String::isNotBlank),
        packageName?.takeIf(String::isNotBlank),
        displayName?.takeIf(String::isNotBlank),
    ).distinct().joinToString(" · ")

@Composable
private fun BomColumnMappingEditor(
    inspection: BomTableInspection,
    mapping: BomColumnMapping,
    onChange: (BomColumnMapping) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.bom_mapping_help), color = MaterialTheme.colorScheme.onSurfaceVariant)
            MappingRow(stringResource(R.string.bom_mapping_part_number), inspection, mapping.sku, true) { onChange(mapping.copy(sku = it)) }
            MappingRow(stringResource(R.string.bom_mapping_model), inspection, mapping.model, true) { onChange(mapping.copy(model = it)) }
            MappingRow(stringResource(R.string.bom_mapping_quantity), inspection, mapping.quantity, false) { onChange(mapping.copy(quantity = it)) }
            MappingRow(stringResource(R.string.bom_mapping_package), inspection, mapping.packageName, true) { onChange(mapping.copy(packageName = it)) }
            MappingRow(stringResource(R.string.bom_mapping_name), inspection, mapping.name, true) { onChange(mapping.copy(name = it)) }
            MappingRow(stringResource(R.string.bom_mapping_reference), inspection, mapping.reference, true) { onChange(mapping.copy(reference = it)) }
            if (mapping.quantity == null || mapping.sku == null && mapping.model == null && mapping.name == null) {
                Text(stringResource(R.string.bom_mapping_missing_fields), color = MaterialTheme.colorScheme.error)
            }
    }
}

@Composable
private fun MappingRow(label: String, inspection: BomTableInspection, selected: Int?, optional: Boolean, onSelect: (Int?) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val headers = inspection.headers
    val unnamed = stringResource(R.string.bom_mapping_unnamed)
    val unused = stringResource(R.string.bom_mapping_unused)
    fun option(index: Int): String {
        val sample = inspection.sampleRows.firstNotNullOfOrNull { row -> row.getOrNull(index)?.takeIf(String::isNotBlank) }
        return "${index + 1}. ${headers[index].ifBlank { unnamed }}" +
            (sample?.let { "（${it.take(28)}）" } ?: "")
    }
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        Box {
            Surface(
                onClick = { expanded = true },
                modifier = Modifier.fillMaxWidth().heightIn(min = 49.dp),
                shape = RoundedCornerShape(13.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, colors.outlineVariant),
                color = colors.surface,
            ) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(selected?.takeIf { it in headers.indices }?.let(::option) ?: unused,
                        Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Icon(painterResource(R.drawable.v2_chevron_down), contentDescription = null,
                        modifier = Modifier.padding(start = 8.dp))
                }
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false },
                modifier = Modifier.heightIn(max = 320.dp)) {
                if (optional) DropdownMenuItem(text = { Text(unused) }, onClick = { onSelect(null); expanded = false })
                headers.indices.forEach { index ->
                    DropdownMenuItem(text = { Text(option(index)) }, onClick = { onSelect(index); expanded = false })
                }
            }
        }
    }
}

@Composable
private fun BomPanel(content: @Composable () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(15.dp),
        color = MaterialTheme.colorScheme.surface,
    ) { content() }
}

@Composable
private fun ProjectCostSection(current: BomReleasePreview, expanded: Boolean, onToggle: () -> Unit) {
    val costs = com.componentvault.android.data.bom.BomCostSummary.calculate(current.lines, current.parsed.productionSets)
    val batch = costs.knownSubtotal.setScale(2, java.math.RoundingMode.HALF_EVEN).toPlainString()
    val perSet = costs.perSetKnownSubtotal.setScale(2, java.math.RoundingMode.HALF_EVEN).toPlainString()
    Text(
        stringResource(
            if (costs.complete) R.string.v2_bom_cost_compact else R.string.v2_bom_cost_compact_known,
            perSet, batch, costs.missingLines.size,
        ),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    TextButton(onClick = onToggle) {
        Text(stringResource(if (expanded) R.string.v2_bom_hide_cost_details else R.string.v2_bom_show_cost_details))
    }
    if (expanded) {
        costs.missingLines.forEach { line ->
            Text(
                stringResource(
                    if (line.componentId == null) R.string.v2_bom_cost_unmatched_line else R.string.v2_bom_cost_unknown_line,
                    line.componentSku ?: line.requirement.name ?: line.requirement.identity.canonicalKey,
                ),
                modifier = Modifier.padding(vertical = 4.dp),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        SettingsFormNote(stringResource(R.string.v2_bom_cost_estimate_hint))
    }
}

@Composable
private fun StatusMessage(message: String, isError: Boolean) {
    Text(
        text = message,
        style = MaterialTheme.typography.bodyMedium,
        color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
        modifier = Modifier.semantics {
            liveRegion = LiveRegionMode.Polite
            if (isError) error(message)
        },
    )
}
