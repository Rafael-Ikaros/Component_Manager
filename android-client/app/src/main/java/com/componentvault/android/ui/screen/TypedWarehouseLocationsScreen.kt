package com.componentvault.android.ui.screen

import android.database.sqlite.SQLiteDatabase
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.componentvault.android.R
import com.componentvault.android.data.InventoryDatabaseHelper
import com.componentvault.android.data.WarehouseTreeRepository
import com.componentvault.android.model.OperationResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun TypedWarehouseLocationsScreen(
    rootId: String,
    onDismiss: () -> Unit,
    tabs: @Composable (Boolean) -> Unit,
    onPrintLabel: (String, String) -> Unit,
    onInventoryChanged: () -> Unit = {},
) {
    val context = LocalContext.current.applicationContext
    val isFilament = rootId == WarehouseTreeRepository.FILAMENT_ROOT_ID
    val text = rememberFeatureText()
    val scope = rememberCoroutineScope()
    var locations by remember(rootId) { mutableStateOf<List<WarehouseTreeRepository.WarehouseLocation>?>(null) }
    var warehouseParents by remember(rootId) { mutableStateOf(emptyList<Pair<String, String>>()) }
    var mutationRevision by remember(rootId) { mutableStateOf(0) }
    var showAll by rememberSaveable { mutableStateOf(false) }
    var menuExpanded by remember { mutableStateOf(false) }
    var creating by rememberSaveable { mutableStateOf(false) }
    val listStateHolder = rememberSaveableStateHolder()

    fun readLocations(db: SQLiteDatabase) =
        WarehouseTreeRepository.locations(db, rootId) to
            WarehouseTreeRepository.parentOptions(db, rootId).filter { it.first != rootId }

    LaunchedEffect(context, rootId) {
        val startRevision = mutationRevision
        val (loadedLocations, loadedParents) = withContext(Dispatchers.IO) {
            val helper = InventoryDatabaseHelper(context)
            try {
                readLocations(helper.readableDatabase)
            } finally {
                helper.close()
            }
        }
        if (mutationRevision == startRevision) {
            locations = loadedLocations
            warehouseParents = loadedParents
        }
    }

    fun mutate(complete: (OperationResult) -> Unit, action: (SQLiteDatabase) -> Unit) {
        val failure = text.get(R.string.feature_warehouse_tree_operation_failed_414)
        val success = text.get(R.string.feature_warehouse_tree_updated_413)
        val revision = ++mutationRevision
        scope.launch {
            try {
                val (loadedLocations, loadedParents) = withContext(Dispatchers.IO) {
                    val helper = InventoryDatabaseHelper(context)
                    try {
                        val db = helper.writableDatabase
                        db.beginTransaction()
                        try {
                            action(db)
                            readLocations(db).also { db.setTransactionSuccessful() }
                        } finally {
                            db.endTransaction()
                        }
                    } finally {
                        helper.close()
                    }
                }
                if (mutationRevision == revision) {
                    locations = loadedLocations
                    warehouseParents = loadedParents
                }
                onInventoryChanged()
                complete(OperationResult(true, success))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                complete(OperationResult(false, error.message ?: failure))
            }
        }
    }

    if (creating) {
        AddTypedWarehouseLocationScreen(
            isFilament = isFilament,
            parents = warehouseParents,
            onDismiss = { creating = false },
            onSave = { parentName, name, complete ->
                mutate({ result ->
                    if (result.isSuccess && isFilament) showAll = true
                    complete(result)
                }) { db ->
                    val parentId = WarehouseTreeRepository.createMiscGroup(db, rootId, rootId, parentName)
                    WarehouseTreeRepository.createMiscGroup(db, rootId, parentId, name)
                }
            },
        )
        return
    }
    val stale = text.get(R.string.batch_transfer_location_gone)
    val inUse = text.get(R.string.feature_category_still_contains_children_or_inventory_reassign_them_first_429)
    listStateHolder.SaveableStateProvider(rootId) {
        WarehouseLocationsScreen(
            locations = locations?.filter { !isFilament || showAll || it.hasStock }?.map { (group, fromMigration, hasStock) ->
                val parent = group.firstLevelName.takeUnless { group.parentId == rootId }
                WarehouseLocationRow(
                    id = group.id,
                    name = group.leafName,
                    supporting = parent,
                    fromMigration = fromMigration,
                    parentId = group.parentId.takeIf { isFilament },
                    hasStock = hasStock,
                )
            },
            onDismiss = onDismiss,
            onSave = { id, name, _, complete ->
                mutate(complete) { db ->
                    check(WarehouseTreeRepository.isSelectableLeaf(db, rootId, id)) { stale }
                    WarehouseTreeRepository.renameTypedLocation(db, rootId, id, name)
                }
            },
            onDelete = { id, complete ->
                mutate(complete) { db ->
                    check(WarehouseTreeRepository.isSelectableLeaf(db, rootId, id)) { stale }
                    check(WarehouseTreeRepository.deleteUnusedGroup(db, id)) { inUse }
                }
            },
            onPrintLabel = { id ->
                locations?.firstOrNull { it.group.id == id }?.group?.let { onPrintLabel(it.id, it.path) }
            },
            tabs = tabs,
            groupByParent = isFilament,
            allParents = if (isFilament && showAll) warehouseParents else emptyList(),
            emptyTitle = if (isFilament) R.string.warehouse_management_filament_empty
                else R.string.warehouse_management_parts_empty,
            onAddLocation = { creating = true },
            headerActions = { enabled ->
                if (isFilament) {
                    Box {
                        IconButton(
                            onClick = { menuExpanded = true }, enabled = enabled,
                            modifier = Modifier.testTag("filament_locations_menu"),
                        ) {
                            Icon(painterResource(R.drawable.v2_ellipsis_vertical), stringResource(R.string.inventory_ui_more_actions))
                        }
                        DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.warehouse_locations_show_all)) },
                                trailingIcon = { Checkbox(checked = showAll, onCheckedChange = null) },
                                onClick = { showAll = !showAll; menuExpanded = false },
                            )
                        }
                    }
                }
            },
        )
    }
}

