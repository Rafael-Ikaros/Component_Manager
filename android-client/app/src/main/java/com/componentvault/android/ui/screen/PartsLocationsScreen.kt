package com.componentvault.android.ui.screen

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.componentvault.android.R
import com.componentvault.android.data.InventoryDatabaseHelper
import com.componentvault.android.data.WarehouseTreeRepository
import com.componentvault.android.model.OperationResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun PartsLocationsScreen(
    onDismiss: () -> Unit,
    tabs: @Composable (Boolean) -> Unit,
    onPrintLabel: (String, String) -> Unit,
    onInventoryChanged: () -> Unit = {},
) {
    val context = LocalContext.current.applicationContext
    val text = rememberFeatureText()
    val scope = rememberCoroutineScope()
    var locations by remember { mutableStateOf<List<WarehouseTreeRepository.PartsLocation>?>(null) }

    LaunchedEffect(context) {
        locations = withContext(Dispatchers.IO) {
            val helper = InventoryDatabaseHelper(context)
            try {
                WarehouseTreeRepository.partsLocations(helper.readableDatabase)
            } finally {
                helper.close()
            }
        }
    }

    fun mutate(id: String, name: String?, complete: (OperationResult) -> Unit) {
        val stale = text.get(R.string.batch_transfer_location_gone)
        val inUse = text.get(R.string.feature_category_still_contains_children_or_inventory_reassign_them_first_429)
        val failure = text.get(R.string.feature_warehouse_tree_operation_failed_414)
        val success = text.get(R.string.feature_warehouse_tree_updated_413)
        scope.launch {
            try {
                locations = withContext(Dispatchers.IO) {
                    val helper = InventoryDatabaseHelper(context)
                    try {
                        val db = helper.writableDatabase
                        db.beginTransaction()
                        try {
                            check(WarehouseTreeRepository.isSelectableLeaf(db, WarehouseTreeRepository.PARTS_ROOT_ID, id)) { stale }
                            if (name != null) {
                                WarehouseTreeRepository.renamePartsLocation(db, id, name)
                            } else {
                                check(WarehouseTreeRepository.deleteUnusedGroup(db, id)) { inUse }
                            }
                            WarehouseTreeRepository.partsLocations(db).also { db.setTransactionSuccessful() }
                        } finally {
                            db.endTransaction()
                        }
                    } finally {
                        helper.close()
                    }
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

    WarehouseLocationsScreen(
        locations = locations?.map { (group, fromMigration) ->
            val parent = group.firstLevelName.takeUnless { group.parentId == WarehouseTreeRepository.PARTS_ROOT_ID }
            WarehouseLocationRow(group.id, group.leafName, parent, fromMigration)
        },
        onDismiss = onDismiss,
        onSave = { id, name, _, complete -> mutate(id, name, complete) },
        onDelete = { id, complete -> mutate(id, null, complete) },
        onPrintLabel = { id ->
            locations?.firstOrNull { it.group.id == id }?.group?.let { onPrintLabel(it.id, it.path) }
        },
        tabs = tabs,
    )
}
