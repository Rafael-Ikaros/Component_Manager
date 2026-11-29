package com.componentvault.android.ui.screen

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.componentvault.android.R
import com.componentvault.android.data.LabelWorkbookColumn
import com.componentvault.android.data.LabelWorkbookExporter
import com.componentvault.android.data.WorkbookSource
import com.componentvault.android.model.ComponentRecord
import com.componentvault.android.model.ComponentAllocationRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun InventoryBackupScreen(
    viewModel: InventoryViewModel,
    components: List<ComponentRecord> = emptyList(),
    onDismiss: () -> Unit,
) {
    val state = viewModel.backupUiState
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var labelColumns by remember { mutableStateOf(LabelWorkbookExporter.defaultColumns) }
    var labelExportMessage by remember { mutableStateOf("") }
    var labelExportVisible by remember { mutableStateOf(false) }
    var labelExportBusy by remember { mutableStateOf(false) }
    var selectedLocationsOnly by remember { mutableStateOf(false) }
    var selectedLocationIds by remember { mutableStateOf<Set<String?>>(emptySet()) }
    var pendingLabelRows by remember { mutableStateOf<List<LabelWorkbookExporter.Row>>(emptyList()) }
    var pendingLabelColumns by remember { mutableStateOf<Set<LabelWorkbookColumn>>(emptySet()) }
    val allocations = viewModel.uiState.inventory.allocations
    val activeComponents = components.filterNot(ComponentRecord::deleted)
    val activeComponentIds = activeComponents.map(ComponentRecord::id).toSet()
    val assignedComponentIds = allocations.map(ComponentAllocationRecord::componentId).toSet()
    val locationOptions = buildList {
        allocations.filter { it.componentId in activeComponentIds }
            .forEach { add(it.locationId.takeIf(String::isNotBlank) to it.locationName) }
        activeComponents.filter { it.id !in assignedComponentIds }
            .forEach { add(it.location.takeIf(String::isNotBlank) to it.location) }
    }.distinctBy { it.first }.sortedWith(compareBy({ it.first != null }, { it.second.lowercase() }))
    val previewRows = LabelWorkbookExporter.rows(
        components, allocations, if (selectedLocationsOnly) selectedLocationIds else null,
    )
    val create = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
    ) { uri -> uri?.let(viewModel::exportInventoryBackup) }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(viewModel::previewInventoryBackup)
    }
    val createLabels = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
    ) { uri ->
        val selectedColumns = pendingLabelColumns
        val selectedRows = pendingLabelRows
        pendingLabelRows = emptyList()
        pendingLabelColumns = emptySet()
        if (uri != null) {
            if (selectedRows.isEmpty() || selectedColumns.isEmpty()) {
                labelExportMessage = context.getString(R.string.label_workbook_export_retry)
            } else {
                labelExportBusy = true
                scope.launch {
                    runCatching {
                        val bytes = withContext(Dispatchers.Default) {
                            LabelWorkbookExporter.exportRows(selectedRows, selectedColumns)
                        }
                        withContext(Dispatchers.IO) {
                            context.contentResolver.openOutputStream(uri, "w")?.use { it.write(bytes) }
                                ?: error("无法打开导出文件。")
                        }
                    }.onSuccess {
                        labelExportMessage = context.getString(R.string.label_workbook_export_success)
                    }.onFailure {
                        labelExportMessage = it.message ?: context.getString(R.string.label_workbook_export_failure)
                    }
                    labelExportBusy = false
                }
            }
        }
    }
    if (labelExportVisible) {
        LabelWorkbookFilterPage(
            selectedLocationsOnly = selectedLocationsOnly,
            onScopeChange = { selectedLocationsOnly = it },
            locationOptions = locationOptions,
            selectedLocationIds = selectedLocationIds,
            onLocationChange = { id, checked ->
                selectedLocationIds = if (checked) selectedLocationIds + id else selectedLocationIds - id
            },
            labelColumns = labelColumns,
            onColumnChange = { column, checked ->
                labelColumns = if (checked) labelColumns + column else labelColumns - column
            },
            previewRowCount = previewRows.size,
            onDismiss = { labelExportVisible = false },
            onConfirm = {
                pendingLabelRows = previewRows.toList()
                pendingLabelColumns = labelColumns.toSet()
                labelExportVisible = false
                createLabels.launch("component-vault-labels.xlsx")
            },
        )
        return
    }
    val preview = state.preview
    if (preview != null) {
        val cancel = { viewModel.clearInventoryBackupState() }
        SettingsRouteScaffold(
            title = stringResource(R.string.v2_backup_review_title),
            caption = stringResource(R.string.v2_backup_restore_hint),
            onBack = cancel,
            navigationEnabled = !state.loading,
        ) { padding ->
            Column(
                Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)
                    .padding(horizontal = 18.dp),
            ) {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                    SettingsFormSection(title = stringResource(R.string.v2_backup_review_source)) {
                        Text(state.displayName ?: stringResource(R.string.v2_backup_filename_unavailable),
                            style = MaterialTheme.typography.titleMedium)
                        Text(
                            stringResource(when (preview.workbook.source) {
                                WorkbookSource.ComponentVault -> R.string.backup_own_source
                                WorkbookSource.LcscAndroidErp -> R.string.backup_lcsc_source
                            }),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        RestoreCount(preview.newComponentCount, R.string.v2_backup_new_parts, Modifier.weight(1f))
                        RestoreCount(preview.newLocationCount, R.string.v2_backup_new_locations, Modifier.weight(1f))
                        RestoreCount(preview.skippedComponentCount, R.string.v2_backup_skipped_parts, Modifier.weight(1f))
                    }
                    if (preview.warnings.isNotEmpty()) {
                        SettingsFormSection(title = stringResource(R.string.v2_backup_review_warning)) {
                            preview.warnings.forEach { warning -> Text(warning, color = MaterialTheme.colorScheme.tertiary) }
                        }
                    }
                    SettingsFormNote(stringResource(R.string.backup_merge_notice))
                    if (state.message.isNotBlank()) Text(state.message, style = MaterialTheme.typography.bodySmall)
                }
                BackupActionFooter(
                    onDismiss = cancel,
                    cancelLabel = stringResource(R.string.action_cancel),
                    onConfirm = viewModel::confirmInventoryRestore,
                    confirmLabel = stringResource(R.string.backup_confirm),
                    confirmEnabled = !state.loading && (preview.newComponentCount > 0 || preview.newLocationCount > 0),
                    cancelEnabled = !state.loading,
                )
            }
        }
        return
    }
    SettingsRouteScaffold(
        title = stringResource(R.string.appearance_backup_title),
        caption = stringResource(R.string.appearance_backup_hint),
        onBack = onDismiss,
    ) { padding ->
        Column(
            Modifier.padding(padding).consumeWindowInsets(padding).verticalScroll(rememberScrollState())
                .padding(start = 18.dp, end = 18.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surface) {
                Column {
                    SettingsSectionCard(
                        title = stringResource(R.string.v2_backup_export),
                        supporting = stringResource(R.string.v2_backup_export_hint),
                        icon = R.drawable.v2_download,
                        selected = false,
                        enabled = !state.loading,
                        onClick = { create.launch("component-vault-backup.xlsx") },
                    )
                    HorizontalDivider(Modifier.padding(start = 51.dp, end = 16.dp))
                    SettingsSectionCard(
                        title = stringResource(R.string.v2_backup_restore),
                        supporting = stringResource(R.string.v2_backup_restore_hint),
                        icon = R.drawable.v2_folder_open,
                        selected = false,
                        enabled = !state.loading,
                        onClick = { open.launch(arrayOf("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "application/zip")) },
                    )
                    HorizontalDivider(Modifier.padding(start = 51.dp, end = 16.dp))
                    SettingsSectionCard(
                        title = stringResource(R.string.v2_backup_labels),
                        supporting = stringResource(R.string.v2_backup_labels_hint),
                        icon = R.drawable.v2_file_spreadsheet,
                        selected = false,
                        enabled = !state.loading && !labelExportBusy && activeComponents.isNotEmpty(),
                        onClick = { labelExportVisible = true },
                    )
                }
            }
            if (activeComponents.isEmpty()) {
                Text(stringResource(R.string.label_workbook_export_empty), style = MaterialTheme.typography.bodySmall)
            }
            if (labelExportMessage.isNotBlank()) Text(labelExportMessage)
            if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (state.message.isNotBlank()) Text(state.message)
        }
    }
}

@Composable
private fun RestoreCount(count: Int, label: Int, modifier: Modifier) {
    Surface(modifier, shape = RoundedCornerShape(13.dp), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(count.toString(), style = MaterialTheme.typography.titleLarge)
            Text(stringResource(label), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun LabelWorkbookFilterPage(
    selectedLocationsOnly: Boolean,
    onScopeChange: (Boolean) -> Unit,
    locationOptions: List<Pair<String?, String>>,
    selectedLocationIds: Set<String?>,
    onLocationChange: (String?, Boolean) -> Unit,
    labelColumns: Set<LabelWorkbookColumn>,
    onColumnChange: (LabelWorkbookColumn, Boolean) -> Unit,
    previewRowCount: Int,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val nameCounts = remember(locationOptions) { locationOptions.groupingBy { it.second }.eachCount() }
    SettingsRouteScaffold(
        title = stringResource(R.string.label_workbook_export_title),
        caption = stringResource(R.string.v2_backup_labels_hint),
        onBack = onDismiss,
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)
            .padding(horizontal = 18.dp)) {
            LazyColumn(
                Modifier.weight(1f).testTag("label_workbook_export_filters"),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item { Text(stringResource(R.string.label_workbook_export_locations_title), style = MaterialTheme.typography.titleSmall) }
                item {
                    Surface(shape = RoundedCornerShape(15.dp), color = MaterialTheme.colorScheme.surface) {
                        Column(Modifier.selectableGroup()) {
                            listOf(false, true).forEach { specific ->
                                val selected = selectedLocationsOnly == specific
                                Row(
                                    Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                        .selectable(selected, role = Role.RadioButton) { onScopeChange(specific) }
                                        .padding(horizontal = 12.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(stringResource(if (specific) R.string.label_workbook_export_selected_locations
                                        else R.string.label_workbook_export_all_locations), Modifier.weight(1f))
                                    RadioButton(selected = selected, onClick = null)
                                }
                            }
                        }
                    }
                }
                if (selectedLocationsOnly) {
                    items(locationOptions) { (id, name) ->
                        ExportCheckboxRow(
                            label = when {
                                id == null -> stringResource(R.string.label_workbook_export_unknown_location)
                                name.isBlank() -> id
                                nameCounts.getValue(name) > 1 -> stringResource(R.string.v2_backup_label_location_code, name, id)
                                else -> name
                            },
                            checked = id in selectedLocationIds,
                            onChange = { onLocationChange(id, it) },
                        )
                    }
                }
                item { Text(stringResource(R.string.label_workbook_export_fields_title), style = MaterialTheme.typography.titleSmall) }
                items(LabelWorkbookColumn.entries) { column ->
                    ExportCheckboxRow(labelWorkbookColumnTitle(column), column in labelColumns) { onColumnChange(column, it) }
                }
            }
            SettingsFormNote(stringResource(R.string.label_workbook_export_preview_count, previewRowCount))
            BackupActionFooter(
                onDismiss = onDismiss,
                cancelLabel = stringResource(R.string.label_workbook_export_cancel),
                onConfirm = onConfirm,
                confirmLabel = stringResource(R.string.label_workbook_export_confirm),
                confirmEnabled = labelColumns.isNotEmpty() && previewRowCount > 0,
            )
        }
    }
}

@Composable
private fun ExportCheckboxRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Surface(shape = RoundedCornerShape(13.dp), color = MaterialTheme.colorScheme.surface) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .toggleable(checked, role = Role.Checkbox, onValueChange = onChange).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, Modifier.weight(1f))
            Checkbox(checked = checked, onCheckedChange = null)
        }
    }
}

