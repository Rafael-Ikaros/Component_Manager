package com.componentvault.android.ui.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.componentvault.android.R
import com.componentvault.android.model.StorageLocationRecord

@Composable
internal fun DefaultImportLocationSetting(
    locations: List<StorageLocationRecord>,
    value: String,
    suggestedLocation: String,
    onValueChange: (String) -> Unit,
) {
    val activeLocations = remember(locations) { locations.filterNot(StorageLocationRecord::deleted) }
    val nameCounts = remember(activeLocations) { activeLocations.groupingBy { it.name }.eachCount() }
    fun resolve(code: String) = activeLocations.firstOrNull { it.id == code }
        ?: activeLocations.singleOrNull { it.name == code }
    fun display(code: String): String = resolve(code)?.let {
        when {
            it.name.isBlank() -> it.id
            nameCounts.getValue(it.name) > 1 -> "${it.name} (${it.id})"
            else -> it.name
        }
    } ?: code

    var picking by rememberSaveable { mutableStateOf(false) }
    var manual by rememberSaveable { mutableStateOf(value.isNotBlank() && resolve(value) == null) }
    val selectedId = resolve(value)?.id.takeUnless { manual || value.isBlank() }
    val noDefault = stringResource(R.string.v2_settings_no_default_location)
    val manualLabel = stringResource(R.string.v2_settings_manual_location)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.v2_settings_default_location), style = MaterialTheme.typography.bodySmall)
        FilledTonalButton(
            onClick = { picking = true },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("import-default-location"),
            shape = RoundedCornerShape(13.dp),
        ) {
            Text(if (manual) manualLabel else display(value).ifBlank { noDefault }, Modifier.weight(1f))
            Icon(painterResource(R.drawable.v2_chevron_right), contentDescription = null, Modifier.size(16.dp))
        }
        if (manual) {
            SettingsTextField(
                value = value,
                onValueChange = onValueChange,
                label = { Text(stringResource(R.string.locations_code_label)) },
                modifier = Modifier.testTag("import-manual-location"),
                singleLine = true,
            )
        }
        Text(
            stringResource(R.string.v2_import_next_location, display(suggestedLocation).ifBlank { noDefault }),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    if (picking) {
        val close = { picking = false }
        Dialog(
            onDismissRequest = close,
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            SettingsRouteScaffold(title = stringResource(R.string.v2_settings_default_location), onBack = close) { padding ->
                var search by rememberSaveable { mutableStateOf("") }
                val matches = remember(activeLocations, search) {
                    val query = search.trim()
                    activeLocations.filter {
                        it.name.contains(query, ignoreCase = true) || it.id.contains(query, ignoreCase = true)
                    }
                }
                Column(
                    Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)
                        .imePadding().padding(horizontal = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = {
                            manual = false
                            onValueChange("")
                            close()
                        }, modifier = Modifier.weight(1f)) { Text(noDefault) }
                        TextButton(onClick = {
                            manual = true
                            close()
                        }, modifier = Modifier.weight(1f)) { Text(manualLabel) }
                    }
                    SettingsTextField(
                        value = search,
                        onValueChange = { search = it },
                        label = { Text(stringResource(R.string.v2_locations_search)) },
                        modifier = Modifier.testTag("import-location-search"),
                        singleLine = true,
                    )
                    LazyColumn(
                        modifier = Modifier.weight(1f).selectableGroup(),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (matches.isEmpty()) {
                            item {
                                Text(stringResource(if (activeLocations.isEmpty()) {
                                    R.string.locations_empty_title
                                } else R.string.v2_locations_no_matches))
                            }
                        }
                        items(matches, key = StorageLocationRecord::id) { location ->
                            AppearanceChoice(
                                label = location.name.ifBlank { location.id },
                                selected = selectedId == location.id,
                                tag = "import-location-${location.id}",
                                supporting = location.id.takeIf { nameCounts.getValue(location.name) > 1 },
                                leading = {
                                    Icon(painterResource(R.drawable.v2_map_pin), contentDescription = null,
                                        modifier = Modifier.size(20.dp))
                                },
                                onClick = {
                                    manual = false
                                    onValueChange(location.id)
                                    close()
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}
