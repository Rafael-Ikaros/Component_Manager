package com.componentvault.android.ui.screen

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.componentvault.android.R
import com.componentvault.android.data.BrandSuffixChange
import com.componentvault.android.data.BrandSuffixPreview
import com.componentvault.android.data.BrandSuffixStatus
import com.componentvault.android.data.InventoryBrandSuffixService
import com.componentvault.android.data.WarehouseNamingMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun WarehouseBatchMenu(onDismiss: () -> Unit, onMigration: () -> Unit, onBrandSuffix: () -> Unit) {
    SettingsRouteScaffold(stringResource(R.string.warehouse_batch_title), onDismiss) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(16.dp)) {
            item {
                VaultCard(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                    SettingsSectionCard(
                        title = stringResource(R.string.stock_migration_title),
                        supporting = stringResource(R.string.stock_migration_settings_hint),
                        icon = R.drawable.v2_stock_migration, selected = false, onClick = onMigration, dense = true,
                    )
                    SettingsRowDivider(compact = false)
                    SettingsSectionCard(
                        title = stringResource(R.string.catalog_rename_title),
                        supporting = stringResource(R.string.catalog_rename_hint),
                        icon = R.drawable.v2_pencil, selected = false, onClick = onBrandSuffix, dense = true,
                    )
                }
            }
        }
    }
}

