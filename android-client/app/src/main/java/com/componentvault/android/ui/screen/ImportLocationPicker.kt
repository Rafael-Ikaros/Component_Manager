package com.componentvault.android.ui.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.res.painterResource
import androidx.compose.material3.TextButton
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.componentvault.android.R
import com.componentvault.android.data.InventoryRepository
import com.componentvault.android.data.LocationQrCodec
import com.componentvault.android.model.StorageLocationSaveIntent
import kotlinx.coroutines.launch
import java.util.UUID

/** Shows names while retaining the storage location ID in the draft. */
@Composable
internal fun GeneralImportLocationPicker(
    value: String?,
    onValueChange: (String?) -> Unit,
    storageLocations: List<StorageLocationRecord>,
    onLocationsChanged: (List<StorageLocationRecord>) -> Unit = {},
) {
    val context = LocalContext.current
    val repository = remember(context) { InventoryRepository(context) }
    val scope = rememberCoroutineScope()
    var locations by remember(storageLocations) { mutableStateOf(storageLocations.filter(StorageLocationRecord::isSelectablePhysical)) }
    LaunchedEffect(storageLocations) { locations = repository.loadStorageLocations().filter(StorageLocationRecord::isSelectablePhysical) }
    var creating by remember { mutableStateOf(false) }
    var scanning by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (value == "") {
            Text(stringResource(R.string.manual_storage_auto_action))
            TextButton(onClick = { onValueChange(null) }) {
                Text(stringResource(R.string.manual_storage_physical_action))
            }
        } else {
            ImportLocationMenu(value.orEmpty(), locations, onValueChange = onValueChange)
            TextButton(onClick = { scanning = true; error = null }) {
                Text(stringResource(R.string.manual_storage_scan_title))
            }
            if (!creating) error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = {
                    name = ""
                    error = null
                    creating = true
                }, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.importer_create_location))
                }
                TextButton(onClick = { onValueChange("") }, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.manual_storage_auto_action))
                }
            }
        }
    }

    if (scanning) Dialog(
        onDismissRequest = { scanning = false },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(Modifier.fillMaxSize()) {
            JlcQrScannerSurface(
                onDismiss = { scanning = false },
                onScanResult = { raw ->
                    scanning = false
                    val id = LocationQrCodec.decode(raw)
                    if (id != null && locations.any { it.id == id }) onValueChange(id)
                    else error = context.getString(R.string.manual_storage_physical_required)
                },
                title = stringResource(R.string.manual_storage_scan_title),
                scannerMode = JlcQrScannerMode.InventoryLookup,
            )
        }
    }

    if (creating) AlertDialog(
        containerColor = MaterialTheme.colorScheme.surface,
        onDismissRequest = { if (!busy) creating = false },
        title = { Text(stringResource(R.string.importer_create_location)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SettingsTextField(
                    value = name,
                    onValueChange = { name = it; error = null },
                    label = { Text(stringResource(R.string.importer_location_name)) },
                    singleLine = true,
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button(enabled = !busy && name.isNotBlank(), onClick = {
                val normalizedName = name.trim()
                if (locations.any { it.name.equals(normalizedName, ignoreCase = true) }) {
                    error = context.getString(R.string.importer_location_duplicate)
                    return@Button
                }
                val id = "LOC-" + UUID.randomUUID().toString().replace("-", "").take(16).uppercase()
                busy = true
                scope.launch {
                    val result = repository.saveStorageLocation(id, normalizedName, StorageLocationSaveIntent.Create)
                    busy = false
                    if (result.isSuccess) {
                        val refreshed = repository.loadStorageLocations()
                        locations = refreshed.filter(StorageLocationRecord::isSelectablePhysical)
                        onLocationsChanged(refreshed)
                        onValueChange(id)
                        creating = false
                    } else error = result.message
                }
            }) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = { creating = false }) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

@Composable
internal fun ImportLocationMenu(
    value: String,
    locations: List<StorageLocationRecord>,
    enabled: Boolean = true,
    onValueChange: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Box {
        FilledTonalButton(
            onClick = { expanded = true },
            enabled = enabled,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            shape = RoundedCornerShape(13.dp),
            colors = androidx.compose.material3.ButtonDefaults.filledTonalButtonColors(
                containerColor = colors.surface, contentColor = colors.onSurface,
            ),
        ) {
            val name = locations.firstOrNull { it.id == value }?.name
            Text(name ?: stringResource(R.string.importer_select_location), Modifier.weight(1f))
            Icon(painterResource(R.drawable.v2_chevron_down), contentDescription = null,
                modifier = Modifier.padding(start = 8.dp).size(16.dp))
        }
        DropdownMenu(
            expanded = expanded && enabled,
            onDismissRequest = { expanded = false },
            modifier = Modifier.heightIn(max = 280.dp).widthIn(max = 320.dp),
        ) {
            locations.forEach { location ->
                DropdownMenuItem(
                    text = { Text(location.name, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) },
                    onClick = { onValueChange(location.id); expanded = false },
                )
            }
        }
    }
}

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
