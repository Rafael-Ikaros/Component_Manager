package com.componentvault.android.ui.screen

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.componentvault.android.R
import com.componentvault.android.data.BatchJlcCommitPlanner
import com.componentvault.android.data.BatchCodeImportParser
import com.componentvault.android.data.CodeImportResolution
import com.componentvault.android.data.CodeImportOverlap
import com.componentvault.android.data.BatchJlcDraft
import com.componentvault.android.data.BatchJlcDraftCodec
import com.componentvault.android.data.BatchJlcDraftStore
import com.componentvault.android.data.BatchJlcRow
import com.componentvault.android.data.BatchJlcStatus
import com.componentvault.android.data.InventoryRepository
import com.componentvault.android.data.WarehouseTreeRepository
import com.componentvault.android.data.LcscPublicCatalog
import com.componentvault.android.data.LcscOrderWorkbookParser
import com.componentvault.android.data.InventoryCost
import com.componentvault.android.data.OrderAmountBasis
import com.componentvault.android.data.ComponentImportParser
import com.componentvault.android.data.toBatchDescription
import com.componentvault.android.model.AppPreferences
import com.componentvault.android.model.ComponentImportCandidate
import com.componentvault.android.model.ComponentImportSourceType
import com.componentvault.android.model.ComponentOfficialLookupOutcome
import com.componentvault.android.model.ComponentImportResolution
import com.componentvault.android.model.ImportComponentName
import com.componentvault.android.model.StorageLocationRecord
import com.componentvault.android.model.SyncConfiguration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong

