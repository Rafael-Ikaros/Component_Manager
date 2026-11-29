package com.componentvault.android.ui.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.componentvault.android.data.InventoryDatabaseHelper
import com.componentvault.android.model.StorageLocationRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Selects a second-level component package node while retaining its stable ID. */
@Composable
internal fun ImportLocationPicker(
    value: String,
    onValueChange: (String) -> Unit,
    storageLocations: List<StorageLocationRecord>,
) {
    val context = LocalContext.current
    val helper = remember(context) { InventoryDatabaseHelper(context.applicationContext) }
    var packageIds by remember { mutableStateOf(emptySet<String>()) }
    var menuExpanded by remember { mutableStateOf(false) }
    DisposableEffect(helper) { onDispose { helper.close() } }

    LaunchedEffect(helper, storageLocations) {
        packageIds = withContext(Dispatchers.IO) {
            val ids = linkedSetOf<String>()
            helper.readableDatabase.rawQuery(
                "SELECT package.id FROM inventory_groups package " +
                    "JOIN inventory_groups kind ON kind.id=package.parent_id " +
                    "WHERE package.inventory_type='component' AND package.deleted=0 " +
                    "AND kind.deleted=0 AND kind.parent_id='lcsc-component-library' " +
                    "ORDER BY kind.sort_order,kind.name,package.name",
                null,
            ).use { cursor -> while (cursor.moveToNext()) ids += cursor.getString(0) }
            ids
        }
    }

    val choices = storageLocations.filter { !it.deleted && it.id in packageIds }
    val selectedName = choices.firstOrNull { it.id == value }?.name.orEmpty()
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("封装", style = androidx.compose.material3.MaterialTheme.typography.labelMedium)
        androidx.compose.foundation.layout.Box {
            OutlinedButton(
                onClick = { menuExpanded = true },
                modifier = Modifier.fillMaxWidth().testTag("component_package_picker"),
            ) {
                Text(selectedName, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            }
            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
                modifier = Modifier.heightIn(max = 280.dp).widthIn(max = 320.dp),
            ) {
                choices.forEach { location ->
                    DropdownMenuItem(
                        text = { Text(location.name, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) },
                        onClick = { onValueChange(location.id); menuExpanded = false },
                        modifier = Modifier.testTag("component_package_option_${location.id}"),
                    )
                }
            }
        }
    }
}