@Composable
private fun AddTypedWarehouseLocationScreen(
    isFilament: Boolean,
    parents: List<Pair<String, String>>,
    onDismiss: () -> Unit,
    onSave: (String, String, (OperationResult) -> Unit) -> Unit,
) {
    var parentName by rememberSaveable { mutableStateOf("") }
    var locationName by rememberSaveable { mutableStateOf("") }
    var choosingParent by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    SettingsRouteScaffold(
        onBack = onDismiss,
        navigationEnabled = !saving,
        title = stringResource(R.string.locations_add),
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()
                .verticalScroll(rememberScrollState()).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SettingsTextField(
                value = parentName, onValueChange = { parentName = it; error = "" },
                label = { Text(stringResource(if (isFilament) R.string.feature_brand_4 else R.string.feature_category_name_123)) },
                enabled = !saving, singleLine = true, modifier = Modifier.testTag("typed_location_parent_name"),
            )
            if (parents.isNotEmpty()) {
                Box {
                    OutlinedButton(onClick = { choosingParent = true }, enabled = !saving) {
                        Text(stringResource(if (isFilament) R.string.feature_select_brand_68 else R.string.warehouse_locations_select_category))
                    }
                    DropdownMenu(expanded = choosingParent, onDismissRequest = { choosingParent = false }) {
                        parents.forEach { (_, name) ->
                            DropdownMenuItem(text = { Text(name) }, onClick = {
                                parentName = name
                                error = ""
                                choosingParent = false
                            })
                        }
                    }
                }
            }
            SettingsTextField(
                value = locationName, onValueChange = { locationName = it; error = "" },
                label = { Text(stringResource(R.string.locations_name_label)) },
                enabled = !saving, singleLine = true, modifier = Modifier.testTag("typed_location_name"),
            )
            if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
            Button(
                enabled = !saving && parentName.isNotBlank() && parentName.length <= 200 &&
                    locationName.isNotBlank() && locationName.length <= 200,
                onClick = {
                    saving = true
                    onSave(parentName.trim(), locationName.trim()) { result ->
                        saving = false
                        if (result.isSuccess) onDismiss() else error = result.message
                    }
                },
            ) { Text(stringResource(R.string.action_save)) }
            TextButton(onClick = onDismiss, enabled = !saving) { Text(stringResource(R.string.action_cancel)) }
        }
    }
}