private enum class BatchPage { Capture, Review, Pending }
private enum class ProcessScope { Captured, Pending }
private data class BatchNotice(val message: String, val canOpenPending: Boolean = false)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun BatchJlcInboundScreen(
    appPreferences: AppPreferences,
    syncConfiguration: SyncConfiguration,
    onDismiss: () -> Unit,
    onCommitted: () -> Unit,
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val repository = remember(context) { InventoryRepository(context) }
    val store = remember(context) { BatchJlcDraftStore(context) }
    val scannerSettingsStore = remember(context) { BatchScannerSettingsStore(context) }
    val scope = rememberCoroutineScope()
    val saveMutex = remember { Mutex() }
    val saveRevision = remember { AtomicLong() }
    var draft by remember { mutableStateOf(BatchJlcDraft()) }
    var loaded by remember { mutableStateOf(false) }
    var loadFailed by remember { mutableStateOf(false) }
    var locations by remember { mutableStateOf<List<StorageLocationRecord>>(emptyList()) }
    var page by rememberSaveable { mutableStateOf(BatchPage.Capture) }
    var scanner by rememberSaveable { mutableStateOf(false) }
    var scannerSettings by remember { mutableStateOf(scannerSettingsStore.load()) }
    var showScannerSettings by rememberSaveable { mutableStateOf(false) }
    var message by rememberSaveable { mutableStateOf("") }
    var notice by remember { mutableStateOf<BatchNotice?>(null) }
    var processing by remember { mutableStateOf(false) }
    var committing by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var saveFailed by remember { mutableStateOf(false) }
    var pendingSave by remember { mutableStateOf<Job?>(null) }
    var processJob by remember { mutableStateOf<Job?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    var generation by remember { mutableStateOf(0) }
    var importLocation by rememberSaveable(appPreferences.suggestedImportLocation) {
        mutableStateOf(appPreferences.suggestedImportLocation.takeIf(String::isNotBlank))
    }
    var processedCount by remember { mutableStateOf(0) }
    var processTotal by remember { mutableStateOf(0) }
    var summaryExpanded by rememberSaveable { mutableStateOf(false) }
    var showCodeImport by rememberSaveable { mutableStateOf(false) }
    var codeImportError by remember { mutableStateOf<String?>(null) }
    var pendingCodeRows by remember { mutableStateOf<List<BatchJlcRow>?>(null) }
    var codeOverlaps by remember { mutableStateOf<List<CodeImportOverlap>>(emptyList()) }
    fun save(value: BatchJlcDraft) {
        draft = value
        val revision = saveRevision.incrementAndGet()
        saving = true
        saveFailed = false
        pendingSave = scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    saveMutex.withLock {
                        if (revision == saveRevision.get()) store.save(value)
                    }
                }
            } catch (_: Exception) {
                if (revision == saveRevision.get()) {
                    saveFailed = true
                    scanner = false
                    notice = BatchNotice(context.getString(R.string.batch_save_failed))
                }
            } finally {
                if (revision == saveRevision.get()) saving = false
            }
        }
    }
    fun update(row: BatchJlcRow) = save(draft.copy(rows = draft.rows.map { if (it.id == row.id) row else it }))
    val orderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            processing = true
            try {
                val imported = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use(LcscOrderWorkbookParser::parse)
                        ?: error(context.getString(R.string.lcsc_order_import_failed))
                }
                val receipts = repository.loadBatchJlcReceipts(draft.sessionId)
                val known = draft.rows.mapTo(mutableSetOf()) { it.id }
                val existing = repository.loadComponents().filterNot { it.deleted }.associateBy { it.sku.uppercase() }
                val resolvedOrders = mutableMapOf<String, ComponentImportResolution>()
                var skipped = 0
                val added = mutableListOf<BatchJlcRow>()
                imported.rows.forEach { importedRow ->
                    var row = importedRow
                    if (row.id in receipts || !known.add(row.id)) {
                        skipped++
                    } else {
                        val local = existing[row.sku.uppercase()]
                        if (local != null) {
                            row = row.copy(name = local.name, category = local.category, packageName = local.packageName)
                        } else if (ImportComponentName.kind(row.category) != null) {
                            val orderRow = row
                            val resolution = resolvedOrders.getOrPut(row.sku.trim().uppercase()) {
                                val notes = orderRow.description.lines().filter(String::isNotBlank)
                                repository.enrichImportCandidate(
                                    ComponentImportCandidate(
                                        sourceType = ComponentImportSourceType.JlcText,
                                        rawPayload = orderRow.raw, sourceLabel = "lcsc_order", sku = orderRow.sku,
                                        name = orderRow.name, category = orderRow.category, packageName = orderRow.packageName,
                                        model = notes.firstOrNull { it.startsWith("型号：") }?.substringAfter("："),
                                        brand = notes.firstOrNull { it.startsWith("品牌：") }?.substringAfter("："),
                                        notes = notes,
                                    ),
                                    appPreferences, syncConfiguration,
                                )
                            }
                            row = row.copy(
                                name = resolution.candidate.name.ifBlank { row.name },
                                description = (row.description.lines() + resolution.candidate.notes)
                                    .filter(String::isNotBlank).distinct().joinToString("\n"),
                            )
                        }
                        val quantityReady = row.quantityText.toIntOrNull()?.let { it > 0 } == true
                        val detailsReady = row.name.isNotBlank() && row.category.isNotBlank() && row.packageName.isNotBlank()
                        val location = if (detailsReady) {
                            repository.ensureComponentPackageLocation(row.category, row.packageName)
                        } else null
                        val complete = quantityReady && detailsReady && location != null
                        added += row.copy(
                            location = location.orEmpty(),
                            status = if (complete) BatchJlcStatus.Ready else BatchJlcStatus.Pending,
                            error = when {
                                !quantityReady -> context.getString(R.string.batch_positive_quantity)
                                !detailsReady -> context.getString(R.string.batch_complete_required)
                                location == null -> WarehouseTreeRepository.missingComponentLocationReason(row.category, row.packageName)
                                else -> ""
                            },
                        )
                    }
                }
                locations = repository.loadStorageLocations()
                require(draft.rows.size + added.size <= BatchJlcDraftCodec.MaxRows) {
                    "批量草稿最多 500 条，请先处理现有记录。"
                }
                if (added.isNotEmpty()) {
                    save(draft.copy(rows = draft.rows + added))
                    page = if (added.any { it.status == BatchJlcStatus.Ready }) BatchPage.Review else BatchPage.Pending
                }
                message = context.getString(
                    R.string.lcsc_order_import_result,
                    added.size, skipped, imported.mergedLines, imported.skippedFees,
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                message = error.message ?: context.getString(R.string.lcsc_order_import_failed)
            } finally {
                processing = false
            }
        }
    }

    LaunchedEffect(Unit) {
        try {
            val storedDraft = withContext(Dispatchers.IO) { store.loadOrThrow() }
            locations = repository.loadStorageLocations()
            if (!importLocation.isNullOrEmpty() && locations.none { it.id == importLocation && it.isSelectablePhysical }) {
                importLocation = null
            }
            val receipts = repository.loadBatchJlcReceipts(storedDraft.sessionId)
            val normalizedRows = storedDraft.rows.map { row ->
                val committed = row.id in receipts || row.status == BatchJlcStatus.Committed
                row.copy(
                    status = when {
                        committed -> BatchJlcStatus.Committed
                        row.status == BatchJlcStatus.Ready -> BatchJlcStatus.Pending
                        else -> row.status
                    },
                    // Old drafts stored arbitrary/default shelf IDs. Location is now
                    // derived only from the current category/package leaf.
                    location = "",
                    error = if (committed) "" else row.error,
                )
            }
            draft = storedDraft.copy(rows = normalizedRows)
            page = when {
                normalizedRows.any { it.status == BatchJlcStatus.Ready } -> BatchPage.Review
                normalizedRows.any { it.status == BatchJlcStatus.Pending } -> BatchPage.Pending
                else -> BatchPage.Capture
            }
            if (draft != storedDraft) {
                withContext(Dispatchers.IO) { store.save(draft) }
            }
            loaded = true
        } catch (_: Exception) {
            loadFailed = true
            message = context.getString(R.string.batch_load_failed)
        }
    }

    suspend fun processRows(processScope: ProcessScope, expectedGeneration: Int, rowIds: Set<String>? = null) {
        processing = true
        try {
            val existing = repository.loadComponents().filterNot { it.deleted }.associateBy { it.sku.uppercase() }
            val resolutionCache = mutableMapOf<String, ComponentImportResolution>()
            val lookupNotices = mutableMapOf<String, String>()
            val targetStatus = if (processScope == ProcessScope.Captured) BatchJlcStatus.Captured else BatchJlcStatus.Pending
            val target = draft.rows.filter { it.status == targetStatus && (rowIds == null || it.id in rowIds) }
            processTotal = target.size
            processedCount = 0
            for (original in target) {
                if (expectedGeneration != generation) return
                val manualSku = LcscPublicCatalog.normalizeSku(original.sku)
                val parsed = if (manualSku != null) {
                    ComponentImportCandidate(
                        sourceType = ComponentImportSourceType.JlcText,
                        rawPayload = "",
                        sourceLabel = "manual_batch",
                        sku = manualSku,
                    )
                } else try {
                    ComponentImportParser.parseScannedQr(original.raw)
                } catch (error: Exception) {
                    update(original.copy(status = BatchJlcStatus.Pending, error = error.message ?: context.getString(R.string.batch_parse_failed)))
                    processedCount++
                    continue
                }
                val sku = (manualSku ?: parsed.sku).uppercase()
                val quantity = original.quantityText.takeIf { it.toIntOrNull()?.let { value -> value > 0 } == true }
                    ?: parsed.suggestedQuantity?.takeIf { it > 0 }?.toString().orEmpty()
                val local = existing[sku]
                if (local != null) {
                    val location = repository.ensureComponentPackageLocation(local.category, local.packageName)
                    val quantityReady = quantity.toIntOrNull()?.let { it > 0 } == true
                    update(original.copy(
                        status = if (quantityReady && location != null) BatchJlcStatus.Ready else BatchJlcStatus.Pending,
                        sku = sku, name = local.name, category = local.category, packageName = local.packageName,
                        quantityText = quantity, location = location.orEmpty(),
                        error = when {
                            !quantityReady -> context.getString(R.string.batch_positive_quantity)
                            location == null -> WarehouseTreeRepository.missingComponentLocationReason(local.category, local.packageName)
                            else -> ""
                        },
                    ))
                    processedCount++
                    continue
                }
                val fromOrder = original.id.startsWith("order-")
                val hasProductDetails = original.name.isNotBlank() &&
                    original.category.isNotBlank() && original.packageName.isNotBlank()
                if (fromOrder && hasProductDetails) {
                    val location = repository.ensureComponentPackageLocation(original.category, original.packageName)
                    val quantityReady = quantity.toIntOrNull()?.let { it > 0 } == true
                    val complete = quantityReady && location != null
                    update(original.copy(
                        status = if (complete) BatchJlcStatus.Ready else BatchJlcStatus.Pending,
                        sku = sku, quantityText = quantity, location = location.orEmpty(),
                        error = when {
                            !quantityReady -> context.getString(R.string.batch_positive_quantity)
                            location == null -> WarehouseTreeRepository.missingComponentLocationReason(original.category, original.packageName)
                            else -> ""
                        },
                    ))
                    processedCount++
                    continue
                }
                val request = parsed.copy(sku = sku)
                val resolution = resolutionCache.getOrPut(sku) {
                    val result = repository.enrichImportCandidate(request, appPreferences, syncConfiguration)
                    result.officialLookupResult?.message?.takeIf(String::isNotBlank)?.let { lookupNotices[sku] = it }
                    result
                }
                val metadata = resolution.officialLookupResult
                    ?.takeIf { it.outcome == ComponentOfficialLookupOutcome.Success }?.metadata
                if (expectedGeneration != generation) return
                val candidate = resolution.candidate
                val name = original.name.ifBlank { candidate.name }
                val category = original.category.ifBlank { candidate.category }
                val packageName = original.packageName.ifBlank { candidate.packageName }
                val location = if (category.isNotBlank() && packageName.isNotBlank()) {
                    repository.ensureComponentPackageLocation(category, packageName)
                } else null
                val quantityReady = quantity.toIntOrNull()?.let { it > 0 } == true
                val detailsReady = name.isNotBlank() && category.isNotBlank() && packageName.isNotBlank()
                val complete = quantityReady && location != null && detailsReady
                val ready = complete && metadata != null
                update(original.copy(
                    status = if (ready) BatchJlcStatus.Ready else BatchJlcStatus.Pending,
                    sku = sku, name = name, category = category, packageName = packageName,
                    description = if (fromOrder) original.description else metadata?.toBatchDescription().orEmpty(),
                    quantityText = quantity,
                    location = location.orEmpty(),
                    error = when {
                        !quantityReady -> context.getString(R.string.batch_positive_quantity)
                        !detailsReady -> context.getString(R.string.batch_complete_required)
                        location == null -> WarehouseTreeRepository.missingComponentLocationReason(category, packageName)
                        metadata == null -> context.getString(R.string.batch_catalog_review)
                        else -> ""
                    },
                ))
                processedCount++
            }
            page = when {
                draft.rows.any { it.status == BatchJlcStatus.Ready } -> BatchPage.Review
                rowIds != null && draft.rows.none { it.status == BatchJlcStatus.Pending } -> BatchPage.Capture
                else -> BatchPage.Pending
            }
            locations = repository.loadStorageLocations()
            val pendingCount = draft.rows.count { it.status == BatchJlcStatus.Pending }
            lookupNotices.values.distinct().takeIf { it.isNotEmpty() }?.let { notices ->
                message = notices.joinToString("\n")
            }
            if (pendingCount > 0) {
                notice = BatchNotice(context.getString(R.string.batch_pending_dialog, pendingCount), canOpenPending = true)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            message = context.getString(R.string.batch_process_failed)
        } finally {
            processing = false
        }
    }

    fun importCodes(resolution: CodeImportResolution? = null,
                    read: suspend (Set<String>, String) -> List<BatchJlcRow>) {
        if (!loaded || processing || committing || saving || loadFailed) return
        processing = true
        codeImportError = null
        processJob = scope.launch {
            try {
                val rows = withContext(Dispatchers.IO) { read(emptySet(), "") }
                val receipts = repository.loadBatchJlcReceipts(draft.sessionId)
                val overlaps = BatchCodeImportParser.overlaps(draft, rows, receipts)
                if (overlaps.isNotEmpty() && resolution == null) {
                    pendingCodeRows = rows
                    codeOverlaps = overlaps
                    return@launch
                }
                val replacedIds = if (resolution == CodeImportResolution.Replace) {
                    overlaps.flatMapTo(linkedSetOf()) { overlap -> overlap.existing.map { it.id } }
                } else emptySet()
                val (next, skipped) = BatchCodeImportParser.append(draft, rows, receipts, resolution)
                val accepted = rows.size - skipped
                val previousIds = draft.rows.mapTo(hashSetOf()) { it.id }
                val newIds = next.rows.mapNotNullTo(hashSetOf()) { row -> row.id.takeUnless(previousIds::contains) }
                if (next != draft) {
                    save(next)
                    pendingSave?.join()
                    if (saveFailed) return@launch
                }
                pendingCodeRows = null
                codeOverlaps = emptyList()
                showCodeImport = false
                message = context.getString(R.string.batch_codes_result, accepted, skipped)
                if (accepted > 0) {
                    // Replace keeps the existing row IDs. Re-process those now-pending
                    // rows as well as any genuinely new captured rows so their quantity,
                    // catalog metadata, and current warehouse package leaf are refreshed.
                    if (replacedIds.isNotEmpty()) {
                        processRows(ProcessScope.Pending, generation, replacedIds)
                    }
                    if (newIds.isNotEmpty()) {
                        processRows(ProcessScope.Captured, generation, newIds)
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                codeImportError = error.message ?: context.getString(R.string.batch_codes_failed)
            } finally { processing = false }
        }
    }
    val codesPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importCodes { _, _ ->
            context.contentResolver.openInputStream(uri)?.use { BatchCodeImportParser.xlsx(it) }
                ?: error(context.getString(R.string.batch_codes_failed))
        }
    }
    val busy = processing || committing || saving || loadFailed
    fun requestDismiss() {
        scope.launch {
            pendingSave?.join()
            if (!saveFailed) onDismiss() else notice = BatchNotice(context.getString(R.string.batch_save_failed))
        }
    }
    if (scanner && loaded && !loadFailed) {
        JlcQrScannerSurface(
            onDismiss = { scanner = false }, onScanResult = {},
            scannerMode = JlcQrScannerMode.BatchContinuous,
            continuousInitialCount = draft.rows.size,
            continuousIntervalMs = scannerSettings.intervalMs,
            continuousSoundEnabled = scannerSettings.soundEnabled,
            continuousVibrationEnabled = scannerSettings.vibrationEnabled,
            onContinuousResults = { values ->
                var ack = ContinuousCaptureAck(draft.rows.size, 0)
                val known = draft.rows.mapTo(mutableSetOf()) { it.raw.trim() }
                runCatching { BatchJlcDraftCodec.add(draft, values) }
                    .onSuccess { (next, duplicates) ->
                        save(next)
                        ack = ContinuousCaptureAck(
                            actualCount = next.rows.size,
                            duplicateCount = duplicates,
                            acceptedValues = values.filter { known.add(it.trim()) },
                        )
                        message = context.getString(R.string.batch_collected, next.rows.size, duplicates)
                    }.onFailure { message = it.message.orEmpty() }
                ack
            },
        )
        return
    }
    val selectedReady = draft.rows.filter { it.status == BatchJlcStatus.Ready && it.selected }
    val planResult = remember(selectedReady) { runCatching { BatchJlcCommitPlanner.plan(selectedReady, emptySet()) } }
    val visibleRows = draft.rows.filter {
        it.status == if (page == BatchPage.Review) BatchJlcStatus.Ready else BatchJlcStatus.Pending
    }
    val reviewSummary = planResult.getOrNull()?.groupBy {
        it.sku to (importLocation?.takeIf(String::isNotBlank) ?: it.location)
    }.orEmpty()
    val reviewSkuCount = reviewSummary.keys.map { it.first }.distinct().size
    val selectedQuantity = planResult.getOrNull()?.sumOf { it.quantity.toLong() }

    fun retryPending() {
        val token = generation
        processJob = scope.launch { processRows(ProcessScope.Pending, token) }
    }
    fun commitSelected() {
        if (committing) return
        val destination = importLocation ?: return
        committing = true
        scope.launch {
            try {
                val result = repository.commitBatchJlc(draft.sessionId, selectedReady, destination.takeIf(String::isNotBlank))
                message = result.message
                if (!result.isSuccess) notice = BatchNotice(result.message)
                if (result.isSuccess) {
                    val receipts = repository.loadBatchJlcReceipts(draft.sessionId)
                    save(draft.copy(rows = draft.rows.map {
                        if (it.id in receipts) it.copy(status = BatchJlcStatus.Committed) else it
                    }))
                    onCommitted()
                }
            } finally { committing = false }
        }
    }

    SettingsRouteScaffold(
        title = stringResource(R.string.batch_title),
        onBack = ::requestDismiss,
        navigationEnabled = !processing && !committing,
        bottomBar = {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 18.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when (page) {
                BatchPage.Pending -> OutlinedButton(
                    onClick = ::retryPending,
                    enabled = visibleRows.isNotEmpty() && !busy,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    shape = RoundedCornerShape(15.dp),
                ) { Text(stringResource(R.string.batch_retry_pending)) }
                BatchPage.Review -> Button(
                    onClick = ::commitSelected,
                    enabled = importLocation != null && selectedReady.isNotEmpty() && planResult.isSuccess && !busy && !saveFailed,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    shape = RoundedCornerShape(15.dp),
                ) { Text(stringResource(if (selectedReady.any { it.id.startsWith("order-") }) R.string.lcsc_order_commit_action else R.string.batch_commit)) }
                BatchPage.Capture -> Unit
            }
            if (saveFailed) OutlinedButton(onClick = { save(draft) }, enabled = !saving,
                modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.batch_retry_save)) }
        }
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding).testTag("batch_inbound_list"),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 18.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val colors = MaterialTheme.colorScheme
                    BatchPage.entries.forEach { candidate ->
                        val status = when (candidate) {
                            BatchPage.Capture -> BatchJlcStatus.Captured
                            BatchPage.Review -> BatchJlcStatus.Ready
                            BatchPage.Pending -> BatchJlcStatus.Pending
                        }
                        val count = draft.rows.count { it.status == status }
                        FilterChip(
                            selected = page == candidate,
                            onClick = { page = candidate },
                            enabled = !busy,
                            modifier = Modifier.heightIn(min = 48.dp),
                            shape = RoundedCornerShape(13.dp),
                            border = null,
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = colors.surface,
                                labelColor = colors.onSurface,
                                selectedContainerColor = colors.primaryContainer,
                                selectedLabelColor = colors.onPrimaryContainer,
                            ),
                            label = { Text(stringResource(candidate.labelRes(), count)) },
                        )
                    }
                }
            }
            if (message.isNotBlank()) item { Text(message, color = MaterialTheme.colorScheme.primary) }
            if (page == BatchPage.Review && !importLocation.isNullOrBlank()) item {
                Text("本次入库库位：${locations.firstOrNull { it.id == importLocation }?.name ?: importLocation}",
                    style = MaterialTheme.typography.bodyMedium)
            }
            if (processing || committing) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(if (committing) R.string.batch_committing else R.string.batch_processing))
                        if (processing && processTotal > 0) {
                            LinearProgressIndicator(
                                progress = { processedCount.toFloat() / processTotal },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Text("$processedCount / $processTotal", style = MaterialTheme.typography.bodySmall)
                        } else {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                        if (processing) OutlinedButton(onClick = { processJob?.cancel() }) {
                            Text(stringResource(R.string.action_cancel))
                        }
                    }
                }
            }
            if (page == BatchPage.Capture || page == BatchPage.Review) item {
                if (!busy) {
                    GeneralImportLocationPicker(
                        value = importLocation,
                        onValueChange = { importLocation = it },
                        storageLocations = locations,
                        onLocationsChanged = { refreshed -> locations = refreshed },
                    )
                    if (importLocation == null) {
                        Text(
                            stringResource(R.string.manual_storage_physical_required),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else Text(locations.firstOrNull { it.id == importLocation }?.name.orEmpty())
            }
            when (page) {
                BatchPage.Capture -> {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(
                                onClick = { scanner = true },
                                enabled = loaded && !busy,
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                shape = RoundedCornerShape(15.dp),
                            ) { Text(stringResource(R.string.batch_scan)) }
                            OutlinedButton(
                                onClick = { showScannerSettings = true },
                                enabled = !busy,
                                modifier = Modifier.heightIn(min = 48.dp),
                                shape = RoundedCornerShape(15.dp),
                            ) { Text(stringResource(R.string.batch_scanner_settings)) }
                        }
                    }
                    item {
                        OutlinedButton(onClick = { codeImportError = null; showCodeImport = true },
                            enabled = loaded && !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            shape = RoundedCornerShape(15.dp)) {
                            Text(stringResource(R.string.batch_codes_title))
                        }
                    }
                    item {
                        OutlinedButton(
                            onClick = { orderPicker.launch(arrayOf("*/*")) },
                            enabled = loaded && !busy,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            shape = RoundedCornerShape(15.dp),
                        ) { Text(stringResource(R.string.lcsc_order_import_action)) }
                    }
                    item { OutlinedButton(onClick = {
                        val token = generation
                        processJob = scope.launch { processRows(ProcessScope.Captured, token) }
                    }, enabled = draft.rows.any { it.status == BatchJlcStatus.Captured } && !busy,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        shape = RoundedCornerShape(15.dp)) { Text(stringResource(R.string.batch_finish_capture)) } }
                    item { Text(stringResource(R.string.batch_saved_count, draft.rows.size)) }
                }
                BatchPage.Review, BatchPage.Pending -> {
                    if (page == BatchPage.Review) {
                        item(key = "review-summary-control") {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(stringResource(R.string.batch_layout_summary_count, selectedReady.size, reviewSkuCount))
                                if (selectedReady.isNotEmpty() && selectedQuantity != null) {
                                    Text(stringResource(R.string.batch_selected_quantity, selectedQuantity),
                                        style = MaterialTheme.typography.titleSmall)
                                    BatchPurchaseSummary(selectedReady)
                                    TextButton(onClick = { summaryExpanded = !summaryExpanded }) {
                                        Text(stringResource(
                                            if (summaryExpanded) R.string.batch_layout_summary_collapse
                                            else R.string.batch_layout_summary_expand,
                                        ))
                                    }
                                }
                            }
                        }
                        if (summaryExpanded) {
                            reviewSummary.forEach { (key, group) ->
                                val sum = group.fold(0) { total, item -> Math.addExact(total, item.quantity) }
                                item(key = "summary-${key.first}-${key.second}") {
                                    Text("${key.first} · ${key.second}: +$sum")
                                }
                            }
                        }
                        planResult.exceptionOrNull()?.let {
                            item { Text(stringResource(R.string.batch_invalid_selection), color = MaterialTheme.colorScheme.error) }
                        }
                    }
                    items(visibleRows, key = { it.id }) { row ->
                        BatchRowCard(row, page == BatchPage.Review, locations, !busy, { changed ->
                            generation++
                            update(changed)
                        }) {
                            generation++
                            save(draft.copy(rows = draft.rows.filterNot { it.id == row.id }))
                        }
                    }
                }
            }
            draft.rows.asSequence().mapNotNull { LcscPublicCatalog.domesticSearchUrl(it.sku) }.firstOrNull()?.let { url ->
                item {
                    TextButton(onClick = { uriHandler.openUri(url) }, enabled = !busy) {
                        Text(stringResource(R.string.catalog_open_domestic_browser))
                    }
                }
            }
            if ((page == BatchPage.Capture && draft.rows.isNotEmpty()) || loadFailed || saveFailed) {
                item {
                    TextButton(onClick = { confirmClear = true }, enabled = !processing && !committing && !saving) {
                        Text(stringResource(R.string.batch_clear))
                    }
                }
            }
        }
    }
    if (showCodeImport && loaded && !loadFailed) BatchCodeImportDialog(
        busy = busy, error = codeImportError,
        onText = { value -> importCodes { _, _ -> BatchCodeImportParser.text(value) } },
        onXlsx = { codesPicker.launch(arrayOf("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")) },
        onDismiss = {
            if (pendingCodeRows != null) { pendingCodeRows = null; codeOverlaps = emptyList(); codeImportError = null }
            else showCodeImport = false
        },
        overlaps = codeOverlaps,
        onResolve = { resolution ->
            pendingCodeRows?.let { rows -> importCodes(resolution) { _, _ -> rows } }
        },
    )
    if (confirmClear) AlertDialog(
        containerColor = MaterialTheme.colorScheme.surface,
        onDismissRequest = { confirmClear = false }, title = { Text(stringResource(R.string.batch_clear_title)) },
        text = { Text(stringResource(R.string.batch_clear_detail)) },
        confirmButton = { Button(onClick = {
            generation++
            val fresh = BatchJlcDraft()
            draft = fresh; loadFailed = false; loaded = true; saveRevision.incrementAndGet()
            saving = true
            pendingSave = scope.launch {
                try { withContext(Dispatchers.IO) { saveMutex.withLock { store.clear(); store.save(fresh) } } }
                catch (_: Exception) {
                    saveFailed = true
                    notice = BatchNotice(context.getString(R.string.batch_save_failed))
                }
                finally { saving = false }
            }
            confirmClear = false; page = BatchPage.Capture
        }) { Text(stringResource(R.string.batch_clear_confirm)) } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(stringResource(R.string.action_cancel)) } },
    )
    if (showScannerSettings) BatchScannerSettingsDialog(
        settings = scannerSettings,
        onDismiss = { showScannerSettings = false },
        onSave = { value ->
            scannerSettings = value.normalized()
            scannerSettingsStore.save(scannerSettings)
            showScannerSettings = false
        },
    )
    notice?.let { detail ->
        val closeNotice = { notice = null }
        AlertDialog(
            containerColor = MaterialTheme.colorScheme.surface,
            onDismissRequest = closeNotice,
            title = { Text(stringResource(R.string.batch_attention_title)) },
            text = { Text(detail.message) },
            confirmButton = {
                if (detail.canOpenPending) {
                    Button(onClick = {
                        closeNotice()
                        page = BatchPage.Pending
                    }) { Text(stringResource(R.string.batch_open_pending)) }
                } else {
                    TextButton(onClick = closeNotice) { Text(stringResource(R.string.action_close)) }
                }
            },
            dismissButton = if (detail.canOpenPending) {
                { TextButton(onClick = closeNotice) { Text(stringResource(R.string.action_close)) } }
            } else null,
        )
    }
}

