package com.componentvault.android.ui.screen

import com.componentvault.android.R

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

private fun quoteTimestamp(timestamp: Long, text: FeatureText): String = if (timestamp <= 0L) text.get(R.string.feature_unknown_time_213) else
    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(Date(timestamp))

private fun QuoteExtra.isShippingFee(): Boolean = title.trim().equals("运费", ignoreCase = true) ||
    title.trim().equals("手动运费", ignoreCase = true) ||
    title.trim().equals("Shipping", ignoreCase = true) || title.trim().equals("Manual shipping", ignoreCase = true)

private fun QuoteExtra.amountCentsOrZero(): Long = runCatching {
    (amount.toBigDecimal() * BigDecimal(100)).toLong()
}.getOrDefault(0L)

private fun StoredQuote.receiptShippingCents(): Long = shippingCents + extras.filter(QuoteExtra::isShippingFee).sumOf(QuoteExtra::amountCentsOrZero)

private fun StoredQuote.receiptOtherCents(): Long = (extraCents - extras.filter(QuoteExtra::isShippingFee).sumOf(QuoteExtra::amountCentsOrZero)).coerceAtLeast(0L)

private fun quoteExtrasSummary(extras: List<QuoteExtra>, text: FeatureText): String = extras
    .filter { it.title.isNotBlank() && !it.isShippingFee() }
    .joinToString(if (text.languageTag.startsWith("zh")) "；" else "; ") { text.get(R.string.feature_value_cny_value_216, it.title, it.amount) }
    .ifBlank { text.get(R.string.feature_none_217) }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FilamentQuoteWorkspaceScreen(modifier: Modifier = Modifier) {
    val text = rememberFeatureText()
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
                    val output = context.contentResolver.openOutputStream(uri, "wt") ?: error(text.get(R.string.feature_could_not_create_png_file_218))
                    output.use { stream ->
                        check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) { text.get(R.string.feature_png_encoding_failed_219) }
                    }
                }
            }.onSuccess {
                Toast.makeText(context, text.get(R.string.feature_png_quote_receipt_exported_220), Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(context, text.get(R.string.feature_export_failed_value_222, it.message ?: text.get(R.string.feature_could_not_write_file_221)), Toast.LENGTH_LONG).show()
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
                        val input = context.contentResolver.openInputStream(uri) ?: error(text.get(R.string.feature_could_not_read_selected_png_223))
                        QuoteReceiptPng.verifyPng(input, text)
                    }
                }.getOrElse {
                    QuoteReceiptVerification(
                        QuoteReceiptVerificationStatus.INVALID_IMAGE,
                        message = text.get(R.string.feature_receipt_verification_failed_value_225, it.message ?: text.get(R.string.feature_could_not_read_image_224)),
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
            Toast.makeText(context, text.get(R.string.feature_no_quotes_to_export_226), Toast.LENGTH_SHORT).show()
            return
        }
        receiptBusy = true
        scope.launch {
            runCatching {
                withContext(Dispatchers.Default) {
                    QuoteReceiptPng.createSigned(buildQuoteReceiptDocument(quotesToExport, projectSet, text).toString(), text)
                }
            }.onSuccess { bitmap ->
                pendingReceiptBitmap = bitmap
                receiptPicker.launch(fileName)
            }.onFailure { error ->
                receiptBusy = false
                Toast.makeText(context, text.get(R.string.feature_could_not_create_receipt_value_228, error.message ?: text.get(R.string.feature_unknown_error_227)), Toast.LENGTH_LONG).show()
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
            require(userShipping >= 0) { text.get(R.string.feature_shipping_must_not_be_negative_229) }
            val customFees = extras.filter { it.title.isNotBlank() }.map { fee ->
                val cents = (fee.amount.toBigDecimal() * BigDecimal(100)).toLong()
                require(cents >= 0) { text.get(R.string.feature_extra_fees_must_not_be_negative_230) }
                QuoteFee(fee.title.trim(), FeeUnit.ORDER, cents, FeeTarget.QUOTE)
            }
            calculateSpoolQuote(
                config.copy(shippingCents = userShipping, otherFees = config.otherFees + customFees),
                grams.toDouble(), price * 1000.0, hours.toDouble(), defaultPrinter,
                if (multicolor) 2 else 1, plates.toInt(), nozzleMultiplier, timeMultiplier, text,
            )
        } catch (error: Exception) {
            Toast.makeText(context, error.message ?: text.get(R.string.feature_invalid_quote_inputs_231), Toast.LENGTH_SHORT).show()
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
            require(userShipping >= 0) { text.get(R.string.feature_shipping_must_not_be_negative_229) }
            val customFees = extras.filter { it.title.isNotBlank() }.map { fee ->
                val cents = (fee.amount.toBigDecimal() * BigDecimal(100)).toLong()
                require(cents >= 0) { text.get(R.string.feature_extra_fees_must_not_be_negative_230) }
                QuoteFee(fee.title.trim(), FeeUnit.ORDER, cents, FeeTarget.QUOTE)
            }
            calculateSpoolQuote(
                config.copy(shippingCents = userShipping, otherFees = config.otherFees + customFees),
                grams.toDouble(), unitPrice * 1000.0, hours.toDouble(), defaultPrinter,
                if (multicolor) 2 else 1, plates.toInt(), nozzleMultiplier, timeMultiplier, text,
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
                    Text(text.get(R.string.feature_quote_inputs_232), style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = { page = QuoteWorkspacePage.Storage }) {
                        Text(text.get(R.string.feature_saved_quotes_value_233, quotes.size))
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
                            label = { Text(text.get(R.string.feature_material_type_234)) },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(materialMenu) },
                        )
                        ExposedDropdownMenu(expanded = materialMenu, onDismissRequest = { materialMenu = false }) {
                            materialPrices.keys.forEach { type ->
                                DropdownMenuItem(text = { Text(type) }, onClick = { material = type; materialMenu = false })
                            }
                        }
                    }
                    OutlinedTextField(grams, { grams = it }, Modifier.fillMaxWidth(), label = { Text(text.get(R.string.feature_filament_usage_g_235)) }, singleLine = true)
                    OutlinedTextField(hours, { hours = it }, Modifier.fillMaxWidth(), label = { Text(text.get(R.string.feature_total_print_time_hours_236)) }, singleLine = true)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(text.get(R.string.feature_multicolor_printing_237))
                        Switch(checked = multicolor, onCheckedChange = { multicolor = it })
                    }
                    OutlinedTextField(plates, { plates = it }, Modifier.fillMaxWidth(), label = { Text(text.get(R.string.feature_print_plates_238)) }, singleLine = true)
                    OutlinedTextField(shipping, { shipping = it }, Modifier.fillMaxWidth(), label = { Text(text.get(R.string.feature_shipping_cny_manual_239)) }, singleLine = true)
                    Text(text.get(R.string.feature_extra_fees_240), style = MaterialTheme.typography.titleSmall)
                    extras.forEachIndexed { index, fee ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = fee.title,
                                onValueChange = { value -> extras = extras.toMutableList().also { it[index] = fee.copy(title = value) } },
                                modifier = Modifier.weight(1f),
                                label = { Text(text.get(R.string.feature_fee_description_241)) }, singleLine = true,
                            )
                            OutlinedTextField(
                                value = fee.amount,
                                onValueChange = { value -> extras = extras.toMutableList().also { it[index] = fee.copy(amount = value) } },
                                modifier = Modifier.weight(0.8f),
                                label = { Text(text.get(R.string.feature_amount_cny_242)) }, singleLine = true,
                            )
                            TextButton(onClick = { extras = extras.filterIndexed { itemIndex, _ -> itemIndex != index } }) { Text(text.get(R.string.feature_remove_243)) }
                        }
                    }
                    TextButton(onClick = { extras = extras + QuoteExtra("", "0") }) { Text(text.get(R.string.feature_add_fee_244)) }
                    OutlinedTextField(note, { note = it }, Modifier.fillMaxWidth(), label = { Text(text.get(R.string.feature_quote_note_245)) }, minLines = 2)
                    calculatedResult?.let { result ->
                        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(text.get(R.string.feature_suggested_quote_246), style = MaterialTheme.typography.labelLarge)
                                Text(money(result.total), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSecondaryContainer)
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { storeQuote("draft") }, Modifier.weight(1f), enabled = calculatedResult != null) {
                        Text(if (editingQuoteId == null) text.get(R.string.feature_save_draft_247) else text.get(R.string.feature_update_draft_248))
                    }
                    Button(onClick = { storeQuote("final") }, Modifier.weight(1f), enabled = calculatedResult != null) {
                        Text(text.get(R.string.feature_finalize_and_save_249))
                    }
                }
            }

            QuoteWorkspacePage.Storage -> {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(text.get(R.string.feature_saved_quotes_250), style = MaterialTheme.typography.titleLarge)
                    }
                    TextButton(onClick = {
                        detailReturnPage = QuoteWorkspacePage.Storage
                        page = QuoteWorkspacePage.Calculator
                    }) { Text(text.get(R.string.feature_back_to_calculator_251)) }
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
                    ) { Text(text.get(R.string.feature_new_project_252)) }
                    OutlinedButton(
                        onClick = { receiptImporter.launch(arrayOf("image/png")) },
                        modifier = Modifier.weight(1f),
                        enabled = !receiptBusy,
                    ) { Text(if (receiptBusy) text.get(R.string.feature_verifying_253) else text.get(R.string.feature_import_png_to_verify_254)) }
                }
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(text.get(R.string.feature_search_quotes_or_projects_255)) },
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
                        item { Text(text.get(R.string.feature_no_matching_quotes_256), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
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
                    Text(text.get(R.string.feature_project_not_found_or_deleted_257))
                    TextButton(onClick = { page = QuoteWorkspacePage.Storage }) { Text(text.get(R.string.feature_back_to_saved_quotes_258)) }
                } else {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(text.get(R.string.feature_project_details_259), style = MaterialTheme.typography.titleLarge)
                            Text(currentProject.name, style = MaterialTheme.typography.titleMedium)
                            Text(currentProject.id, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (currentProject.readOnly) Text(text.get(R.string.feature_read_only_260), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        }
                        TextButton(onClick = { page = QuoteWorkspacePage.Storage }) { Text(text.get(R.string.feature_back_155)) }
                    }
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(text.get(R.string.feature_project_note_261), style = MaterialTheme.typography.labelLarge)
                            if (currentProject.note.isNotBlank()) Text(currentProject.note, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            editingProjectId = currentProject.id
                            projectNameDraft = currentProject.name
                            projectNoteDraft = currentProject.note
                            showCreateProjectDialog = true
                        }, modifier = Modifier.weight(1f), enabled = !currentProject.readOnly) { Text(text.get(R.string.feature_edit_project_262)) }
                        OutlinedButton(onClick = { showAddQuotesDialog = true }, modifier = Modifier.weight(1f), enabled = !currentProject.readOnly) { Text(text.get(R.string.feature_add_quotes_263)) }
                    }
                    if (!currentProject.readOnly) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton(onClick = {
                                projectSets = projectSets.map { if (it.id == currentProject.id) it.copy(readOnly = true) else it }
                                persist()
                            }) { Text(text.get(R.string.feature_make_read_only_264)) }
                        }
                    }
                    val projectQuotes = quotes.filter { it.groupId == currentProject.id }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                requestReceipt(
                                    text.get(R.string.feature_value_combined_quote_receipt_png_265, safeExportName(currentProject.name)),
                                    projectQuotes,
                                    currentProject,
                                )
                            },
                            modifier = Modifier.weight(1f),
                            enabled = projectQuotes.isNotEmpty() && !receiptBusy,
                        ) { Text(if (receiptBusy) text.get(R.string.feature_generating_266) else text.get(R.string.feature_export_combined_png_267)) }
                        TextButton(onClick = { showDeleteProjectConfirm = true }, modifier = Modifier.weight(1f), enabled = !currentProject.readOnly) { Text(text.get(R.string.feature_delete_project_268)) }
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
                    Text(text.get(R.string.feature_quote_not_found_or_deleted_269))
                    TextButton(onClick = { page = detailReturnPage }) { Text(text.get(R.string.feature_back_155)) }
                } else {
                    val quote = selectedQuote
                    val quoteProject = projectSets.firstOrNull { it.id == quote.groupId }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(text.get(R.string.feature_quote_details_270), style = MaterialTheme.typography.titleLarge)
                            Text(quote.id, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        TextButton(onClick = { page = detailReturnPage }) { Text(text.get(R.string.feature_back_155)) }
                    }
                    LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        item {
                            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text(if (quote.status == "final") text.get(R.string.feature_read_only_260) else text.get(R.string.feature_draft_271), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                                        Text(quoteTimestamp(quote.createdAt, text), style = MaterialTheme.typography.bodySmall)
                                    }
                                    Text(text.get(R.string.feature_total_quote_value_272, money(quote.totalCents)), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                                    if (quote.note.isNotBlank()) Text(quote.note)
                                }
                            }
                        }
                        item { QuoteDetailSection(title = text.get(R.string.feature_print_parameters_273)) {
                            QuoteDetailRow(text.get(R.string.feature_material_type_274), quote.material)
                            QuoteDetailRow(text.get(R.string.feature_filament_usage_275), "${quote.grams} g")
                            QuoteDetailRow(text.get(R.string.feature_total_print_time_276), text.get(R.string.feature_value_hours_277, quote.hours))
                            QuoteDetailRow(text.get(R.string.feature_print_plates_238), quote.plates)
                            QuoteDetailRow(text.get(R.string.feature_multicolor_printing_278), if (quote.multicolor) text.get(R.string.feature_yes_279) else text.get(R.string.feature_no_280))
                        } }
                        item { QuoteDetailSection(title = text.get(R.string.feature_cost_breakdown_281)) {
                            if (quote.breakdownAvailable) {
                                QuoteDetailRow(text.get(R.string.feature_material_cost_282), money(quote.materialCents))
                                QuoteDetailRow(text.get(R.string.feature_electricity_283), money(quote.electricityCents))
                                QuoteDetailRow(text.get(R.string.feature_depreciation_284), money(quote.depreciationCents))
                                QuoteDetailRow(text.get(R.string.feature_multicolor_waste_and_fees_285), money(quote.multicolorCents))
                                QuoteDetailRow(text.get(R.string.feature_production_price_after_markup_286), money(quote.markedUpCents))
                                QuoteDetailRow(text.get(R.string.feature_service_fee_287), money(quote.serviceCents))
                                QuoteDetailRow(text.get(R.string.feature_shipping_214), money(quote.receiptShippingCents()))
                                QuoteDetailRow(text.get(R.string.feature_other_fees_288), money(quote.receiptOtherCents()))
                            }
                            Divider()
                            QuoteDetailRow(text.get(R.string.feature_total_289), money(quote.totalCents), emphasized = true)
                            QuoteDetailRow(text.get(R.string.feature_custom_fees_290), quoteExtrasSummary(quote.extras, text))
                        } }
                        item { QuoteDetailSection(title = text.get(R.string.feature_project_filing_291)) {
                            QuoteDetailRow(text.get(R.string.feature_project_292), quoteProject?.name ?: text.get(R.string.feature_unfiled_293))
                            if (quoteProject?.note?.isNotBlank() == true) QuoteDetailRow(text.get(R.string.feature_project_note_261), quoteProject.note)
                        } }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { requestReceipt("${safeExportName(quote.id)}.png", listOf(quote), quoteProject) },
                            modifier = Modifier.weight(1f),
                            enabled = !receiptBusy,
                        ) { Text(if (receiptBusy) text.get(R.string.feature_generating_266) else text.get(R.string.feature_export_png_receipt_294)) }
                        if (quote.status != "final" && quoteProject?.readOnly != true) {
                            OutlinedButton(onClick = { editDraft(quote) }, modifier = Modifier.weight(1f)) { Text(text.get(R.string.feature_edit_draft_295)) }
                            Button(onClick = {
                                quotes = quotes.map { if (it.id == quote.id) it.copy(status = "final") else it }
                                persist()
                            }, modifier = Modifier.weight(1f)) { Text(text.get(R.string.feature_finalize_as_read_only_296)) }
                        }
                    }
                    if (quoteProject?.readOnly != true) TextButton(onClick = {
                        quotes = quotes.filterNot { it.id == quote.id }
                        persist()
                        page = detailReturnPage
                        selectedQuoteId = ""
                    }, modifier = Modifier.align(Alignment.End)) { Text(text.get(R.string.feature_delete_quote_297)) }
                }
            }
        }
    }

    if (showCreateProjectDialog) {
        AlertDialog(
            onDismissRequest = { showCreateProjectDialog = false },
            title = { Text(if (editingProjectId == null) text.get(R.string.feature_new_project_252) else text.get(R.string.feature_edit_project_262)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(projectNameDraft, { projectNameDraft = it }, label = { Text(text.get(R.string.feature_project_name_298)) }, singleLine = true)
                    OutlinedTextField(projectNoteDraft, { projectNoteDraft = it }, label = { Text(text.get(R.string.feature_project_note_261)) }, minLines = 3)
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
                }) { Text(text.get(R.string.feature_save_117)) }
            },
            dismissButton = { TextButton(onClick = { showCreateProjectDialog = false }) { Text(text.get(R.string.feature_cancel_119)) } },
        )
    }

    if (showDeleteProjectConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteProjectConfirm = false },
            title = { Text(text.get(R.string.feature_delete_project_299)) },
            text = { Text(text.get(R.string.feature_quotes_in_this_project_will_be_kept_and_become_unfiled_300)) },
            confirmButton = {
                TextButton(onClick = {
                    projectSets = projectSets.filterNot { it.id == selectedProjectId }
                    quotes = quotes.map { if (it.groupId == selectedProjectId) it.copy(groupId = "") else it }
                    persist()
                    showDeleteProjectConfirm = false
                    page = QuoteWorkspacePage.Storage
                    selectedProjectId = ""
                }) { Text(text.get(R.string.feature_delete_project_268)) }
            },
            dismissButton = { TextButton(onClick = { showDeleteProjectConfirm = false }) { Text(text.get(R.string.feature_cancel_119)) } },
        )
    }

    if (showAddQuotesDialog) {
        val currentGroupId = selectedProjectId
        val movableQuotes = quotes.filter { it.groupId != currentGroupId }
        AlertDialog(
            onDismissRequest = { showAddQuotesDialog = false },
            title = { Text(text.get(R.string.feature_add_quotes_to_project_301)) },
            text = {
                if (movableQuotes.isEmpty()) {
                    Text(text.get(R.string.feature_no_quotes_available_to_add_302))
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
                                    Text(text.get(R.string.feature_current_project_value_303, projectSets.firstOrNull { it.id == quote.groupId }?.name ?: text.get(R.string.feature_unfiled_293)), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showAddQuotesDialog = false }) { Text(text.get(R.string.feature_done_304)) } },
        )
    }

    verificationResult?.let { result ->
        val title = when (result.status) {
            QuoteReceiptVerificationStatus.VALID -> text.get(R.string.feature_valid_quote_receipt_305)
            QuoteReceiptVerificationStatus.TAMPERED -> text.get(R.string.feature_receipt_verification_failed_306)
            QuoteReceiptVerificationStatus.NOT_A_RECEIPT -> text.get(R.string.feature_not_a_quote_receipt_307)
            QuoteReceiptVerificationStatus.KEY_UNAVAILABLE -> text.get(R.string.feature_cannot_verify_signature_308)
            QuoteReceiptVerificationStatus.INVALID_IMAGE -> text.get(R.string.feature_cannot_verify_image_309)
        }
        AlertDialog(
            onDismissRequest = { verificationResult = null },
            title = { Text(title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(result.message)
                    if (result.projectName.isNotBlank()) Text(text.get(R.string.feature_project_value_310, result.projectName))
                    if (result.projectId.isNotBlank()) Text(text.get(R.string.feature_project_id_value_311, result.projectId))
                    if (result.quoteIds.isNotEmpty()) {
                        Text(text.get(R.string.feature_quote_ids_312))
                        Text(result.quoteIds.joinToString("\n"), style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { verificationResult = null }) { Text(text.get(R.string.feature_close_313)) } },
        )
    }
}

@Composable
private fun QuoteProjectSetCard(
    projectSet: QuoteProjectSet,
    quoteCount: Int,
    onClick: () -> Unit,
) {
    val text = rememberFeatureText()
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
                if (projectSet.readOnly) Text(text.get(R.string.feature_read_only_260), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                Text(text.get(R.string.feature_value_quotes_314, quoteCount), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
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
    val text = rememberFeatureText()
    var menuExpanded by remember(quote.id) { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(quote.id, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                Text(if (quote.status == "final") text.get(R.string.feature_read_only_260) else text.get(R.string.feature_draft_271), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
            }
            if (quote.note.isNotBlank()) Text(quote.note, maxLines = 2, style = MaterialTheme.typography.bodyMedium)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("${quote.material} · ${quote.grams}g · ${money(quote.totalCents)}", style = MaterialTheme.typography.bodySmall)
                Box {
                    if (canMove) TextButton(onClick = { menuExpanded = true }) { Text(text.get(R.string.feature_file_315)) }
                    DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                        DropdownMenuItem(text = { Text(text.get(R.string.feature_unfiled_293)) }, onClick = { onMoveToProject(""); menuExpanded = false })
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
    val text = rememberFeatureText()
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}

@Composable
private fun QuoteDetailRow(label: String, value: String, emphasized: Boolean = false) {
    val text = rememberFeatureText()
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(12.dp))
        Text(value, style = if (emphasized) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium, fontWeight = if (emphasized) FontWeight.Bold else FontWeight.Normal)
    }
}

private fun buildQuoteReceiptDocument(quotes: List<StoredQuote>, projectSet: QuoteProjectSet?, text: FeatureText): JSONObject {
    require(quotes.isNotEmpty()) { text.get(R.string.feature_no_quotes_to_export_226) }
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
        put("language", text.languageTag)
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