@Composable
private fun BackupActionFooter(
    onDismiss: () -> Unit,
    cancelLabel: String,
    onConfirm: () -> Unit,
    confirmLabel: String,
    confirmEnabled: Boolean,
    cancelEnabled: Boolean = true,
) {
    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
        FilledTonalButton(
            onClick = onDismiss,
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            shape = RoundedCornerShape(15.dp),
            enabled = cancelEnabled,
        ) { Text(cancelLabel) }
        Button(
            onClick = onConfirm,
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            shape = RoundedCornerShape(15.dp),
            enabled = confirmEnabled,
        ) { Text(confirmLabel) }
    }
}

@Composable
private fun labelWorkbookColumnTitle(column: LabelWorkbookColumn): String = stringResource(
    when (column) {
        LabelWorkbookColumn.Name -> R.string.label_workbook_column_name
        LabelWorkbookColumn.Sku -> R.string.label_workbook_column_sku
        LabelWorkbookColumn.Model -> R.string.label_workbook_column_model
        LabelWorkbookColumn.PackageName -> R.string.label_workbook_column_package
        LabelWorkbookColumn.Category -> R.string.label_workbook_column_category
        LabelWorkbookColumn.Location -> R.string.label_workbook_column_location
        LabelWorkbookColumn.Quantity -> R.string.label_workbook_column_quantity
        LabelWorkbookColumn.LongQrText -> R.string.label_workbook_column_long_qr
        LabelWorkbookColumn.ShortQrText -> R.string.label_workbook_column_short_qr
    },
)