@Composable
internal fun BrandSuffixScreen(
    service: InventoryBrandSuffixService,
    allowPublicLookup: Boolean,
    onDismiss: () -> Unit,
    onChanged: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val text = rememberFeatureText()
    var preview by remember { mutableStateOf<BrandSuffixPreview?>(null) }
    var selection by remember { mutableStateOf(emptySet<String>()) }
    var recent by remember { mutableStateOf(emptyList<BrandSuffixChange>()) }
    var query by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(true) }
    var message by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf(false) }
    var undo by remember { mutableStateOf<BrandSuffixChange?>(null) }
    var mode by remember { mutableStateOf(WarehouseNamingMode.Catalog) }

    suspend fun load(lookup: Boolean) {
        preview = service.preview(lookup, mode = mode, lookupQuery = query)
        recent = service.recent()
        selection = emptySet()
    }

    suspend fun run(operation: suspend () -> Unit) {
        busy = true
        message = null
        try {
            operation()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            message = text.get(R.string.brand_suffix_refresh_required)
        } finally {
            busy = false
        }
    }

    LaunchedEffect(service) { run { load(false) } }
    val filtered = preview?.rows.orEmpty().filter { item ->
        listOf(item.component.sku, item.component.name, item.suggested.orEmpty()).any { it.contains(query.trim(), true) }
    }
    val visibleReady = filtered.filter { it.status == BrandSuffixStatus.Ready }.map { it.component.id }.toSet()

    SettingsRouteScaffold(
        title = stringResource(R.string.catalog_rename_title), navigationEnabled = !busy,
        onBack = onDismiss,
        bottomBar = {
            Button(onClick = { confirm = true }, enabled = !busy && selection.isNotEmpty(),
                modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text(stringResource(R.string.brand_suffix_review, selection.size))
            }
        },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Column {
                    WarehouseNamingMode.entries.forEach { option ->
                        FilterChip(selected = mode == option, enabled = !busy, onClick = {
                            if (mode != option) {
                                mode = option
                                selection = emptySet()
                                preview = null
                                scope.launch { run { load(false) } }
                            }
                        }, label = { Text(stringResource(if (option == WarehouseNamingMode.Catalog)
                            R.string.catalog_rename_title else R.string.brand_suffix_title)) })
                    }
                }
                Text(stringResource(if (mode == WarehouseNamingMode.Catalog)
                    R.string.catalog_rename_instructions else R.string.brand_suffix_instructions))
                OutlinedTextField(query, { query = it }, label = { Text(stringResource(R.string.brand_suffix_search)) },
                    singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { scope.launch { run { load(false) } } }, enabled = !busy) {
                        Text(stringResource(R.string.stock_migration_reload))
                    }
                    if (allowPublicLookup) {
                        TextButton(onClick = {
                            scope.launch { run { load(true) } }
                        }, enabled = !busy) {
                            Text(stringResource(if (mode == WarehouseNamingMode.Catalog)
                                R.string.catalog_rename_lookup else R.string.brand_suffix_lookup))
                        }
                    }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                message?.let { Text(it) }
                if (!busy && filtered.isEmpty()) Text(stringResource(R.string.brand_suffix_empty))
                if (visibleReady.isNotEmpty()) {
                    TextButton(enabled = !busy, onClick = {
                        selection = if (selection.containsAll(visibleReady)) selection - visibleReady else selection + visibleReady
                    }) {
                        Text(stringResource(if (selection.containsAll(visibleReady)) R.string.brand_suffix_clear
                            else R.string.brand_suffix_select))
                    }
                }
            }
            items(filtered, key = { "preview-" + it.component.id }) { row ->
                val id = row.component.id
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (row.status in setOf(BrandSuffixStatus.Ready, BrandSuffixStatus.IndividualReview)) Checkbox(
                        checked = id in selection, enabled = !busy,
                        onCheckedChange = { selection = if (it) selection + id else selection - id },
                    )
                    Column(Modifier.weight(1f)) {
                        Text(row.component.sku, style = MaterialTheme.typography.labelLarge)
                        Text(row.component.name)
                        if (row.suggested != null) {
                            Text("→ " + row.suggested, color = MaterialTheme.colorScheme.primary)
                            Text(stringResource(if (row.fromCatalog) R.string.brand_suffix_catalog else if (mode == WarehouseNamingMode.Catalog)
                                R.string.catalog_rename_stored else R.string.brand_suffix_stored))
                            if (row.status == BrandSuffixStatus.IndividualReview) Text(stringResource(R.string.catalog_rename_individual))
                        } else Text(stringResource(when (row.status) {
                            BrandSuffixStatus.AlreadyPresent -> R.string.brand_suffix_already
                            BrandSuffixStatus.UnknownBrand -> R.string.brand_suffix_unknown
                            BrandSuffixStatus.NoSpecifications -> R.string.catalog_rename_no_specs
                            else -> R.string.brand_suffix_manual
                        }), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                HorizontalDivider()
            }
            if (recent.isNotEmpty()) item { Text(stringResource(R.string.brand_suffix_recent), style = MaterialTheme.typography.titleMedium) }
            items(recent, key = { "audit-" + it.entryId }) { entry ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(entry.sku)
                        Text(entry.before + " → " + entry.after)
                    }
                    TextButton(onClick = { undo = entry }, enabled = !busy) { Text(stringResource(R.string.brand_suffix_undo)) }
                }
            }
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { if (!busy) confirm = false },
        title = { Text(stringResource(R.string.brand_suffix_confirm)) },
        text = { Text(stringResource(R.string.brand_suffix_confirm_message, selection.size)) },
        confirmButton = {
            TextButton(enabled = !busy, onClick = {
                if (busy) return@TextButton
                val snapshot = preview
                val ids = selection
                confirm = false
                if (snapshot != null) {
                    busy = true
                    scope.launch {
                        run {
                            val result = service.apply(snapshot, ids)
                            if (result.changed > 0) onChanged()
                            load(false)
                            message = text.get(R.string.brand_suffix_result, result.changed, result.conflicts)
                        }
                    }
                }
            }) { Text(stringResource(R.string.brand_suffix_confirm)) }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = { confirm = false }) { Text(stringResource(R.string.action_cancel)) } },
    )
    undo?.let { entry ->
        AlertDialog(
            onDismissRequest = { if (!busy) undo = null },
            title = { Text(stringResource(R.string.brand_suffix_undo)) },
            text = { Text(entry.after + " → " + entry.before) },
            confirmButton = { TextButton(enabled = !busy, onClick = {
                if (busy) return@TextButton
                undo = null
                busy = true
                scope.launch {
                    run {
                        val restored = service.undo(entry)
                        if (restored) onChanged()
                        load(false)
                        message = text.get(if (restored) R.string.brand_suffix_undone else R.string.brand_suffix_refresh_required)
                    }
                }
            }) { Text(stringResource(R.string.brand_suffix_undo)) } },
            dismissButton = { TextButton(enabled = !busy, onClick = { undo = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}
