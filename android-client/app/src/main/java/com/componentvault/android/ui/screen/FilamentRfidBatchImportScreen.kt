package com.componentvault.android.ui.screen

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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
) {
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
    var status by remember { mutableStateOf("请将耗材卷芯上的 RFID 标签贴近手机背部 NFC 感应区。") }
    var lastError by remember { mutableStateOf("") }
    var duplicateCount by remember { mutableIntStateOf(0) }
    var failedCount by remember { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf<FilamentRfidBatchDraft?>(null) }
    var confirmingClear by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }

    DisposableEffect(scanningEnabled, nfcAdapter, activity, reader) {
        if (scanningEnabled && nfcAdapter != null && activity != null && nfcAdapter.isEnabled) {
            val callback = NfcAdapter.ReaderCallback { tag ->
                val uid = tag.id?.joinToString("") { "%02X".format(Locale.ROOT, it.toInt() and 0xff) }.orEmpty()
                when (gate.tryStart(uid, SystemClock.elapsedRealtime())) {
                    FilamentRfidScanGate.Decision.DUPLICATE -> mainHandler.post {
                        duplicateCount++
                        status = "重复标签已自动去重：$uid"
                    }
                    FilamentRfidScanGate.Decision.BUSY -> mainHandler.post {
                        status = "上一卷 RFID 仍在读取，请保持标签稳定；读取完成后再扫描下一卷。"
                    }
                    FilamentRfidScanGate.Decision.COOLDOWN -> mainHandler.post {
                        status = "扫描保护中，请稍候并移开当前耗材卷后再扫描下一卷。"
                    }
                    FilamentRfidScanGate.Decision.INVALID_UID -> mainHandler.post {
                        failedCount++
                        status = "标签未提供有效 UID，请调整标签位置后重试。"
                    }
                    FilamentRfidScanGate.Decision.ACCEPTED -> {
                        mainHandler.post { isReading = true; status = "正在读取标签 $uid……"; lastError = "" }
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
                                        if (normalizedUid in currentUids || drafts.any { it.tagUid.equals(normalizedUid, true) }) {
                                            duplicateCount++
                                            status = "重复标签已自动跳过：$normalizedUid"
                                            gate.finish(uid, success = true)
                                        } else {
                                            drafts = drafts + FilamentRfidBatchDraft.from(data)
                                            status = "识别成功：${data.brand} · ${data.material} · ${data.initialWeightGrams}g。请移开当前卷，再扫描下一卷。"
                                            gate.finish(uid, success = true)
                                        }
                                    }.onFailure { error ->
                                        failedCount++
                                        lastError = error.message ?: "RFID 识别失败。"
                                        status = "本次读取未成功。请调整标签与手机 NFC 区域的位置，保持稳定后重试。"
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
                status = "无法启动 NFC 读取：${it.message ?: "未知错误"}"
            }
        } else if (scanningEnabled) {
            status = when {
                nfcAdapter == null -> "当前设备没有 NFC 硬件。"
                !nfcAdapter.isEnabled -> "NFC 尚未开启，请在系统设置中开启 NFC 后重试。"
                activity == null -> "无法获取当前 Activity，不能启动 NFC 读取。"
                else -> "当前设备无法启动 NFC Reader Mode。"
            }
        } else {
            isReading = false
            status = "扫描已暂停。可以编辑已识别记录，或重新开始扫描。"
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
                    TopAppBar(
                        title = {
                            Column {
                                Text("RFID 批量导入")
                                Text("逐卷扫描 · 自动去重 · 批量入库", style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        },
                        navigationIcon = { TextButton(onClick = onDismiss, enabled = !importing) { Text("返回") } },
                        actions = {
                            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer) {
                                Text("已扫描 ${drafts.size} 卷", modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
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
                            OutlinedButton(onClick = onDismiss, enabled = !importing, modifier = Modifier.weight(1f)) { Text("取消") }
                            Button(
                                onClick = {
                                    if (!importing && !isReading) {
                                        importing = true
                                        scanningEnabled = false
                                        lastError = ""
                                        status = "正在保存扫描清单……"
                                        onImport(drafts) { error ->
                                            if (error == null) {
                                                onDismiss()
                                            } else {
                                                importing = false
                                                lastError = error
                                                status = "批量入库失败，扫描清单已保留。请修正后重试。"
                                            }
                                        }
                                    }
                                },
                                enabled = drafts.isNotEmpty() && !importing && !isReading,
                                modifier = Modifier.weight(1.5f),
                            ) {
                                Text(when {
                                    importing -> "正在入库…"
                                    isReading -> "正在读取标签…"
                                    else -> "导入 ${drafts.size} 卷耗材"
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
                    Card(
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
                                        importing -> "正在批量入库"
                                        !scanningEnabled -> "扫描已暂停"
                                        isReading -> "正在读取标签"
                                        nfcAdapter == null -> "设备不支持 NFC"
                                        !nfcAdapter.isEnabled -> "NFC 未开启"
                                        else -> "等待 RFID 标签"
                                    },
                                    fontWeight = FontWeight.SemiBold,
                                    style = MaterialTheme.typography.titleMedium,
                                )
                                Spacer(Modifier.weight(1f))
                                Text("成功 ${drafts.size} · 重复 $duplicateCount · 失败 $failedCount", style = MaterialTheme.typography.labelSmall)
                            }
                            Text(status, style = MaterialTheme.typography.bodyMedium)
                            if (lastError.isNotBlank()) {
                                Text(lastError, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                            }
                            Text(
                                "识别成功后会自动加入下方清单。重复 UID 会跳过；读取失败不会记为已扫描，可在稍候后再次贴近重试。读取过程只读，不会改写标签。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { scanningEnabled = !scanningEnabled }) {
                                    Text(if (scanningEnabled) "暂停扫描" else "继续扫描")
                                }
                                OutlinedButton(onClick = { confirmingClear = true }, enabled = drafts.isNotEmpty() && !isReading && !importing) {
                                    Text("清空清单")
                                }
                            }
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("已扫描的耗材卷", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.weight(1f))
                        Text("点击记录可编辑", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }

                    if (drafts.isEmpty()) {
                        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("尚未扫描到耗材卷", style = MaterialTheme.typography.titleMedium)
                                Text("将第一卷耗材的 RFID 标签贴近手机背部 NFC 感应区。", style = MaterialTheme.typography.bodySmall,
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
                                        gate.forget(draft.tagUid)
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
            title = { Text("清空扫描清单？") },
            text = { Text("这只会清除当前尚未入库的扫描结果，不会影响已经存在的耗材库存。") },
            confirmButton = {
                TextButton(onClick = {
                    drafts = emptyList()
                    gate.clearSuccessful(existingTagUids)
                    confirmingClear = false
                }) { Text("清空") }
            },
            dismissButton = { TextButton(onClick = { confirmingClear = false }) { Text("保留") } },
        )
    }
}

@Composable
private fun FilamentRfidBatchRow(
    draft: FilamentRfidBatchDraft,
    onClick: () -> Unit,
    onRemove: () -> Unit,
) {
    Card(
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
                Text("UID ${draft.tagUid}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Column(horizontalAlignment = Alignment.End) {
                TextButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)) { Text("编辑") }
                TextButton(onClick = onRemove, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)) { Text("移除") }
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
        title = { Text("编辑耗材信息") },
        text = {
            Column(Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState()).padding(bottom = 2.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Text("RFID UID：${draft.tagUid}", style = MaterialTheme.typography.labelSmall)
                OutlinedTextField(brand, { brand = it }, label = { Text("品牌") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                OutlinedTextField(material, { material = it }, label = { Text("材料类型") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                OutlinedTextField(colorName, { colorName = it }, label = { Text("颜色名称") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                OutlinedTextField(colorHex, { colorHex = it }, label = { Text("主颜色 HEX") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                OutlinedTextField(colorStops, { colorStops = it }, label = { Text("多色 HEX（逗号分隔，可选）") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                OutlinedTextField(initialWeight, { initialWeight = it }, label = { Text("初始净重（g）") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                OutlinedTextField(remainingWeight, { remainingWeight = it }, label = { Text("当前余量（g）") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                OutlinedTextField(diameter, { diameter = it }, label = { Text("线径（mm）") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                OutlinedTextField(sku, { sku = it }, label = { Text("耗材编号") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                OutlinedTextField(spoolWeight, { spoolWeight = it }, label = { Text("空卷重量（g，可选）") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                OutlinedTextField(minStock, { minStock = it }, label = { Text("最低余量（g）") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                OutlinedTextField(note, { note = it }, label = { Text("备注") }, modifier = Modifier.fillMaxWidth())
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            Button(onClick = {
                runCatching {
                    require(brand.isNotBlank()) { "品牌不能为空。" }
                    require(material.isNotBlank()) { "材料类型不能为空。" }
                    require(colorName.isNotBlank()) { "颜色名称不能为空。" }
                    val normalizedHex = colorHex.trim().uppercase(Locale.ROOT)
                    require(normalizedHex.matches(Regex("^#[0-9A-F]{6}$"))) { "主颜色必须是 #RRGGBB 格式。" }
                    val parsedStops = colorStops.split(',', '，').map(String::trim).filter(String::isNotBlank)
                        .map { it.uppercase(Locale.ROOT) }
                    val stops = if (parsedStops.size > 1) parsedStops else listOf(normalizedHex)
                    require(stops.size <= 5 && stops.all { it.matches(Regex("^#[0-9A-F]{6}$")) }) { "多色 HEX 最多 5 个，且必须使用 #RRGGBB 格式。" }
                    val initial = initialWeight.toBigDecimalOrNull()
                    val remaining = remainingWeight.toBigDecimalOrNull()
                    require(initial != null && initial > java.math.BigDecimal.ZERO) { "初始净重必须大于零。" }
                    require(remaining != null && remaining >= java.math.BigDecimal.ZERO && remaining <= initial) { "当前余量必须在 0 到初始净重之间。" }
                    require(diameter.toBigDecimalOrNull()?.let { it > java.math.BigDecimal.ZERO } == true) { "线径必须大于零。" }
                    require(spoolWeight.isBlank() || spoolWeight.toBigDecimalOrNull()?.let { it >= java.math.BigDecimal.ZERO } == true) { "空卷重量必须是非负数。" }
                    require(minStock.toBigDecimalOrNull()?.let { it >= java.math.BigDecimal.ZERO } == true) { "最低余量必须是非负数。" }
                    draft.copy(
                        brand = brand.trim(), material = material.trim(), colorName = colorName.trim(),
                        colorHex = stops.firstOrNull() ?: normalizedHex, colorStops = stops,
                        initialWeight = initial.stripTrailingZeros().toPlainString(),
                        remainingWeight = remaining.stripTrailingZeros().toPlainString(),
                        diameter = diameter.trim(), sku = sku.trim(), spoolWeight = spoolWeight.trim(),
                        minStock = minStock.trim(), note = note.trim(),
                    )
                }.onSuccess(onSave).onFailure { error = it.message ?: "请检查耗材信息。" }
            }) { Text("保存修改") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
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
