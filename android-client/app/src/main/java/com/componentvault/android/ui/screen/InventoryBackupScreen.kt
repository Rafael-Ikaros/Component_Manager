package com.componentvault.android.ui.screen

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import com.componentvault.android.data.InventoryDatabaseHelper
import com.componentvault.android.data.InventoryPackLocalOperations
import com.componentvault.android.data.WarehouseWorkbookSnapshot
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
    var labelExportDialogVisible by remember { mutableStateOf(false) }
    var labelExportBusy by remember { mutableStateOf(false) }
    var selectedLocationsOnly by remember { mutableStateOf(false) }
    var selectedLocationIds by remember { mutableStateOf<Set<String?>>(emptySet()) }
    var packBusy by remember { mutableStateOf(false) }
    var packMessage by remember { mutableStateOf("") }
    var packRestoreMode by remember { mutableStateOf("replace") }
    var confirmPackReplace by remember { mutableStateOf(false) }
    val packDatabase = remember(context.applicationContext) { InventoryDatabaseHelper(context.applicationContext) }
    val packOperations = remember(packDatabase) {
        InventoryPackLocalOperations(context.applicationContext, packDatabase)
    }
    DisposableEffect(packDatabase) { onDispose { packDatabase.close() } }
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
    val createPack = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/vnd.component-vault.pack+zip"),
    ) { uri ->
        if (uri != null) {
            packBusy = true
            packMessage = ""
            scope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        packOperations.export(uri)
                    }
                }.onSuccess { packMessage = "本机 PACK 完整备份已导出。" }
                    .onFailure { packMessage = it.message ?: "PACK 备份导出失败。" }
                packBusy = false
            }
        }
    }
    val openPack = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            packBusy = true
            packMessage = ""
            scope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        packOperations.restore(uri, packRestoreMode)
                    }
                }.onSuccess { result ->
                    viewModel.refresh()
                    packMessage = "本机 PACK ${if (result.mode == "merge") "合并" else "完整恢复"}完成：${result.rows} 条记录，${result.photos} 张图片。未连接同步服务器。"
                }.onFailure { packMessage = it.message ?: "PACK 导入失败。" }
                packBusy = false
            }
        }
    }
    val createLabels = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
    ) { uri ->
        val selectedColumns = pendingLabelColumns
        val selectedRows = pendingLabelRows
        pendingLabelRows = emptyList()
        pendingLabelColumns = emptySet()
        if (uri != null) {
            if (selectedColumns.isEmpty()) {
                labelExportMessage = context.getString(R.string.label_workbook_export_retry)
            } else {
                labelExportBusy = true
                scope.launch {
                    runCatching {
                        val bytes = withContext(Dispatchers.Default) {
                            val warehouse = withContext(Dispatchers.IO) { WarehouseWorkbookSnapshot.read(context.applicationContext) }
                            LabelWorkbookExporter.exportRows(selectedRows, selectedColumns, warehouse)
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
    SecondaryPageScaffold(
        title = stringResource(R.string.backup_title),
        onBack = onDismiss,
    ) { padding ->
        Column(
            Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(stringResource(R.string.backup_description))
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("PACK 完整备份（本机快照）", style = MaterialTheme.typography.titleMedium)
                    Text("适合完整迁移或灾难恢复。直接从本机数据库、BOM 预设和本地图片生成文件，不需要同步服务器、账户或网络。", style = MaterialTheme.typography.bodySmall)
                    Button(
                        onClick = { createPack.launch("component-vault-backup.pack") },
                        enabled = !packBusy,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("导出 PACK") }
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        RadioButton(selected = packRestoreMode == "merge", onClick = { packRestoreMode = "merge" })
                        Text("合并导入")
                        RadioButton(selected = packRestoreMode == "replace", onClick = { packRestoreMode = "replace" })
                        Text("完整恢复")
                    }
                    OutlinedButton(
                        onClick = { if (packRestoreMode == "replace") confirmPackReplace = true else openPack.launch(arrayOf("application/vnd.component-vault.pack+zip", "application/zip")) },
                        enabled = !packBusy,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("选择 PACK 并导入") }
                    Text("合并恢复会按记录 ID 写入备份内容并保留其他本机记录；完整恢复会替换本机库存、分类树、流水和 BOM 预设。PACK 不会自动连接或触发同步服务器。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (packBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (packMessage.isNotBlank()) Text(packMessage, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
            }
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Excel 表格备份与恢复", style = MaterialTheme.typography.titleMedium)
                    Text("适合查看、筛选和跨系统迁移元件数据。Excel 备份保留现有表格兼容与导入预览流程；它不是完整数据快照。", style = MaterialTheme.typography.bodySmall)
                    Button(
                        onClick = { create.launch("component-vault-backup.xlsx") },
                        enabled = !state.loading,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(R.string.backup_create)) }
                    OutlinedButton(
                        onClick = { open.launch(arrayOf("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "application/zip")) },
                        enabled = !state.loading,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(R.string.backup_choose)) }
                }
            }
            if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            state.preview?.let { preview ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            stringResource(if (preview.workbook.source.name == "ComponentVault") R.string.backup_own_source else R.string.backup_lcsc_source),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(stringResource(R.string.backup_counts, preview.newComponentCount, preview.newLocationCount, preview.skippedComponentCount))
                        preview.warnings.forEach { warning -> Text("• $warning", color = MaterialTheme.colorScheme.tertiary) }
                        Text(stringResource(R.string.backup_merge_notice), style = MaterialTheme.typography.bodySmall)
                        Button(
                            onClick = viewModel::confirmInventoryRestore,
                            enabled = !state.loading && (preview.newComponentCount > 0 || preview.newLocationCount > 0),
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(stringResource(R.string.backup_confirm)) }
                    }
                }
            }
            if (state.message.isNotBlank()) Text(state.message)
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.label_workbook_export_title), style = MaterialTheme.typography.titleMedium)
                    Text("导出标签打印字段，并同时附带当前耗材仓库与零件仓库两个工作表。", style = MaterialTheme.typography.bodyMedium)
                    Button(
                        onClick = { labelExportDialogVisible = true },
                        enabled = !state.loading && !labelExportBusy,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(R.string.label_workbook_export_action)) }
                    Text("工作簿将包含：标签打印数据、耗材仓库、零件仓库。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (labelExportMessage.isNotBlank()) Text(labelExportMessage)
                }
            }
        }
    }
    if (confirmPackReplace) {
        AlertDialog(
            onDismissRequest = { confirmPackReplace = false },
            title = { Text("确认完整恢复 PACK？") },
            text = { Text("此操作会完整替换本机元件、耗材、零件库存、仓库分类树、库存流水、BOM 预设和本地图片。不会修改服务器数据。建议先导出当前 PACK 备份。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmPackReplace = false
                    openPack.launch(arrayOf("application/vnd.component-vault.pack+zip", "application/zip"))
                }) { Text("继续选择文件") }
            },
            dismissButton = { TextButton(onClick = { confirmPackReplace = false }) { Text("取消") } },
        )
    }
    if (labelExportDialogVisible) {
        AlertDialog(
            onDismissRequest = { labelExportDialogVisible = false },
            title = { Text(stringResource(R.string.label_workbook_export_title)) },
            text = {
                Column {
                    LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    item { Text(stringResource(R.string.label_workbook_export_locations_title), style = MaterialTheme.typography.titleSmall) }
                    item {
                        Row(Modifier.fillMaxWidth().clickable { selectedLocationsOnly = false }, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            RadioButton(selected = !selectedLocationsOnly, onClick = { selectedLocationsOnly = false })
                            Text(stringResource(R.string.label_workbook_export_all_locations))
                        }
                    }
                    item {
                        Row(Modifier.fillMaxWidth().clickable { selectedLocationsOnly = true }, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            RadioButton(selected = selectedLocationsOnly, onClick = { selectedLocationsOnly = true })
                            Text(stringResource(R.string.label_workbook_export_selected_locations))
                        }
                    }
                    if (selectedLocationsOnly) {
                        items(locationOptions) { (id, name) ->
                            Row(Modifier.fillMaxWidth().clickable {
                                selectedLocationIds = if (id in selectedLocationIds) selectedLocationIds - id else selectedLocationIds + id
                            }, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                Checkbox(
                                    checked = id in selectedLocationIds,
                                    onCheckedChange = { checked ->
                                        selectedLocationIds = if (checked) selectedLocationIds + id else selectedLocationIds - id
                                    },
                                )
                                Text(if (id == null) stringResource(R.string.label_workbook_export_unknown_location)
                                    else if (name == id) name else "$name ($id)")
                            }
                        }
                    }
                    item { Text(stringResource(R.string.label_workbook_export_fields_title), style = MaterialTheme.typography.titleSmall) }
                    items(LabelWorkbookColumn.entries) { column ->
                        Row(Modifier.fillMaxWidth().clickable {
                            labelColumns = if (column in labelColumns) labelColumns - column else labelColumns + column
                        }, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            Checkbox(
                                checked = column in labelColumns,
                                onCheckedChange = { checked -> labelColumns = if (checked) labelColumns + column else labelColumns - column },
                            )
                            Text(labelWorkbookColumnTitle(column))
                        }
                    }
                    }
                    Text(stringResource(R.string.label_workbook_export_preview_count, previewRows.size))
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingLabelRows = previewRows.toList()
                        pendingLabelColumns = labelColumns.toSet()
                        labelExportDialogVisible = false
                        createLabels.launch("component-vault-labels.xlsx")
                    },
                    enabled = labelColumns.isNotEmpty() && previewRows.isNotEmpty(),
                ) { Text(stringResource(R.string.label_workbook_export_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { labelExportDialogVisible = false }) { Text(stringResource(R.string.label_workbook_export_cancel)) }
            },
        )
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
