package com.componentvault.android.ui.screen

import com.componentvault.android.R

import android.content.Context
import android.content.ContextWrapper
import android.nfc.NfcAdapter
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.componentvault.android.data.FilamentRfidData
import com.componentvault.android.data.FilamentRfidReader
import com.componentvault.android.data.FilamentRfidScanGate
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

internal data class FilamentRfidBatchDraft(
    val tagUid: String,
    val tagFamily: String,
    val brand: String,
    val material: String,
    val colorName: String,
    val colorHex: String,
    val colorStops: List<String>,
    val initialWeight: String,
    val remainingWeight: String,
    val diameter: String,
    val sku: String,
    val spoolWeight: String = "",
    val minStock: String = "0",
    val note: String = "",
    val secondTagUid: String? = null,
    val sourceTag: FilamentRfidData? = null,
) {
    val tagUids: List<String> get() = listOfNotNull(tagUid, secondTagUid)
    fun bindSecond(data: FilamentRfidData): FilamentRfidBatchDraft {
        require((sourceTag?.brand ?: brand) == "Bambu Lab" && data.brand == (sourceTag?.brand ?: brand) &&
            data.material == (sourceTag?.material ?: material) &&
            data.colorHex.equals(sourceTag?.colorHex ?: colorHex, true) &&
            data.diameterMm == (sourceTag?.diameterMm ?: diameter) &&
            data.initialWeightGrams.toString() == (sourceTag?.initialWeightGrams?.toString() ?: initialWeight)) {
            "B 面标签资料与 A 面不一致，请确认是同一卷耗材 / Side B differs from side A"
        }
        val uid = com.componentvault.android.data.FilamentRfidTags.normalize(data.tagUid)
        require(!uid.equals(tagUid, true)) { "请翻面读取 B 面标签 / Scan side B" }
        check(secondTagUid == null) { "Both RFID slots are already filled" }
        return copy(secondTagUid = uid)
    }
    companion object {
        fun from(data: FilamentRfidData): FilamentRfidBatchDraft = FilamentRfidBatchDraft(
            tagUid = data.tagUid.uppercase(Locale.ROOT),
            tagFamily = data.tagFamily,
            brand = data.brand,
            material = data.material,
            colorName = data.displayName.ifBlank { data.colorHex },
            colorHex = data.colorHex.uppercase(Locale.ROOT),
            colorStops = data.colorStops.map { it.uppercase(Locale.ROOT) }.ifEmpty { listOf(data.colorHex.uppercase(Locale.ROOT)) },
            initialWeight = data.initialWeightGrams.toString(),
            remainingWeight = data.initialWeightGrams.toString(),
            diameter = data.diameterMm,
            sku = "RFID:${data.tagUid.uppercase(Locale.ROOT)}",
            note = "RFID UID: ${data.tagUid.uppercase(Locale.ROOT)} (${data.tagFamily})",
            sourceTag = data,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FilamentRfidBatchImportScreen(
    existingTagUids: Set<String>,
    onDismiss: () -> Unit,
    onImport: (List<FilamentRfidBatchDraft>, (String?) -> Unit) -> Unit,
) {
    val text = rememberFeatureText()
    val context = LocalContext.current
    val activity = remember(context) { context.findNfcHostActivity() }
    val nfcAdapter = remember(context) { NfcAdapter.getDefaultAdapter(context) }
    val reader = remember(context) { Executors.newSingleThreadExecutor() }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val gate = remember(existingTagUids) {
        FilamentRfidScanGate(minimumIntervalMillis = 900L).apply {
            existingTagUids.forEach(::markRead)
        }
    }
    val existingUids by rememberUpdatedState(existingTagUids.map { it.uppercase(Locale.ROOT) }.toSet())
    val catalogJson = remember(context) {
        runCatching { context.assets.open("creality_rfid_materials.json").bufferedReader().use { it.readText() } }
            .getOrDefault("{\"materials\":[]}")
    }
    val disposed = remember { AtomicBoolean(false) }

    var scanningEnabled by remember { mutableStateOf(true) }
    var isReading by remember { mutableStateOf(false) }
    var drafts by remember { mutableStateOf<List<FilamentRfidBatchDraft>>(emptyList()) }
    var pendingSecondTag by remember { mutableStateOf<String?>(null) }
    var status by remember(text) { mutableStateOf(text.get(R.string.feature_hold_the_spool_rfid_tag_near_the_nfc_reader_on_the_back_of_your_ph_354)) }
    var lastError by remember { mutableStateOf("") }
    var duplicateCount by remember { mutableIntStateOf(0) }
    var failedCount by remember { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf<FilamentRfidBatchDraft?>(null) }
    var confirmingClear by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }

    DisposableEffect(scanningEnabled, nfcAdapter, activity, reader, text) {
        if (scanningEnabled && nfcAdapter != null && activity != null && nfcAdapter.isEnabled) {
            val callback = NfcAdapter.ReaderCallback { tag ->
                val uid = tag.id?.joinToString("") { "%02X".format(Locale.ROOT, it.toInt() and 0xff) }.orEmpty()
                when (gate.tryStart(uid, SystemClock.elapsedRealtime())) {
                    FilamentRfidScanGate.Decision.DUPLICATE -> mainHandler.post {
                        duplicateCount++
                        status = text.get(R.string.feature_duplicate_tag_skipped_value_355, uid)
                    }
                    FilamentRfidScanGate.Decision.BUSY -> mainHandler.post {
                        status = text.get(R.string.feature_still_reading_the_previous_spool_hold_it_steady_and_wait_before_sc_356)
                    }
                    FilamentRfidScanGate.Decision.COOLDOWN -> mainHandler.post {
                        status = text.get(R.string.feature_scan_protection_active_wait_and_move_the_current_spool_away_before_357)
                    }
                    FilamentRfidScanGate.Decision.INVALID_UID -> mainHandler.post {
                        failedCount++
                        status = text.get(R.string.feature_no_valid_uid_reposition_the_tag_and_try_again_358)
                    }
                    FilamentRfidScanGate.Decision.ACCEPTED -> {
                        mainHandler.post { isReading = true; status = text.get(R.string.feature_reading_tag_value_359, uid); lastError = "" }
                        reader.execute {
                            val result = runCatching { FilamentRfidReader.read(tag, catalogJson) }
                            mainHandler.post {
                                isReading = false
                                if (disposed.get()) {
                                    gate.finish(uid, success = false)
                                } else {
                                    result.onSuccess { data ->
                                        val normalizedUid = data.tagUid.uppercase(Locale.ROOT)
                                        val currentUids = existingUids
                                        if (normalizedUid in currentUids || drafts.any { draft -> draft.tagUids.any { it.equals(normalizedUid, true) } }) {
                                            duplicateCount++
                                            status = text.get(R.string.feature_duplicate_tag_skipped_value_360, normalizedUid)
                                            gate.finish(uid, success = true)
                                        } else {
                                            val pending = drafts.firstOrNull { it.tagUid == pendingSecondTag }
                                            val bound = runCatching { pending?.bindSecond(data) }
                                            if (bound.isFailure) {
                                                lastError = text.get(R.string.rfid_dual_mismatch)
                                                status = lastError
                                                gate.finish(uid, success = false)
                                            } else {
                                                if (pending != null) {
                                                    drafts = drafts.map { if (it.tagUid == pending.tagUid) requireNotNull(bound.getOrNull()) else it }
                                                    pendingSecondTag = null
                                                } else {
                                                    drafts = drafts + FilamentRfidBatchDraft.from(data)
                                                    if (data.brand == "Bambu Lab") pendingSecondTag = normalizedUid
                                                }
                                                status = if (pendingSecondTag != null) text.get(R.string.rfid_dual_waiting)
                                                    else text.get(R.string.feature_recognized_value_value_value_g_move_this_spool_away_and_scan_the_n_361, data.brand, data.material, data.initialWeightGrams)
                                                lastError = ""
                                                gate.finish(uid, success = true)
                                            }
                                        }
                                    }.onFailure { error ->
                                        failedCount++
                                        lastError = when (error) {
                                            is FilamentRfidReader.MissingUid -> text.get(R.string.rfid_missing_uid)
                                            is FilamentRfidReader.UnsupportedTag -> text.get(R.string.rfid_tag_not_supported)
                                            is FilamentRfidReader.UnrecognizedFormat -> text.get(R.string.rfid_format_not_recognized)
                                            else -> error.message ?: text.get(R.string.feature_rfid_recognition_failed_362)
                                        }
                                        status = text.get(R.string.feature_reading_failed_reposition_the_tag_near_the_nfc_reader_hold_it_stea_363)
                                        gate.finish(uid, success = false)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            runCatching {
                nfcAdapter.enableReaderMode(
                    activity,
                    callback,
                    NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK or NfcAdapter.FLAG_READER_NO_PLATFORM_SOUNDS,
                    null,
                )
            }.onFailure {
                status = text.get(R.string.feature_cannot_start_nfc_reader_value_364, it.message ?: text.get(R.string.feature_unknown_error_227))
            }
        } else if (scanningEnabled) {
            status = when {
                nfcAdapter == null -> text.get(R.string.feature_this_device_has_no_nfc_hardware_365)
                !nfcAdapter.isEnabled -> text.get(R.string.feature_nfc_is_off_enable_it_in_system_settings_and_retry_366)
                activity == null -> text.get(R.string.feature_cannot_access_the_current_activity_to_start_nfc_367)
                else -> text.get(R.string.feature_nfc_reader_mode_is_unavailable_368)
            }
        } else {
            isReading = false
            status = text.get(R.string.feature_scanning_paused_edit_recognized_records_or_resume_scanning_369)
        }
        onDispose {
            if (activity != null && nfcAdapter != null) runCatching { nfcAdapter.disableReaderMode(activity) }
        }
    }

    DisposableEffect(reader) {
        onDispose {
            disposed.set(true)
            reader.shutdownNow()
        }
    }

    Dialog(
        onDismissRequest = { if (!importing) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
            shape = RoundedCornerShape(0.dp),
        ) {
            Scaffold(
                topBar = {
                    VaultCompactTopBar(
                        title = text.get(R.string.feature_batch_rfid_import_370),
                        subtitle = text.get(R.string.feature_scan_spools_skip_duplicates_import_together_371),
                        onBack = { if (!importing) onDismiss() },
                        actions = {
                            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer) {
                                Text(text.get(R.string.feature_value_spools_scanned_372, drafts.size), modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    style = MaterialTheme.typography.labelMedium)
                            }
                        },
                    )
                },
                bottomBar = {
                    Surface(tonalElevation = 3.dp) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedButton(onClick = onDismiss, enabled = !importing, modifier = Modifier.weight(1f)) { Text(text.get(R.string.feature_cancel_119)) }
                            Button(
                                onClick = {
                                    if (!importing && !isReading) {
                                        importing = true
                                        scanningEnabled = false
                                        lastError = ""
                                        status = text.get(R.string.feature_saving_scan_list_373)
                                        onImport(drafts) { error ->
                                            if (error == null) {
                                                onDismiss()
                                            } else {
                                                importing = false
                                                lastError = error
                                                status = text.get(R.string.feature_batch_import_failed_the_scan_list_was_kept_correct_it_and_retry_374)
                                            }
                                        }
                                    }
                                },
                                enabled = drafts.isNotEmpty() && !importing && !isReading && pendingSecondTag == null,
                                modifier = Modifier.weight(1.5f),
                            ) {
                                Text(when {
                                    importing -> text.get(R.string.feature_importing_375)
                                    isReading -> text.get(R.string.feature_reading_tag_376)
                                    else -> text.get(R.string.feature_import_value_spools_377, drafts.size)
                                })
                            }
                        }
                    }
                },
            ) { padding ->
                Column(
                    Modifier.fillMaxSize().padding(padding).padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    VaultCard(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                    ) {
                        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Box(Modifier.size(10.dp).clip(CircleShape).background(
                                    if (scanningEnabled && nfcAdapter?.isEnabled == true) Color(0xFF25A55B) else MaterialTheme.colorScheme.outline
                                ))
                                Text(
                                    when {
                                        importing -> text.get(R.string.feature_importing_batch_378)
                                        !scanningEnabled -> text.get(R.string.feature_scanning_paused_379)
                                        isReading -> text.get(R.string.feature_reading_tag_380)
                                        nfcAdapter == null -> text.get(R.string.feature_nfc_not_supported_381)
                                        !nfcAdapter.isEnabled -> text.get(R.string.feature_nfc_is_off_382)
                                        else -> text.get(R.string.feature_waiting_for_rfid_tag_383)
                                    },
                                    fontWeight = FontWeight.SemiBold,
                                    style = MaterialTheme.typography.titleMedium,
                                )
                                Spacer(Modifier.weight(1f))
                                Text(text.get(R.string.feature_success_value_duplicates_value_failed_value_384, drafts.size, duplicateCount, failedCount), style = MaterialTheme.typography.labelSmall)
                            }
                            Text(status, style = MaterialTheme.typography.bodyMedium)
                            if (lastError.isNotBlank()) {
                                Text(lastError, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                            }
                            Text(
                                text.get(R.string.feature_recognized_spools_are_added_below_duplicate_uids_are_skipped_faile_385),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { scanningEnabled = !scanningEnabled }) {
                                    Text(if (scanningEnabled) text.get(R.string.feature_pause_scanning_386) else text.get(R.string.feature_resume_scanning_387))
                                }
                                OutlinedButton(onClick = { confirmingClear = true }, enabled = drafts.isNotEmpty() && !isReading && !importing) {
                                    Text(text.get(R.string.feature_clear_list_388))
                                }
                            }
                        }
                    }

                    if (pendingSecondTag != null) {
                        Text(text.get(R.string.rfid_dual_hint),
                            color = MaterialTheme.colorScheme.primary)
                        TextButton(onClick = { pendingSecondTag = null; status = text.get(R.string.rfid_dual_single_saved) }) {
                            Text(text.get(R.string.rfid_dual_keep_one))
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(text.get(R.string.feature_scanned_spools_389), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.weight(1f))
                        Text(text.get(R.string.feature_tap_a_record_to_edit_390), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }

                    if (drafts.isEmpty()) {
                        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(text.get(R.string.feature_no_spools_scanned_yet_391), style = MaterialTheme.typography.titleMedium)
                                Text(text.get(R.string.feature_hold_the_first_spool_s_rfid_tag_near_the_nfc_reader_on_the_back_of_392), style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            contentPadding = PaddingValues(bottom = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(drafts, key = { it.tagUid }) { draft ->
                                FilamentRfidBatchRow(
                                    draft = draft,
                                    onClick = { editing = draft },
                                    onRemove = {
                                        drafts = drafts.filterNot { it.tagUid == draft.tagUid }
                                        if (pendingSecondTag == draft.tagUid) pendingSecondTag = null
                                        draft.tagUids.forEach(gate::forget)
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    editing?.let { draft ->
        FilamentRfidBatchEditDialog(
            draft = draft,
            onDismiss = { editing = null },
            onSave = { updated ->
                drafts = drafts.map { if (it.tagUid == updated.tagUid) updated else it }
                editing = null
            },
        )
    }

    if (confirmingClear) {
        AlertDialog(
            onDismissRequest = { confirmingClear = false },
            title = { Text(text.get(R.string.feature_clear_scan_list_393)) },
            text = { Text(text.get(R.string.feature_this_only_clears_scanned_records_that_have_not_been_imported_exist_394)) },
            confirmButton = {
                TextButton(onClick = {
                    drafts = emptyList()
                    pendingSecondTag = null
                    gate.clearSuccessful(existingTagUids)
                    confirmingClear = false
                }) { Text(text.get(R.string.feature_clear_395)) }
            },
            dismissButton = { TextButton(onClick = { confirmingClear = false }) { Text(text.get(R.string.feature_keep_396)) } },
        )
    }
}

@Composable
private fun FilamentRfidBatchRow(
    draft: FilamentRfidBatchDraft,
    onClick: () -> Unit,
    onRemove: () -> Unit,
) {
    val text = rememberFeatureText()
    VaultCard(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val swatchColors = draft.colorStops.mapNotNull { stop ->
                runCatching { Color(android.graphics.Color.parseColor(stop)) }.getOrNull()
            }.ifEmpty {
                listOf(runCatching { Color(android.graphics.Color.parseColor(draft.colorHex)) }.getOrDefault(Color.LightGray))
            }
            Box(
                Modifier.size(42.dp).clip(RoundedCornerShape(9.dp))
                    .background(Brush.horizontalGradient(filamentTileGradientColors(swatchColors))),
            ) {}
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("${draft.brand} · ${draft.material}", fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${draft.colorName} · ${draft.initialWeight}g · ${draft.remainingWeight}g · ${draft.diameter}mm",
                    style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(text.get(R.string.rfid_dual_slots, draft.tagUid, draft.secondTagUid ?: "—"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Column(horizontalAlignment = Alignment.End) {
                TextButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)) { Text(text.get(R.string.feature_edit_397)) }
                TextButton(onClick = onRemove, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)) { Text(text.get(R.string.feature_remove_243)) }
            }
        }
    }
}

@Composable
private fun FilamentRfidBatchEditDialog(
    draft: FilamentRfidBatchDraft,
    onDismiss: () -> Unit,
    onSave: (FilamentRfidBatchDraft) -> Unit,
) {
    val text = rememberFeatureText()
    var brand by remember(draft.tagUid) { mutableStateOf(draft.brand) }
    var material by remember(draft.tagUid) { mutableStateOf(draft.material) }
    var colorName by remember(draft.tagUid) { mutableStateOf(draft.colorName) }
    var colorHex by remember(draft.tagUid) { mutableStateOf(draft.colorHex) }
    var colorStops by remember(draft.tagUid) { mutableStateOf(draft.colorStops.joinToString(",")) }
    var initialWeight by remember(draft.tagUid) { mutableStateOf(draft.initialWeight) }
    var remainingWeight by remember(draft.tagUid) { mutableStateOf(draft.remainingWeight) }
    var diameter by remember(draft.tagUid) { mutableStateOf(draft.diameter) }
    var sku by remember(draft.tagUid) { mutableStateOf(draft.sku) }
    var spoolWeight by remember(draft.tagUid) { mutableStateOf(draft.spoolWeight) }
    var minStock by remember(draft.tagUid) { mutableStateOf(draft.minStock) }
    var note by remember(draft.tagUid) { mutableStateOf(draft.note) }
    var error by remember(draft.tagUid) { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text.get(R.string.feature_edit_filament_398)) },
        text = {
            Column(Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState()).padding(bottom = 2.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Text(text.get(R.string.rfid_dual_slots, draft.tagUid, draft.secondTagUid ?: "—"), style = MaterialTheme.typography.labelSmall)
                VaultFormField(brand, { brand = it }, label = { Text(text.get(R.string.feature_brand_158)) }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                VaultFormField(material, { material = it }, label = { Text(text.get(R.string.feature_material_type_399)) }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                VaultFormField(colorName, { colorName = it }, label = { Text(text.get(R.string.feature_color_name_82)) }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                VaultFormField(colorHex, { colorHex = it }, label = { Text(text.get(R.string.feature_primary_hex_color_400)) }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                VaultFormField(colorStops, { colorStops = it }, label = { Text(text.get(R.string.feature_multicolor_hex_comma_separated_optional_401)) }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                VaultFormField(initialWeight, { initialWeight = it }, label = { Text(text.get(R.string.feature_initial_net_weight_g_89)) }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                VaultFormField(remainingWeight, { remainingWeight = it }, label = { Text(text.get(R.string.feature_remaining_weight_g_90)) }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                VaultFormField(diameter, { diameter = it }, label = { Text(text.get(R.string.feature_diameter_mm_91)) }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                VaultFormField(sku, { sku = it }, label = { Text(text.get(R.string.feature_filament_id_165)) }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                VaultFormField(spoolWeight, { spoolWeight = it }, label = { Text(text.get(R.string.feature_empty_spool_weight_g_optional_93)) }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                VaultFormField(minStock, { minStock = it }, label = { Text(text.get(R.string.feature_minimum_remaining_weight_g_94)) }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                VaultFormField(note, { note = it }, label = { Text(text.get(R.string.feature_note_166)) }, modifier = Modifier.fillMaxWidth())
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            Button(onClick = {
                runCatching {
                    require(brand.isNotBlank()) { text.get(R.string.feature_brand_must_not_be_empty_402) }
                    require(material.isNotBlank()) { text.get(R.string.feature_material_must_not_be_empty_403) }
                    require(colorName.isNotBlank()) { text.get(R.string.feature_color_name_must_not_be_empty_404) }
                    val normalizedHex = colorHex.trim().uppercase(Locale.ROOT)
                    require(normalizedHex.matches(Regex("^#[0-9A-F]{6}$"))) { text.get(R.string.feature_primary_color_must_use_rrggbb_405) }
                    val parsedStops = colorStops.split(',', '，').map(String::trim).filter(String::isNotBlank)
                        .map { it.uppercase(Locale.ROOT) }
                    val stops = if (parsedStops.size > 1) parsedStops else listOf(normalizedHex)
                    require(stops.size <= 5 && stops.all { it.matches(Regex("^#[0-9A-F]{6}$")) }) { text.get(R.string.feature_use_up_to_five_colors_in_rrggbb_format_406) }
                    val initial = initialWeight.toBigDecimalOrNull()
                    val remaining = remainingWeight.toBigDecimalOrNull()
                    require(initial != null && initial > java.math.BigDecimal.ZERO) { text.get(R.string.feature_initial_net_weight_must_be_positive_407) }
                    require(remaining != null && remaining >= java.math.BigDecimal.ZERO && remaining <= initial) { text.get(R.string.feature_remaining_weight_must_be_between_zero_and_the_initial_net_weight_408) }
                    require(diameter.toBigDecimalOrNull()?.let { it > java.math.BigDecimal.ZERO } == true) { text.get(R.string.feature_diameter_must_be_greater_than_zero_112) }
                    require(spoolWeight.isBlank() || spoolWeight.toBigDecimalOrNull()?.let { it >= java.math.BigDecimal.ZERO } == true) { text.get(R.string.feature_empty_spool_weight_must_not_be_negative_409) }
                    require(minStock.toBigDecimalOrNull()?.let { it >= java.math.BigDecimal.ZERO } == true) { text.get(R.string.feature_minimum_remaining_weight_must_not_be_negative_410) }
                    draft.copy(
                        brand = brand.trim(), material = material.trim(), colorName = colorName.trim(),
                        colorHex = stops.firstOrNull() ?: normalizedHex, colorStops = stops,
                        initialWeight = initial.stripTrailingZeros().toPlainString(),
                        remainingWeight = remaining.stripTrailingZeros().toPlainString(),
                        diameter = diameter.trim(), sku = sku.trim(), spoolWeight = spoolWeight.trim(),
                        minStock = minStock.trim(), note = note.trim(),
                    )
                }.onSuccess(onSave).onFailure { error = it.message ?: text.get(R.string.feature_check_the_filament_information_411) }
            }) { Text(text.get(R.string.feature_save_changes_412)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(text.get(R.string.feature_cancel_119)) } },
    )
}

private fun Context.findNfcHostActivity(): android.app.Activity? {
    var current: Context? = this
    while (current is ContextWrapper) {
        if (current is android.app.Activity) return current
        current = current.baseContext
    }
    return current as? android.app.Activity
}
