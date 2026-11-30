package com.componentvault.android.ui.screen

import android.content.Context
import android.graphics.Bitmap
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class QuoteExtra(val title: String, val amount: String)

private data class StoredQuote(
    val id: String,
    val note: String,
    val groupId: String,
    val legacyGroupName: String,
    val material: String,
    val grams: String,
    val hours: String,
    val multicolor: Boolean,
    val plates: String,
    val printerModel: String,
    val nozzleMultiplier: String,
    val timeMultiplier: String,
    val shipping: String,
    val extras: List<QuoteExtra>,
    val materialCents: Long,
    val electricityCents: Long,
    val depreciationCents: Long,
    val multicolorCents: Long,
    val markedUpCents: Long,
    val serviceCents: Long,
    val shippingCents: Long,
    val extraCents: Long,
    val totalCents: Long,
    val breakdownAvailable: Boolean,
    val status: String,
    val createdAt: Long,
) {
    fun json() = JSONObject().apply {
        put("id", id)
        put("note", note)
        put("groupId", groupId)
        put("material", material)
        put("grams", grams)
        put("hours", hours)
        put("multicolor", multicolor)
        put("plates", plates)
        put("printerModel", printerModel)
        put("nozzleMultiplier", nozzleMultiplier)
        put("timeMultiplier", timeMultiplier)
        put("shipping", shipping)
        put("extras", JSONArray().also { array -> extras.forEach { array.put(JSONObject().put("title", it.title).put("amount", it.amount)) } })
        put("materialCents", materialCents)
        put("electricityCents", electricityCents)
        put("depreciationCents", depreciationCents)
        put("multicolorCents", multicolorCents)
        put("markedUpCents", markedUpCents)
        put("serviceCents", serviceCents)
        put("shippingCents", shippingCents)
        put("extraCents", extraCents)
        put("total", totalCents)
        put("breakdownAvailable", breakdownAvailable)
        put("status", status)
        put("createdAt", createdAt)
    }

    companion object {
        fun parse(json: JSONObject) = StoredQuote(
            id = json.optString("id"),
            note = json.optString("note"),
            groupId = json.optString("groupId"),
            legacyGroupName = if (json.has("groupId")) "" else json.optString("group"),
            material = json.optString("material"),
            grams = json.optString("grams"),
            hours = json.optString("hours"),
            multicolor = json.optBoolean("multicolor"),
            plates = json.optString("plates"),
            printerModel = json.optString("printerModel"),
            nozzleMultiplier = json.optString("nozzleMultiplier"),
            timeMultiplier = json.optString("timeMultiplier"),
            shipping = json.optString("shipping"),
            extras = (0 until (json.optJSONArray("extras")?.length() ?: 0)).mapNotNull { index ->
                json.optJSONArray("extras")?.optJSONObject(index)?.let { QuoteExtra(it.optString("title"), it.optString("amount")) }
            },
            materialCents = json.optLong("materialCents"),
            electricityCents = json.optLong("electricityCents"),
            depreciationCents = json.optLong("depreciationCents"),
            multicolorCents = json.optLong("multicolorCents"),
            markedUpCents = json.optLong("markedUpCents"),
            serviceCents = json.optLong("serviceCents"),
            shippingCents = json.optLong("shippingCents"),
            extraCents = json.optLong("extraCents"),
            totalCents = json.optLong("total"),
            breakdownAvailable = json.optBoolean("breakdownAvailable", json.has("materialCents")),
            status = json.optString("status", "draft"),
            createdAt = json.optLong("createdAt"),
        )
    }
}

private data class QuoteProjectSet(
    val id: String,
    val name: String,
    val note: String,
    val createdAt: Long,
    val readOnly: Boolean = false,
) {
    fun json() = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("note", note)
        put("createdAt", createdAt)
        put("readOnly", readOnly)
    }

    companion object {
        fun parse(json: JSONObject) = QuoteProjectSet(
            id = json.optString("id"),
            name = json.optString("name"),
            note = json.optString("note"),
            createdAt = json.optLong("createdAt"),
            readOnly = json.optBoolean("readOnly", false),
        )
    }
}

private data class QuoteWorkspaceSeed(
    val quotes: List<StoredQuote>,
    val groups: List<QuoteProjectSet>,
)

private enum class QuoteWorkspacePage { Calculator, Storage, Project, Detail }