@Composable
private fun BatchScannerSettingsDialog(
    settings: BatchScannerSettings,
    onDismiss: () -> Unit,
    onSave: (BatchScannerSettings) -> Unit,
) {
    var draft by remember(settings) { mutableStateOf(settings) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        title = { Text(stringResource(R.string.batch_scanner_settings)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.batch_scanner_interval))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    OutlinedButton(
                        onClick = { draft = draft.copy(intervalMs = draft.intervalMs - BATCH_SCAN_INTERVAL_STEP_MS).normalized() },
                        enabled = draft.intervalMs > MIN_BATCH_SCAN_INTERVAL_MS,
                    ) { Text("−") }
                    Text(
                        stringResource(R.string.batch_scanner_interval_value, draft.intervalMs / 1_000.0),
                        modifier = Modifier.padding(vertical = 12.dp),
                    )
                    OutlinedButton(
                        onClick = { draft = draft.copy(intervalMs = draft.intervalMs + BATCH_SCAN_INTERVAL_STEP_MS).normalized() },
                        enabled = draft.intervalMs < MAX_BATCH_SCAN_INTERVAL_MS,
                    ) { Text("+") }
                }
                Row(modifier = Modifier.fillMaxWidth()) {
                    Checkbox(
                        checked = draft.soundEnabled,
                        onCheckedChange = { draft = draft.copy(soundEnabled = it) },
                    )
                    Text(
                        stringResource(R.string.batch_scanner_sound),
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
                Row(modifier = Modifier.fillMaxWidth()) {
                    Checkbox(
                        checked = draft.vibrationEnabled,
                        onCheckedChange = { draft = draft.copy(vibrationEnabled = it) },
                    )
                    Text(
                        stringResource(R.string.batch_scanner_vibration),
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = { onSave(draft) }) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

private fun BatchPage.labelRes() = when (this) {
    BatchPage.Capture -> R.string.batch_tab_capture
    BatchPage.Review -> R.string.batch_tab_review
    BatchPage.Pending -> R.string.batch_tab_pending
}

@Composable
private fun BatchPurchaseSummary(rows: List<BatchJlcRow>) {
    val known = rows.mapNotNull { InventoryCost.decimal(it.purchaseAmount) }
    val unknown = rows.size - known.size
    val total = InventoryCost.text(known.reduceOrNull(java.math.BigDecimal::add))
    Text(when {
        total == null -> stringResource(R.string.batch_purchase_all_unknown, unknown)
        unknown > 0 -> stringResource(R.string.batch_purchase_subtotal, total, unknown)
        else -> stringResource(R.string.batch_purchase_total, total)
    })
}

@Composable
private fun BatchRowCard(row: BatchJlcRow, ready: Boolean, locations: List<StorageLocationRecord>, enabled: Boolean,
    onUpdate: (BatchJlcRow) -> Unit, onRemove: () -> Unit) {
    var editing by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            if (ready) Checkbox(row.selected, { onUpdate(row.copy(selected = it)) }, enabled = enabled)
            Text(row.sku.ifBlank { stringResource(R.string.batch_unrecognized) }, style = MaterialTheme.typography.titleSmall)
        }
        val locationLabel = when {
            row.status == BatchJlcStatus.Committed -> "已入库"
            row.location.isBlank() -> "待自动匹配"
            else -> locations.firstOrNull { it.id == row.location }?.name ?: "待自动匹配"
        }
        Text(stringResource(R.string.batch_row_summary, row.quantityText, locationLabel))
        if (row.category.isNotBlank() || row.packageName.isNotBlank()) {
            Text("${row.category} / ${row.packageName}", style = MaterialTheme.typography.bodySmall)
        }
        Text(
            row.purchaseAmount?.let { stringResource(R.string.lcsc_order_purchase_total, it) }
                ?: stringResource(R.string.lcsc_order_purchase_unknown),
        )
        row.originalOrderAmount?.let { original ->
            val label = when (original.basis) {
                OrderAmountBasis.Subtotal -> R.string.lcsc_order_amount_from_subtotal
                OrderAmountBasis.UnitPrice -> R.string.lcsc_order_amount_from_unit
                OrderAmountBasis.Mixed -> R.string.lcsc_order_amount_from_mixed
            }
            Text(stringResource(label, original.amount), style = MaterialTheme.typography.bodySmall)
        }
        if (row.error.isNotBlank()) Text(row.error, color = MaterialTheme.colorScheme.error)
        Row(Modifier.fillMaxWidth()) {
            TextButton(
                onClick = { editing = true },
                enabled = enabled,
                modifier = Modifier.weight(1f).testTag("batch_edit_${row.id}"),
            ) {
                Text(stringResource(R.string.action_edit))
            }
            TextButton(onClick = onRemove, enabled = enabled, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.movements_batch_remove_action))
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
    if (editing) BatchEditDialog(row, locations, onDismiss = { editing = false }) { changed -> onUpdate(changed); editing = false }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BatchEditDialog(row: BatchJlcRow, locations: List<StorageLocationRecord>, onDismiss: () -> Unit, onSave: (BatchJlcRow) -> Unit) {
    val context = LocalContext.current
    var purchaseIsUnit by rememberSaveable(row.id) { mutableStateOf(false) }
    var purchaseEnteredAsUnit by rememberSaveable(row.id) { mutableStateOf(false) }
    var purchaseText by rememberSaveable(row.id) { mutableStateOf(row.purchaseAmount.orEmpty()) }
    var sku by rememberSaveable(row.id) { mutableStateOf(row.sku) }; var quantity by rememberSaveable(row.id) { mutableStateOf(row.quantityText) }
    var name by rememberSaveable(row.id) { mutableStateOf(row.name) }
    var category by rememberSaveable(row.id) { mutableStateOf(row.category) }; var packageName by rememberSaveable(row.id) { mutableStateOf(row.packageName) }
    val quantityValue = quantity.trim().toIntOrNull()?.takeIf { it > 0 }
    val purchase = BatchPurchaseInput(purchaseText, purchaseEnteredAsUnit)
    val purchaseTotal = runCatching { purchase.total(quantityValue) }
    val resolvedLocation = WarehouseTreeRepository.resolveComponentLocation(category, packageName, locations)
    val valid = LcscPublicCatalog.normalizeSku(sku) != null && quantityValue != null &&
        resolvedLocation != null && name.isNotBlank() && category.isNotBlank() && packageName.isNotBlank()
    AlertDialog(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surface, title = { Text(stringResource(if (row.id.startsWith("order-")) R.string.lcsc_order_review_title else R.string.batch_edit_title)) }, text = {
        Column(
            Modifier.fillMaxWidth().heightIn(max = 520.dp).verticalScroll(rememberScrollState())
                .imePadding().testTag("batch_edit_fields"),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SettingsTextField(sku, { sku = it.uppercase() }, label = { Text(stringResource(R.string.batch_sku)) }, modifier = Modifier.fillMaxWidth())
            SettingsTextField(quantity, { quantity = it }, label = { Text(stringResource(if (row.id.startsWith("order-")) R.string.lcsc_order_quantity else R.string.batch_quantity)) },
                modifier = Modifier.fillMaxWidth(), singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            if (row.id.startsWith("order-")) Text(stringResource(R.string.lcsc_order_purchase_hint))
            PurchaseCostFields(
                text = purchase.display(purchaseIsUnit, quantityValue),
                isUnit = purchaseIsUnit,
                quantity = quantityValue,
                onText = {
                    purchaseText = it
                    purchaseEnteredAsUnit = purchaseIsUnit
                },
                onMode = { purchaseIsUnit = it },
                showConversion = purchaseEnteredAsUnit == purchaseIsUnit && purchaseTotal.isSuccess,
            )
            if (purchaseTotal.isFailure) {
                val message = if (purchaseEnteredAsUnit && quantityValue == null) R.string.batch_positive_quantity
                    else R.string.lcsc_order_purchase_invalid
                Text(stringResource(message), color = MaterialTheme.colorScheme.error)
            }
            Text("自动匹配库位：${resolvedLocation?.let { id -> locations.firstOrNull { it.id == id }?.name } ?: "未匹配"}",
                color = if (resolvedLocation == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.bodySmall)
            SettingsTextField(name, { name = it }, label = { Text(stringResource(R.string.field_name)) }, modifier = Modifier.fillMaxWidth())
            SettingsTextField(category, { category = it }, label = { Text(stringResource(R.string.field_category)) }, modifier = Modifier.fillMaxWidth())
            SettingsTextField(packageName, { packageName = it }, label = { Text(stringResource(R.string.field_package)) }, modifier = Modifier.fillMaxWidth())
        }
    }, confirmButton = { Button(enabled = purchaseTotal.isSuccess, onClick = {
        val skuChanged = !sku.equals(row.sku, true)
        val savedName = if (skuChanged && name == row.name) "" else name
        val savedCategory = if (skuChanged && category == row.category) "" else category
        val savedPackage = if (skuChanged && packageName == row.packageName) "" else packageName
        val savedValid = !skuChanged && valid
        onSave(row.copy(purchaseAmount = purchaseTotal.getOrThrow(), sku = sku,
            quantityText = quantityValue?.toString() ?: quantity.trim(), location = resolvedLocation.orEmpty(),
            name = savedName, category = savedCategory, packageName = savedPackage,
            description = if (skuChanged) "" else row.description,
            status = if (savedValid) BatchJlcStatus.Ready else BatchJlcStatus.Pending,
            error = when {
                quantityValue == null -> context.getString(R.string.batch_positive_quantity)
                resolvedLocation == null -> WarehouseTreeRepository.missingComponentLocationReason(savedCategory, savedPackage)
                !savedValid -> context.getString(R.string.batch_complete_required)
                else -> ""
            }))
    }) { Text(stringResource(R.string.action_save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } })
}
