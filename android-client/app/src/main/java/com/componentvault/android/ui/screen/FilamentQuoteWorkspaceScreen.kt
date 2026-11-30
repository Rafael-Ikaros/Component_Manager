package com.componentvault.android.ui.screen

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

private data class QuoteExtra(val title: String, val amount: String)
private data class StoredQuote(
    val id: String, val note: String, val group: String, val material: String, val grams: String,
    val hours: String, val multicolor: Boolean, val plates: String, val shipping: String,
    val extras: List<QuoteExtra>, val totalCents: Long, val status: String, val createdAt: Long,
) {
    fun json() = JSONObject().apply {
        put("id", id); put("note", note); put("group", group); put("material", material); put("grams", grams)
        put("hours", hours); put("multicolor", multicolor); put("plates", plates); put("shipping", shipping)
        put("extras", JSONArray().also { a -> extras.forEach { a.put(JSONObject().put("title", it.title).put("amount", it.amount)) } })
        put("total", totalCents); put("status", status); put("createdAt", createdAt)
    }
    companion object {
        fun parse(j: JSONObject) = StoredQuote(
            j.optString("id"), j.optString("note"), j.optString("group"), j.optString("material"),
            j.optString("grams"), j.optString("hours"), j.optBoolean("multicolor"), j.optString("plates"),
            j.optString("shipping"), (0 until j.optJSONArray("extras").let { it?.length() ?: 0 }).mapNotNull { i ->
                j.optJSONArray("extras")?.optJSONObject(i)?.let { QuoteExtra(it.optString("title"), it.optString("amount")) }
            }, j.optLong("total"), j.optString("status", "draft"), j.optLong("createdAt")
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FilamentQuoteWorkspaceScreen(onOpenPricingSettings: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("filament_quote_calculator", Context.MODE_PRIVATE) }
    var config by remember { mutableStateOf(QuoteConfig.decode(prefs.getString("config", null))) }
    var materialPrices by remember { mutableStateOf((prefs.getString("material_prices", null) ?: "PLA Basic=0.067\nPETG Basic=0.067\nABS=0.067\nTPU=0.12").lineSequence().filter(String::isNotBlank).mapNotNull { line -> line.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0].trim() to it[1].trim() } }.toMap()) }
    val nozzleMultiplier = prefs.getString("nozzle_multiplier", "1.0")?.toDoubleOrNull() ?: 1.0
    val timeMultiplier = prefs.getString("time_multiplier", "1.0")?.toDoubleOrNull() ?: 1.0
    val defaultPrinter = prefs.getString("default_printer", "A1") ?: "A1"
    var materialMenu by remember { mutableStateOf(false) }
    var material by remember { mutableStateOf("PLA Basic") }
    var grams by remember { mutableStateOf("100") }
    var hours by remember { mutableStateOf("2") }
    var multicolor by remember { mutableStateOf(false) }
    var plates by remember { mutableStateOf("1") }
    var shipping by remember { mutableStateOf("0") }
    var extras by remember { mutableStateOf(listOf(QuoteExtra("", "0"))) }
    var note by remember { mutableStateOf("") }
    var group by remember { mutableStateOf("") }
    var search by remember { mutableStateOf("") }
    var showBox by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<StoredQuote?>(null) }
    var editingQuoteId by remember { mutableStateOf<String?>(null) }
    var groupFilter by remember { mutableStateOf("全部报价单集") }
    var groupMenu by remember { mutableStateOf(false) }
    var quotes by remember { mutableStateOf(loadQuotes(prefs.getString("quotes", null))) }
    val unitPrice = materialPrices[material]?.toDoubleOrNull() ?: config.fallbackMaterialPriceMilliYuanPerGram / 1000.0
    val result = remember(config, grams, unitPrice, hours, multicolor, plates, shipping, extras, nozzleMultiplier, timeMultiplier, defaultPrinter) {
        runCatching {
            val userShipping = (shipping.toBigDecimal() * java.math.BigDecimal(100)).toLong()
            require(userShipping >= 0) { "运费不能为负数。" }
            val customFees = extras.filter { it.title.isNotBlank() }.map { fee ->
                val cents = (fee.amount.toBigDecimal() * java.math.BigDecimal(100)).toLong()
                require(cents >= 0) { "附加费用不能为负数。" }
                QuoteFee(fee.title.trim(), FeeUnit.ORDER, cents, FeeTarget.QUOTE)
            }
            calculateSpoolQuote(config.copy(shippingCents = userShipping, otherFees = config.otherFees + customFees),
                grams.toDouble(), unitPrice * 1000.0, hours.toDouble(), defaultPrinter,
                if (multicolor) 2 else 1, plates.toInt(), nozzleMultiplier, timeMultiplier)
        }.getOrNull()
    }
    fun persist() { prefs.edit().putString("quotes", JSONArray().also { a -> quotes.forEach { a.put(it.json()) } }.toString()).apply() }
    fun store(status: String) {
        val r = result ?: return
        val q = StoredQuote(editingQuoteId ?: ("Q-${SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date())}-${UUID.randomUUID().toString().take(8).uppercase(Locale.ROOT)}"), note.trim(), group.trim(), material, grams, hours, multicolor,
            plates, shipping, extras, r.total, status, System.currentTimeMillis())
        quotes = if (editingQuoteId == null) listOf(q) + quotes else quotes.map { if (it.id == editingQuoteId) q else it }
        editingQuoteId = null; persist(); selected = q; showBox = true
    }
    Column(modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (showBox) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("报价单存储箱", style = MaterialTheme.typography.titleLarge)
                TextButton(onClick = { showBox = false; selected = null }) { Text("返回计算器") }
            }
            OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth(), label = { Text("搜索备注或报价单编号") }, singleLine = true)
            ExposedDropdownMenuBox(expanded = groupMenu, onExpandedChange = { groupMenu = it }) {
                OutlinedTextField(groupFilter, {}, Modifier.menuAnchor().fillMaxWidth(), readOnly = true,
                    label = { Text("报价单集") }, trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(groupMenu) })
                ExposedDropdownMenu(expanded = groupMenu, onDismissRequest = { groupMenu = false }) {
                    (listOf("全部报价单集") + quotes.map { it.group }.filter(String::isNotBlank).distinct()).forEach { set ->
                        DropdownMenuItem(text = { Text(set) }, onClick = { groupFilter = set; groupMenu = false })
                    }
                }
            }
            OutlinedButton(onClick = {
                val chosen = groupFilter.takeUnless { it == "全部报价单集" }
                if (chosen != null) {
                    val rows = quotes.filter { it.group == chosen }
                    val csv = buildString {
                        appendLine("报价单编号,备注,耗材类型,耗材量(g),打印时间(h),多色,打印盘数,运费,总报价")
                        rows.forEach { q ->
                            val fields = listOf(
                                q.id,
                                q.note,
                                q.material,
                                q.grams,
                                q.hours,
                                q.multicolor.toString(),
                                q.plates,
                                q.shipping,
                                "%.2f".format(Locale.ROOT, q.totalCents / 100.0),
                            )
                            appendLine(fields.joinToString(",") { value -> "\"${value.replace("\"", "\"\"")}\"" })
                        }
                    }
                    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/csv; charset=utf-8").putExtra(Intent.EXTRA_TEXT, csv), "导出报价单集"))
                }
            }, enabled = groupFilter != "全部报价单集") { Text("合并导出当前报价单集") }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(quotes.filter { (groupFilter == "全部报价单集" || it.group == groupFilter) && (search.isBlank() || it.id.contains(search, true) || it.note.contains(search, true)) }) { q ->
                    Card(Modifier.fillMaxWidth().clickable {
                        if (q.status == "draft") {
                            editingQuoteId = q.id; note = q.note; group = q.group; material = q.material; grams = q.grams
                            hours = q.hours; multicolor = q.multicolor; plates = q.plates; shipping = q.shipping; extras = q.extras
                            showBox = false
                        } else selected = q
                    }) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("${q.id} · ${if (q.status == "final") "已固化·只读" else "草稿"}", style = MaterialTheme.typography.titleSmall)
                            Text(q.note.ifBlank { "无备注" }); Text("报价单集：${q.group.ifBlank { "未分组" }}")
                            Text("${q.material} · ${q.grams}g · ¥${"%.2f".format(Locale.ROOT, q.totalCents / 100.0)}")
                            Row { if (q.status != "final") TextButton(onClick = { quotes = quotes.map { if (it.id == q.id) it.copy(status = "final") else it }; persist() }) { Text("固化为只读") }; TextButton(onClick = { quotes = quotes.filterNot { it.id == q.id }; persist(); if (selected?.id == q.id) selected = null }) { Text("删除") } }
                        }
                    }
                }
            }
            selected?.let { q ->
                AlertDialog(onDismissRequest = { selected = null }, title = { Text("报价单 ${q.id}") },
                    text = { Text("${q.note}\n${q.material} · ${q.grams}g\n打印时间：${q.hours}h\n总报价：¥${"%.2f".format(Locale.ROOT, q.totalCents / 100.0)}\n状态：${if (q.status == "final") "固化只读" else "草稿可编辑"}") },
                    confirmButton = { TextButton(onClick = { selected = null }) { Text("关闭") } })
            }
        } else {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("报价输入", style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = { showBox = true }) { Text("报价单存储箱 (${quotes.size})") }
            }
            OutlinedButton(onClick = onOpenPricingSettings, Modifier.fillMaxWidth()) { Text("报价参数设置") }
            ExposedDropdownMenuBox(expanded = materialMenu, onExpandedChange = { materialMenu = it }) {
                OutlinedTextField(material, {}, Modifier.menuAnchor().fillMaxWidth(), readOnly = true,
                    label = { Text("使用耗材类型") }, trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(materialMenu) })
                ExposedDropdownMenu(expanded = materialMenu, onDismissRequest = { materialMenu = false }) {
                    materialPrices.keys.forEach { type -> DropdownMenuItem(text = { Text(type) }, onClick = { material = type; materialMenu = false }) }
                }
            }
            OutlinedTextField(grams, { grams = it }, Modifier.fillMaxWidth(), label = { Text("使用耗材量（g）") }, singleLine = true)
            OutlinedTextField(hours, { hours = it }, Modifier.fillMaxWidth(), label = { Text("总打印时间（小时）") }, singleLine = true)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("是否多色打印"); Switch(multicolor, { multicolor = it }) }
            OutlinedTextField(plates, { plates = it }, Modifier.fillMaxWidth(), label = { Text("打印盘数") }, singleLine = true)
            OutlinedTextField(shipping, { shipping = it }, Modifier.fillMaxWidth(), label = { Text("运费（元，手动输入）") }, singleLine = true)
            Text("其他附加费用", style = MaterialTheme.typography.titleSmall)
            extras.forEachIndexed { index, fee ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(fee.title, { v -> extras = extras.toMutableList().also { it[index] = fee.copy(title = v) } }, Modifier.weight(1f), label = { Text("费用事项") }, singleLine = true)
                    OutlinedTextField(fee.amount, { v -> extras = extras.toMutableList().also { it[index] = fee.copy(amount = v) } }, Modifier.weight(1f), label = { Text("金额（元）") }, singleLine = true)
                    TextButton(onClick = { extras = extras.filterIndexed { i, _ -> i != index } }) { Text("移除") }
                }
            }
            TextButton(onClick = { extras = extras + QuoteExtra("", "0") }) { Text("添加费用事项") }
            OutlinedTextField(note, { note = it }, Modifier.fillMaxWidth(), label = { Text("报价单备注") }, minLines = 2)
            OutlinedTextField(group, { group = it }, Modifier.fillMaxWidth(), label = { Text("报价单集 / 项目名称") }, singleLine = true)
            result?.let { Text("建议报价：¥${"%.2f".format(Locale.ROOT, it.total / 100.0)}", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { store("draft") }, Modifier.weight(1f), enabled = result != null) { Text("${if (editingQuoteId == null) "存为草稿" else "更新草稿"}") }
                Button(onClick = { store("final") }, Modifier.weight(1f), enabled = result != null) { Text("固化存储") }
            }
            }
        }
    }
}

private fun loadQuotes(raw: String?): List<StoredQuote> = runCatching {
    val array = JSONArray(raw ?: "[]"); (0 until array.length()).mapNotNull { array.optJSONObject(it)?.let(StoredQuote::parse) }
}.getOrDefault(emptyList())