private fun loadQuoteWorkspace(prefs: android.content.SharedPreferences): QuoteWorkspaceSeed {
    val storedGroups = runCatching {
        val array = JSONArray(prefs.getString("quote_groups", "[]") ?: "[]")
        (0 until array.length()).mapNotNull { array.optJSONObject(it)?.let(QuoteProjectSet::parse) }
    }.getOrDefault(emptyList()).filter { it.id.isNotBlank() && it.name.isNotBlank() }

    val parsedQuotes = runCatching {
        val array = JSONArray(prefs.getString("quotes", "[]") ?: "[]")
        (0 until array.length()).mapNotNull { array.optJSONObject(it)?.let(StoredQuote::parse) }
    }.getOrDefault(emptyList())

    val groups = storedGroups.toMutableList()
    val legacyNameToId = linkedMapOf<String, String>()
    parsedQuotes.map { it.legacyGroupName.trim() }.filter(String::isNotBlank).distinctBy { it.lowercase(Locale.ROOT) }.forEach { legacyName ->
        val existing = groups.firstOrNull { it.name.equals(legacyName, ignoreCase = true) }
        val group = existing ?: QuoteProjectSet(
            id = newQuoteProjectSetId(),
            name = legacyName,
            note = "",
            createdAt = System.currentTimeMillis(),
        ).also(groups::add)
        legacyNameToId[legacyName.lowercase(Locale.ROOT)] = group.id
    }
    val quotes = parsedQuotes.map { quote ->
        if (quote.groupId.isNotBlank()) quote.copy(legacyGroupName = "")
        else quote.copy(groupId = legacyNameToId[quote.legacyGroupName.trim().lowercase(Locale.ROOT)].orEmpty(), legacyGroupName = "")
    }
    return QuoteWorkspaceSeed(quotes, groups)
}

private fun newQuoteProjectSetId(): String = "P-${UUID.randomUUID().toString().take(8).uppercase(Locale.ROOT)}"

private fun newQuoteId(): String = "Q-${SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date())}-${UUID.randomUUID().toString().take(8).uppercase(Locale.ROOT)}"

private fun money(cents: Long): String = "¥${"%.2f".format(Locale.ROOT, cents / 100.0)}"

private fun quoteTimestamp(timestamp: Long): String = if (timestamp <= 0L) "时间未知" else
    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(Date(timestamp))

private fun QuoteExtra.isShippingFee(): Boolean = title.trim().equals("运费", ignoreCase = true) ||
    title.trim().equals("手动运费", ignoreCase = true)

private fun QuoteExtra.amountCentsOrZero(): Long = runCatching {
    (amount.toBigDecimal() * BigDecimal(100)).toLong()
}.getOrDefault(0L)

private fun StoredQuote.receiptShippingCents(): Long = shippingCents + extras.filter(QuoteExtra::isShippingFee).sumOf(QuoteExtra::amountCentsOrZero)

private fun StoredQuote.receiptOtherCents(): Long = (extraCents - extras.filter(QuoteExtra::isShippingFee).sumOf(QuoteExtra::amountCentsOrZero)).coerceAtLeast(0L)

