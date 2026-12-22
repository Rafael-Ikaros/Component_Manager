package com.componentvault.android.ui.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.componentvault.android.R
import com.componentvault.android.data.StockMigrationPreview
import com.componentvault.android.data.StockMigrationService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun StockMigrationUpgradeDialog(
    onOpen: () -> Unit,
    onSkip: () -> Unit,
    onDismissPermanently: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onSkip,
        title = { Text(stringResource(R.string.stock_migration_title)) },
        text = { Text(stringResource(R.string.stock_migration_upgrade_hint)) },
        confirmButton = { TextButton(onClick = onOpen) { Text(stringResource(R.string.stock_migration_open)) } },
        dismissButton = {
            Column(horizontalAlignment = Alignment.End) {
                TextButton(onClick = onSkip) { Text(stringResource(R.string.stock_migration_skip)) }
                TextButton(onClick = onDismissPermanently) { Text(stringResource(R.string.stock_migration_no_prompt)) }
            }
        },
    )
}

@Composable
internal fun StockMigrationScreen(service: StockMigrationService, onDismiss: () -> Unit, onMigrated: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    val text = rememberFeatureText()
    var preview by remember { mutableStateOf<StockMigrationPreview?>(null) }
    var refreshing by remember { mutableIntStateOf(0) }
    var selectedIds by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var destinationId by rememberSaveable { mutableStateOf<String?>(null) }
    var destinationMenu by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val selected = preview?.shelves.orEmpty().filter { it.id in selectedIds }
    val destination = preview?.destinations.orEmpty().firstOrNull { it.id == destinationId }
    val quantity = selected.sumOf { it.quantity }
    val perShelfDestination = stringResource(R.string.stock_migration_destination_by_shelf)
    val destinationLabel = destination?.path ?: perShelfDestination

    LaunchedEffect(service, refreshing) {
        preview = null
        error = null
        try {
            preview = service.preview().also { fresh ->
                selectedIds = selectedIds.filter { id -> fresh.shelves.any { it.id == id } }
                if (fresh.destinations.none { it.id == destinationId }) destinationId = null
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            error = failure.message ?: text.get(R.string.stock_migration_failed)
        }
    }

    SettingsRouteScaffold(
        title = stringResource(R.string.stock_migration_title),
        onBack = onDismiss,
        navigationEnabled = !busy,
        bottomBar = {
            Button(
                onClick = { confirm = true },
                enabled = selected.isNotEmpty() && !busy && error == null,
                modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 18.dp, vertical = 8.dp),
            ) { Text(stringResource(R.string.stock_migration_review, quantity)) }
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item { Text(stringResource(R.string.stock_migration_instructions)) }
            error?.let { failure ->
                item {
                    Text(failure, color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = { refreshing++ }) { Text(stringResource(R.string.stock_migration_reload)) }
                }
            }
            val snapshot = preview
            if (snapshot == null) {
                if (error == null) item { Text(stringResource(R.string.stock_migration_loading)) }
            } else if (snapshot.shelves.isEmpty()) {
                item { Text(stringResource(R.string.stock_migration_empty)) }
            } else {
                item {
                    Text(stringResource(R.string.stock_migration_destination), style = MaterialTheme.typography.labelLarge)
                    Box {
                        OutlinedButton(onClick = { destinationMenu = true }, enabled = !busy) { Text(destinationLabel) }
                        DropdownMenu(expanded = destinationMenu, onDismissRequest = { destinationMenu = false }) {
                            DropdownMenuItem(
                                text = { Text(perShelfDestination) },
                                onClick = { destinationId = null; destinationMenu = false },
                            )
                            snapshot.destinations.forEach { option ->
                                DropdownMenuItem(
                                    text = { Text(option.path) },
                                    onClick = { destinationId = option.id; destinationMenu = false },
                                )
                            }
                        }
                    }
                }
                items(snapshot.shelves, key = { it.id }) { shelf ->
                    val checked = shelf.id in selectedIds
                    VaultCard {
                        Row(
                            Modifier.fillMaxWidth().toggleable(
                                value = checked, enabled = !busy, role = Role.Checkbox,
                                onValueChange = { select ->
                                    selectedIds = if (select) selectedIds + shelf.id else selectedIds - shelf.id
                                },
                            ).padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = checked, onCheckedChange = null, enabled = !busy)
                            Column(Modifier.padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(shelf.name, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    stringResource(R.string.stock_migration_shelf_summary, shelf.id, shelf.lines.size, shelf.quantity),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    }
                }
                if (selected.isNotEmpty()) {
                    item { Text(stringResource(R.string.stock_migration_preview), style = MaterialTheme.typography.titleMedium) }
                    selected.forEach { shelf ->
                        item { Text(shelf.name, style = MaterialTheme.typography.labelLarge) }
                        items(shelf.lines, key = { line -> shelf.id to line.componentId }) { line ->
                            Text(stringResource(R.string.stock_migration_line, line.name, line.sku, line.quantity))
                        }
                    }
                }
            }
        }
    }

    if (confirm) AlertDialog(
        onDismissRequest = { if (!busy) confirm = false },
        title = { Text(stringResource(R.string.stock_migration_confirm_title)) },
        text = { Text(stringResource(R.string.stock_migration_confirm_message, selected.size, quantity, destinationLabel)) },
        confirmButton = {
            Button(enabled = !busy, onClick = {
                if (busy) return@Button
                busy = true
                scope.launch {
                    try {
                        val moved = service.migrate(
                            selected, destination,
                            text.get(R.string.stock_migration_title),
                        )
                        onMigrated(text.get(R.string.stock_migration_finished, moved))
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        error = failure.message ?: text.get(R.string.stock_migration_failed)
                    } finally {
                        busy = false
                        confirm = false
                    }
                }
            }) { Text(stringResource(R.string.stock_migration_confirm)) }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = { confirm = false }) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}