private fun quoteExtrasSummary(extras: List<QuoteExtra>): String = extras
    .filter { it.title.isNotBlank() && !it.isShippingFee() }
    .joinToString("；") { "${it.title}: ${it.amount}元" }
    .ifBlank { "无" }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FilamentQuoteWorkspaceScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("filament_quote_calculator", Context.MODE_PRIVATE) }
    val initialWorkspace = remember(prefs) { loadQuoteWorkspace(prefs) }
    var quotes by remember { mutableStateOf(initialWorkspace.quotes) }
    var projectSets by remember { mutableStateOf(initialWorkspace.groups) }

    val config = remember(prefs) { QuoteConfig.decode(prefs.getString("config", null)) }
    val materialPrices = remember(prefs) {
        (prefs.getString("material_prices", null) ?: "PLA Basic=0.067\nPETG Basic=0.067\nABS=0.067\nTPU=0.12")
            .lineSequence().filter(String::isNotBlank).mapNotNull { line ->
                line.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0].trim() to it[1].trim() }
            }.toMap()
    }
    val nozzleMultiplier = prefs.getString("nozzle_multiplier", "1.0")?.toDoubleOrNull() ?: 1.0
    val timeMultiplier = prefs.getString("time_multiplier", "1.0")?.toDoubleOrNull() ?: 1.0
    val defaultPrinter = prefs.getString("default_printer", "A1") ?: "A1"

    var page by remember { mutableStateOf(QuoteWorkspacePage.Calculator) }
    var detailReturnPage by remember { mutableStateOf(QuoteWorkspacePage.Storage) }
    var selectedProjectId by remember { mutableStateOf("") }
    var selectedQuoteId by remember { mutableStateOf("") }
    var search by remember { mutableStateOf("") }

    var materialMenu by remember { mutableStateOf(false) }
    var material by remember { mutableStateOf(materialPrices.keys.firstOrNull() ?: "PLA Basic") }
    var grams by remember { mutableStateOf("100") }
    var hours by remember { mutableStateOf("2") }
    var multicolor by remember { mutableStateOf(false) }
    var plates by remember { mutableStateOf("1") }
    var shipping by remember { mutableStateOf("0") }
    var extras by remember { mutableStateOf(listOf(QuoteExtra("", "0"))) }
    var note by remember { mutableStateOf("") }
    var editingQuoteId by remember { mutableStateOf<String?>(null) }

    var showCreateProjectDialog by remember { mutableStateOf(false) }
    var editingProjectId by remember { mutableStateOf<String?>(null) }
    var projectNameDraft by remember { mutableStateOf("") }
    var projectNoteDraft by remember { mutableStateOf("") }
    var showDeleteProjectConfirm by remember { mutableStateOf(false) }
    var showAddQuotesDialog by remember { mutableStateOf(false) }

    val scope = rememberCoroutineScope()
    var pendingReceiptBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var receiptBusy by remember { mutableStateOf(false) }
    var verificationResult by remember { mutableStateOf<QuoteReceiptVerification?>(null) }
    val receiptPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        val bitmap = pendingReceiptBitmap
        pendingReceiptBitmap = null
        if (uri == null || bitmap == null) {
            bitmap?.recycle()
            receiptBusy = false
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val output = context.contentResolver.openOutputStream(uri, "wt") ?: error("无法创建 PNG 文件。")
                    output.use { stream ->
                        check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) { "PNG 编码失败。" }
                    }
                }
            }.onSuccess {
                Toast.makeText(context, "报价凭证 PNG 已导出。", Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(context, "导出失败：${it.message ?: "无法写入文件"}", Toast.LENGTH_LONG).show()
            }
            bitmap.recycle()
            receiptBusy = false
        }
    }
    val receiptImporter = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            receiptBusy = true
            scope.launch {
                val result = runCatching {
                    withContext(Dispatchers.IO) {
                        val input = context.contentResolver.openInputStream(uri) ?: error("无法读取所选 PNG 文件。")
                        QuoteReceiptPng.verifyPng(input)
                    }
                }.getOrElse {
                    QuoteReceiptVerification(
                        QuoteReceiptVerificationStatus.INVALID_IMAGE,
                        message = "报价凭证校验失败：${it.message ?: "无法读取图片"}",
                    )
                }
                verificationResult = result
                receiptBusy = false
            }
        }
    }

    fun persist() {
        prefs.edit()
            .putString("quotes", JSONArray().also { array -> quotes.forEach { array.put(it.json()) } }.toString())
            .putString("quote_groups", JSONArray().also { array -> projectSets.forEach { array.put(it.json()) } }.toString())
            .apply()
    }

    // Persist the one-time migration of legacy quote-group names into project-set folders.
    LaunchedEffect(Unit) { persist() }

    fun requestReceipt(fileName: String, quotesToExport: List<StoredQuote>, projectSet: QuoteProjectSet?) {
        if (receiptBusy) return
        if (quotesToExport.isEmpty()) {
            Toast.makeText(context, "没有可导出的报价单。", Toast.LENGTH_SHORT).show()
            return
        }
        receiptBusy = true
        scope.launch {
            runCatching {
                withContext(Dispatchers.Default) {
                    QuoteReceiptPng.createSigned(buildQuoteReceiptDocument(quotesToExport, projectSet).toString())
                }
            }.onSuccess { bitmap ->
                pendingReceiptBitmap = bitmap
                receiptPicker.launch(fileName)
            }.onFailure { error ->
                receiptBusy = false
                Toast.makeText(context, "报价凭证生成失败：${error.message ?: "未知错误"}", Toast.LENGTH_LONG).show()
            }
        }
    }

    fun openQuote(quote: StoredQuote, returnPage: QuoteWorkspacePage) {
        selectedQuoteId = quote.id
        detailReturnPage = returnPage
        page = QuoteWorkspacePage.Detail
    }

    fun editDraft(quote: StoredQuote) {
        if (quote.status == "final") return
        editingQuoteId = quote.id
        note = quote.note
        material = quote.material.ifBlank { material }
        grams = quote.grams
        hours = quote.hours
        multicolor = quote.multicolor
        plates = quote.plates
        shipping = quote.shipping
        extras = quote.extras.ifEmpty { listOf(QuoteExtra("", "0")) }
        page = QuoteWorkspacePage.Calculator
    }

    fun storeQuote(status: String) {
        val result = try {
            val price = materialPrices[material]?.toDoubleOrNull() ?: config.fallbackMaterialPriceMilliYuanPerGram / 1000.0
            val userShipping = (shipping.toBigDecimal() * BigDecimal(100)).toLong()
            require(userShipping >= 0) { "运费不能为负数。" }
            val customFees = extras.filter { it.title.isNotBlank() }.map { fee ->
                val cents = (fee.amount.toBigDecimal() * BigDecimal(100)).toLong()
                require(cents >= 0) { "附加费用不能为负数。" }
                QuoteFee(fee.title.trim(), FeeUnit.ORDER, cents, FeeTarget.QUOTE)
            }
            calculateSpoolQuote(
                config.copy(shippingCents = userShipping, otherFees = config.otherFees + customFees),
                grams.toDouble(), price * 1000.0, hours.toDouble(), defaultPrinter,
                if (multicolor) 2 else 1, plates.toInt(), nozzleMultiplier, timeMultiplier,
            )
        } catch (error: Exception) {
            Toast.makeText(context, error.message ?: "报价参数有误。", Toast.LENGTH_SHORT).show()
            return
        }
        val existing = editingQuoteId?.let { id -> quotes.firstOrNull { it.id == id } }
        val quote = StoredQuote(
            id = existing?.id ?: newQuoteId(),
            note = note.trim(),
            groupId = existing?.groupId.orEmpty(),
            legacyGroupName = "",
            material = material,
            grams = grams,
            hours = hours,
            multicolor = multicolor,
            plates = plates,
            printerModel = defaultPrinter,
            nozzleMultiplier = nozzleMultiplier.toString(),
            timeMultiplier = timeMultiplier.toString(),
            shipping = shipping,
            extras = extras,
            materialCents = result.material,
            electricityCents = result.electricity,
            depreciationCents = result.depreciation,
            multicolorCents = result.multicolor,
            markedUpCents = result.markedUp,
            serviceCents = result.service,
            shippingCents = result.shipping,
            extraCents = result.extra,
            totalCents = result.total,
            breakdownAvailable = true,
            status = status,
            createdAt = existing?.createdAt ?: System.currentTimeMillis(),
        )
        quotes = if (existing == null) listOf(quote) + quotes else quotes.map { if (it.id == quote.id) quote else it }
        editingQuoteId = null
        persist()
        selectedQuoteId = quote.id
        page = QuoteWorkspacePage.Detail
    }

    val selectedQuote = quotes.firstOrNull { it.id == selectedQuoteId }
    val calculatedResult = remember(config, grams, material, materialPrices, hours, multicolor, plates, shipping, extras, nozzleMultiplier, timeMultiplier, defaultPrinter) {
        runCatching {
            val unitPrice = materialPrices[material]?.toDoubleOrNull() ?: config.fallbackMaterialPriceMilliYuanPerGram / 1000.0
            val userShipping = (shipping.toBigDecimal() * BigDecimal(100)).toLong()
            require(userShipping >= 0) { "运费不能为负数。" }
            val customFees = extras.filter { it.title.isNotBlank() }.map { fee ->
                val cents = (fee.amount.toBigDecimal() * BigDecimal(100)).toLong()
                require(cents >= 0) { "附加费用不能为负数。" }
                QuoteFee(fee.title.trim(), FeeUnit.ORDER, cents, FeeTarget.QUOTE)
            }
            calculateSpoolQuote(
                config.copy(shippingCents = userShipping, otherFees = config.otherFees + customFees),
                grams.toDouble(), unitPrice * 1000.0, hours.toDouble(), defaultPrinter,
                if (multicolor) 2 else 1, plates.toInt(), nozzleMultiplier, timeMultiplier,
            )
        }.getOrNull()
    }

    BackHandler(enabled = page != QuoteWorkspacePage.Calculator) {
        page = when (page) {
            QuoteWorkspacePage.Calculator -> QuoteWorkspacePage.Calculator
            QuoteWorkspacePage.Storage -> QuoteWorkspacePage.Calculator
            QuoteWorkspacePage.Project -> QuoteWorkspacePage.Storage
            QuoteWorkspacePage.Detail -> detailReturnPage
        }
    }

    Column(
        modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        when (page) {
            QuoteWorkspacePage.Calculator -> {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("报价输入", style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = { page = QuoteWorkspacePage.Storage }) {
                        Text("报价单存储箱 (${quotes.size})")
                    }
                }
                Column(
                    Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ExposedDropdownMenuBox(expanded = materialMenu, onExpandedChange = { materialMenu = it }) {
                        OutlinedTextField(
                            value = material,
                            onValueChange = {},
                            modifier = Modifier.menuAnchor().fillMaxWidth(),
                            readOnly = true,
                            label = { Text("使用耗材类型") },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(materialMenu) },
                        )
                        ExposedDropdownMenu(expanded = materialMenu, onDismissRequest = { materialMenu = false }) {
                            materialPrices.keys.forEach { type ->
                                DropdownMenuItem(text = { Text(type) }, onClick = { material = type; materialMenu = false })
                            }
                        }
                    }
                    OutlinedTextField(grams, { grams = it }, Modifier.fillMaxWidth(), label = { Text("使用耗材量（g）") }, singleLine = true)
                    OutlinedTextField(hours, { hours = it }, Modifier.fillMaxWidth(), label = { Text("总打印时间（小时）") }, singleLine = true)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("是否多色打印")
                        Switch(checked = multicolor, onCheckedChange = { multicolor = it })
                    }
                    OutlinedTextField(plates, { plates = it }, Modifier.fillMaxWidth(), label = { Text("打印盘数") }, singleLine = true)
                    OutlinedTextField(shipping, { shipping = it }, Modifier.fillMaxWidth(), label = { Text("运费（元，手动输入）") }, singleLine = true)
                    Text("其他附加费用", style = MaterialTheme.typography.titleSmall)
                    extras.forEachIndexed { index, fee ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = fee.title,
                                onValueChange = { value -> extras = extras.toMutableList().also { it[index] = fee.copy(title = value) } },
                                modifier = Modifier.weight(1f),
                                label = { Text("费用事项") }, singleLine = true,
                            )
                            OutlinedTextField(
                                value = fee.amount,
                                onValueChange = { value -> extras = extras.toMutableList().also { it[index] = fee.copy(amount = value) } },
                                modifier = Modifier.weight(0.8f),
                                label = { Text("金额（元）") }, singleLine = true,
                            )
                            TextButton(onClick = { extras = extras.filterIndexed { itemIndex, _ -> itemIndex != index } }) { Text("移除") }
                        }
                    }
                    TextButton(onClick = { extras = extras + QuoteExtra("", "0") }) { Text("添加费用事项") }
                    OutlinedTextField(note, { note = it }, Modifier.fillMaxWidth(), label = { Text("报价单备注") }, minLines = 2)
                    calculatedResult?.let { result ->
                        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("建议报价", style = MaterialTheme.typography.labelLarge)
                                Text(money(result.total), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSecondaryContainer)
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { storeQuote("draft") }, Modifier.weight(1f), enabled = calculatedResult != null) {
                        Text(if (editingQuoteId == null) "存为草稿" else "更新草稿")
                    }
                    Button(onClick = { storeQuote("final") }, Modifier.weight(1f), enabled = calculatedResult != null) {
                        Text("固化存储")
                    }
                }
            }

            QuoteWorkspacePage.Storage -> {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("报价单存储箱", style = MaterialTheme.typography.titleLarge)
                    }
                    TextButton(onClick = {
                        detailReturnPage = QuoteWorkspacePage.Storage
                        page = QuoteWorkspacePage.Calculator
                    }) { Text("返回计算器") }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            editingProjectId = null
                            projectNameDraft = ""
                            projectNoteDraft = ""
                            showCreateProjectDialog = true
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text("新建项目集") }
                    OutlinedButton(
                        onClick = { receiptImporter.launch(arrayOf("image/png")) },
                        modifier = Modifier.weight(1f),
                        enabled = !receiptBusy,
                    ) { Text(if (receiptBusy) "正在校验…" else "导入 PNG 凭证校验") }
                }
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("搜索报价单或项目集") },
                    singleLine = true,
                )
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val filteredProjectSets = projectSets.filter { set ->
                        search.isBlank() || set.name.contains(search, true) || set.id.contains(search, true) || set.note.contains(search, true)
                    }
                    items(filteredProjectSets, key = { it.id }) { set ->
                        QuoteProjectSetCard(
                            projectSet = set,
                            quoteCount = quotes.count { it.groupId == set.id },
                            onClick = { selectedProjectId = set.id; page = QuoteWorkspacePage.Project },
                        )
                    }
                    val filteredQuotes = quotes.filter { quote ->
                        quote.groupId.isBlank() && (search.isBlank() || quote.id.contains(search, true) || quote.note.contains(search, true) || quote.material.contains(search, true))
                    }
                    if (filteredQuotes.isEmpty() && search.isNotBlank()) {
                        item { Text("没有找到匹配的报价单。", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
                    }
                    items(filteredQuotes, key = { it.id }) { quote ->
                        QuoteRecordCard(
                            quote = quote,
                            projectName = projectSets.firstOrNull { it.id == quote.groupId }?.name,
                            projectSets = projectSets,
                            onClick = { openQuote(quote, QuoteWorkspacePage.Storage) },
                            onMoveToProject = { projectId ->
                                quotes = quotes.map { if (it.id == quote.id) it.copy(groupId = projectId) else it }
                                persist()
                            },
                        )
                    }
                }
            }

            QuoteWorkspacePage.Project -> {
                val currentProject = projectSets.firstOrNull { it.id == selectedProjectId }
                if (currentProject == null) {
                    Text("项目集不存在或已删除。")
                    TextButton(onClick = { page = QuoteWorkspacePage.Storage }) { Text("返回存储箱") }
                } else {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("项目集详情", style = MaterialTheme.typography.titleLarge)
                            Text(currentProject.name, style = MaterialTheme.typography.titleMedium)
                            Text(currentProject.id, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (currentProject.readOnly) Text("只读", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        }
                        TextButton(onClick = { page = QuoteWorkspacePage.Storage }) { Text("返回") }
                    }
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("项目备注", style = MaterialTheme.typography.labelLarge)
                            if (currentProject.note.isNotBlank()) Text(currentProject.note, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            editingProjectId = currentProject.id
                            projectNameDraft = currentProject.name
                            projectNoteDraft = currentProject.note
                            showCreateProjectDialog = true
                        }, modifier = Modifier.weight(1f), enabled = !currentProject.readOnly) { Text("编辑项目集") }
                        OutlinedButton(onClick = { showAddQuotesDialog = true }, modifier = Modifier.weight(1f), enabled = !currentProject.readOnly) { Text("添加报价单") }
                    }
                    if (!currentProject.readOnly) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton(onClick = {
                                projectSets = projectSets.map { if (it.id == currentProject.id) it.copy(readOnly = true) else it }
                                persist()
                            }) { Text("设为只读") }
                        }
                    }
                    val projectQuotes = quotes.filter { it.groupId == currentProject.id }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                requestReceipt(
                                    "${safeExportName(currentProject.name)}-合并报价凭证.png",
                                    projectQuotes,
                                    currentProject,
                                )
                            },
                            modifier = Modifier.weight(1f),
                            enabled = projectQuotes.isNotEmpty() && !receiptBusy,
                        ) { Text(if (receiptBusy) "正在生成…" else "导出合并报价单 PNG") }
                        TextButton(onClick = { showDeleteProjectConfirm = true }, modifier = Modifier.weight(1f), enabled = !currentProject.readOnly) { Text("删除项目集") }
                    }
                    LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(projectQuotes, key = { it.id }) { quote ->
                            QuoteRecordCard(
                                quote = quote,
                                projectName = currentProject.name,
                                projectSets = projectSets,
                                onClick = { openQuote(quote, QuoteWorkspacePage.Project) },
                                onMoveToProject = { projectId ->
                                    if (!currentProject.readOnly) { quotes = quotes.map { if (it.id == quote.id) it.copy(groupId = projectId) else it }; persist() }
                                },
                                canMove = !currentProject.readOnly,
                            )
                        }
                    }
                }
            }

            QuoteWorkspacePage.Detail -> {
                if (selectedQuote == null) {
                    Text("报价单不存在或已删除。")
                    TextButton(onClick = { page = detailReturnPage }) { Text("返回") }
                } else {
                    val quote = selectedQuote
                    val quoteProject = projectSets.firstOrNull { it.id == quote.groupId }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("报价单详情", style = MaterialTheme.typography.titleLarge)
                            Text(quote.id, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        TextButton(onClick = { page = detailReturnPage }) { Text("返回") }
                    }
                    LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        item {
                            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text(if (quote.status == "final") "只读" else "草稿", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                                        Text(quoteTimestamp(quote.createdAt), style = MaterialTheme.typography.bodySmall)
                                    }
                                    Text("总报价 ${money(quote.totalCents)}", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                                    if (quote.note.isNotBlank()) Text(quote.note)
                                }
                            }
                        }
                        item { QuoteDetailSection(title = "打印参数") {
                            QuoteDetailRow("耗材类型", quote.material)
                            QuoteDetailRow("耗材用量", "${quote.grams} g")
                            QuoteDetailRow("总打印时间", "${quote.hours} 小时")
                            QuoteDetailRow("打印盘数", quote.plates)
                            QuoteDetailRow("多色打印", if (quote.multicolor) "是" else "否")
                        } }
                        item { QuoteDetailSection(title = "费用明细") {
                            if (quote.breakdownAvailable) {
                                QuoteDetailRow("材料成本", money(quote.materialCents))
                                QuoteDetailRow("电费", money(quote.electricityCents))
                                QuoteDetailRow("设备折旧", money(quote.depreciationCents))
                                QuoteDetailRow("多色损耗及附加", money(quote.multicolorCents))
                                QuoteDetailRow("加价后生产费用", money(quote.markedUpCents))
                                QuoteDetailRow("服务费", money(quote.serviceCents))
                                QuoteDetailRow("运费", money(quote.receiptShippingCents()))
                                QuoteDetailRow("其他费用", money(quote.receiptOtherCents()))
                            }
                            Divider()
                            QuoteDetailRow("合计", money(quote.totalCents), emphasized = true)
                            QuoteDetailRow("自定义附加项", quoteExtrasSummary(quote.extras))
                        } }
                        item { QuoteDetailSection(title = "项目归档") {
                            QuoteDetailRow("项目集", quoteProject?.name ?: "未归档")
                            if (quoteProject?.note?.isNotBlank() == true) QuoteDetailRow("项目备注", quoteProject.note)
                        } }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { requestReceipt("${safeExportName(quote.id)}.png", listOf(quote), quoteProject) },
                            modifier = Modifier.weight(1f),
                            enabled = !receiptBusy,
                        ) { Text(if (receiptBusy) "正在生成…" else "导出 PNG 凭证") }
                        if (quote.status != "final" && quoteProject?.readOnly != true) {
                            OutlinedButton(onClick = { editDraft(quote) }, modifier = Modifier.weight(1f)) { Text("编辑草稿") }
                            Button(onClick = {
                                quotes = quotes.map { if (it.id == quote.id) it.copy(status = "final") else it }
                                persist()
                            }, modifier = Modifier.weight(1f)) { Text("固化为只读") }
                        }
                    }
                    if (quoteProject?.readOnly != true) TextButton(onClick = {
                        quotes = quotes.filterNot { it.id == quote.id }
                        persist()
                        page = detailReturnPage
                        selectedQuoteId = ""
                    }, modifier = Modifier.align(Alignment.End)) { Text("删除报价单") }
                }
            }
        }
    }

    if (showCreateProjectDialog) {
        AlertDialog(
            onDismissRequest = { showCreateProjectDialog = false },
            title = { Text(if (editingProjectId == null) "新建项目集" else "编辑项目集") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(projectNameDraft, { projectNameDraft = it }, label = { Text("项目集名称") }, singleLine = true)
                    OutlinedTextField(projectNoteDraft, { projectNoteDraft = it }, label = { Text("项目备注") }, minLines = 3)
                }
            },
            confirmButton = {
                TextButton(enabled = projectNameDraft.isNotBlank(), onClick = {
                    val editingId = editingProjectId
                    projectSets = if (editingId == null) {
                        listOf(QuoteProjectSet(newQuoteProjectSetId(), projectNameDraft.trim(), projectNoteDraft.trim(), System.currentTimeMillis())) + projectSets
                    } else {
                        projectSets.map { if (it.id == editingId) it.copy(name = projectNameDraft.trim(), note = projectNoteDraft.trim()) else it }
                    }
                    persist()
                    showCreateProjectDialog = false
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { showCreateProjectDialog = false }) { Text("取消") } },
        )
    }

    if (showDeleteProjectConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteProjectConfirm = false },
            title = { Text("删除项目集？") },
            text = { Text("删除项目集不会删除其中的报价单；这些报价单将变为未归档状态。") },
            confirmButton = {
                TextButton(onClick = {
                    projectSets = projectSets.filterNot { it.id == selectedProjectId }
                    quotes = quotes.map { if (it.groupId == selectedProjectId) it.copy(groupId = "") else it }
                    persist()
                    showDeleteProjectConfirm = false
                    page = QuoteWorkspacePage.Storage
                    selectedProjectId = ""
                }) { Text("删除项目集") }
            },
            dismissButton = { TextButton(onClick = { showDeleteProjectConfirm = false }) { Text("取消") } },
        )
    }

    if (showAddQuotesDialog) {
        val currentGroupId = selectedProjectId
        val movableQuotes = quotes.filter { it.groupId != currentGroupId }
        AlertDialog(
            onDismissRequest = { showAddQuotesDialog = false },
            title = { Text("添加报价单到项目集") },
            text = {
                if (movableQuotes.isEmpty()) {
                    Text("没有可添加的报价单。")
                } else {
                    LazyColumn(Modifier.heightIn(max = 360.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(movableQuotes, key = { it.id }) { quote ->
                            TextButton(
                                onClick = {
                                    quotes = quotes.map { if (it.id == quote.id) it.copy(groupId = currentGroupId) else it }
                                    persist()
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(Modifier.fillMaxWidth()) {
                                    Text(quote.id, fontWeight = FontWeight.Medium)
                                    Text("${quote.note.ifBlank { quote.material }} · ${money(quote.totalCents)}", style = MaterialTheme.typography.bodySmall)
                                    Text("当前归档：${projectSets.firstOrNull { it.id == quote.groupId }?.name ?: "未归档"}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showAddQuotesDialog = false }) { Text("完成") } },
        )
    }

    verificationResult?.let { result ->
        val title = when (result.status) {
            QuoteReceiptVerificationStatus.VALID -> "报价凭证有效"
            QuoteReceiptVerificationStatus.TAMPERED -> "报价凭证校验失败"
            QuoteReceiptVerificationStatus.NOT_A_RECEIPT -> "未识别报价凭证"
            QuoteReceiptVerificationStatus.KEY_UNAVAILABLE -> "无法验证签名"
            QuoteReceiptVerificationStatus.INVALID_IMAGE -> "图片无法校验"
        }
        AlertDialog(
            onDismissRequest = { verificationResult = null },
            title = { Text(title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(result.message)
                    if (result.projectName.isNotBlank()) Text("项目集：${result.projectName}")
                    if (result.projectId.isNotBlank()) Text("项目集编号：${result.projectId}")
                    if (result.quoteIds.isNotEmpty()) {
                        Text("报价单编号")
                        Text(result.quoteIds.joinToString("\n"), style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { verificationResult = null }) { Text("关闭") } },
        )
    }
}

@Composable
private fun QuoteProjectSetCard(
    projectSet: QuoteProjectSet,
    quoteCount: Int,
    onClick: () -> Unit,
) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("📁", style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(projectSet.name, fontWeight = FontWeight.SemiBold)
                Text(projectSet.id, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (projectSet.note.isNotBlank()) Text(projectSet.note, maxLines = 2, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Column(horizontalAlignment = Alignment.End) {
                if (projectSet.readOnly) Text("只读", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                Text("$quoteCount 单", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
private fun QuoteRecordCard(
    quote: StoredQuote,
    projectName: String?,
    projectSets: List<QuoteProjectSet>,
    onClick: () -> Unit,
    onMoveToProject: (String) -> Unit,
    canMove: Boolean = true,
) {
    var menuExpanded by remember(quote.id) { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(quote.id, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                Text(if (quote.status == "final") "只读" else "草稿", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
            }
            if (quote.note.isNotBlank()) Text(quote.note, maxLines = 2, style = MaterialTheme.typography.bodyMedium)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("${quote.material} · ${quote.grams}g · ${money(quote.totalCents)}", style = MaterialTheme.typography.bodySmall)
                Box {
                    if (canMove) TextButton(onClick = { menuExpanded = true }) { Text("归档") }
                    DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                        DropdownMenuItem(text = { Text("未归档") }, onClick = { onMoveToProject(""); menuExpanded = false })
                        projectSets.filterNot { it.readOnly }.forEach { set ->
                            DropdownMenuItem(text = { Text(set.name) }, onClick = { onMoveToProject(set.id); menuExpanded = false })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuoteDetailSection(title: String, content: @Composable () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}

@Composable
private fun QuoteDetailRow(label: String, value: String, emphasized: Boolean = false) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(12.dp))
        Text(value, style = if (emphasized) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium, fontWeight = if (emphasized) FontWeight.Bold else FontWeight.Normal)
    }
}

private fun buildQuoteReceiptDocument(quotes: List<StoredQuote>, projectSet: QuoteProjectSet?): JSONObject {
    require(quotes.isNotEmpty()) { "没有可导出的报价单。" }
    val orderedQuotes = quotes.sortedWith(compareBy<StoredQuote> { it.createdAt }.thenBy { it.id })
    val quoteArray = JSONArray()
    orderedQuotes.forEach { quote ->
        quoteArray.put(JSONObject().apply {
            put("id", quote.id)
            put("note", quote.note)
            put("status", quote.status)
            put("material", quote.material)
            put("grams", quote.grams)
            put("hours", quote.hours)
            put("multicolor", quote.multicolor)
            put("plates", quote.plates)
            put("printerModel", quote.printerModel)
            put("nozzleMultiplier", quote.nozzleMultiplier)
            put("timeMultiplier", quote.timeMultiplier)
            put("shipping", quote.shipping)
            put("extras", JSONArray().also { array ->
                quote.extras.forEach { array.put(JSONObject().put("title", it.title).put("amount", it.amount)) }
            })
            put("materialCents", quote.materialCents)
            put("electricityCents", quote.electricityCents)
            put("depreciationCents", quote.depreciationCents)
            put("multicolorCents", quote.multicolorCents)
            put("markedUpCents", quote.markedUpCents)
            put("serviceCents", quote.serviceCents)
            put("shippingCents", quote.shippingCents)
            put("extraCents", quote.extraCents)
            put("total", quote.totalCents)
            put("breakdownAvailable", quote.breakdownAvailable)
            put("createdAt", quote.createdAt)
        })
    }
    val quoteIds = JSONArray().also { array -> orderedQuotes.forEach { array.put(it.id) } }
    return JSONObject().apply {
        put("schema", 1)
        put("kind", if (orderedQuotes.size > 1) "project-merged" else "single")
        put("generatedAt", System.currentTimeMillis())
        put("projectId", projectSet?.id.orEmpty())
        put("watermarkId", projectSet?.id?.takeIf { it.isNotBlank() } ?: orderedQuotes.singleOrNull()?.id.orEmpty())
        put("projectName", projectSet?.name.orEmpty())
        put("projectNote", projectSet?.note.orEmpty())
        put("quoteIds", quoteIds)
        put("quotes", quoteArray)
    }
}

private fun safeExportName(value: String): String = value
    .replace(Regex("[\\\\/:*?\"<>|]"), "_")
    .trim()
    .take(64)
    .ifBlank { "quote" }
