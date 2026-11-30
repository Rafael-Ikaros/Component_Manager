package com.componentvault.android.ui.screen

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.roundToLong

internal enum class FeeUnit { ORDER, PLATE, SECOND }

private data class QuoteSettingField(
    val label: String,
    val value: String,
    val onValueChange: (String) -> Unit,
)
internal enum class FeeTarget { COST, QUOTE, BOTH }
internal data class QuoteFee(val name: String, val unit: FeeUnit, val cents: Long, val target: FeeTarget)
internal data class QuoteConfig(
    val electricityCentsPerKwh: Long = 100,
    val serviceCents: Long = 200,
    val shippingCents: Long = 0,
    val multicolorWaste: Double = 0.15,
    val multicolorSurchargeCents: Long = 0,
    val markup: Double = 2.0,
    val minimumOrderCents: Long = 0,
    val roundingCents: Long = 0,
    val fallbackMaterialPriceMilliYuanPerGram: Long = 67,
    val defaultPowerWatts: Int = 110,
    val defaultDepreciationCentsPerHour: Long = 50,
    val devicePowerWatts: Map<String, Int> = linkedMapOf(
        "A1" to 100, "A1 mini" to 80, "P1P" to 110, "P1S" to 120,
        "X1" to 140, "X1C" to 140, "X1E" to 150, "H2D" to 160,
    ),
    val otherFees: List<QuoteFee> = emptyList(),
) {
    fun power(model: String) = devicePowerWatts[model] ?: defaultPowerWatts

    fun encode(): String = JSONObject().apply {
        put("electricity", electricityCentsPerKwh); put("service", serviceCents); put("shipping", shippingCents)
        put("waste", multicolorWaste); put("multicolorFee", multicolorSurchargeCents); put("markup", markup)
        put("minimum", minimumOrderCents); put("rounding", roundingCents); put("material", fallbackMaterialPriceMilliYuanPerGram)
        put("power", defaultPowerWatts); put("depreciation", defaultDepreciationCentsPerHour)
        put("devicePower", JSONObject().apply { devicePowerWatts.forEach { (k, v) -> put(k, v) } })
        put("fees", JSONArray().apply { otherFees.forEach { fee -> put(JSONObject().put("name", fee.name).put("unit", fee.unit.name).put("cents", fee.cents).put("target", fee.target.name)) } })
    }.toString()

    companion object {
        fun decode(raw: String?): QuoteConfig {
            if (raw.isNullOrBlank()) return QuoteConfig()
            return runCatching {
                val j = JSONObject(raw)
                val defaults = QuoteConfig()
                val powersJson = j.optJSONObject("devicePower")
                val powers = if (powersJson == null) defaults.devicePowerWatts else buildMap {
                    powersJson.keys().forEach { key -> put(key, powersJson.optInt(key, defaults.defaultPowerWatts)) }
                }
                val feesJson = j.optJSONArray("fees") ?: JSONArray()
                val fees = (0 until feesJson.length()).mapNotNull { index ->
                    val row = feesJson.optJSONObject(index) ?: return@mapNotNull null
                    val unit = runCatching { FeeUnit.valueOf(row.optString("unit")) }.getOrNull() ?: return@mapNotNull null
                    val target = runCatching { FeeTarget.valueOf(row.optString("target")) }.getOrDefault(FeeTarget.QUOTE)
                    QuoteFee(row.optString("name"), unit, row.optLong("cents"), target)
                }
                QuoteConfig(
                    electricityCentsPerKwh = j.optLong("electricity", defaults.electricityCentsPerKwh),
                    serviceCents = j.optLong("service", defaults.serviceCents), shippingCents = j.optLong("shipping", defaults.shippingCents),
                    multicolorWaste = j.optDouble("waste", defaults.multicolorWaste), multicolorSurchargeCents = j.optLong("multicolorFee", defaults.multicolorSurchargeCents),
                    markup = j.optDouble("markup", defaults.markup), minimumOrderCents = j.optLong("minimum", defaults.minimumOrderCents),
                    roundingCents = j.optLong("rounding", defaults.roundingCents), fallbackMaterialPriceMilliYuanPerGram = j.optLong("material", defaults.fallbackMaterialPriceMilliYuanPerGram),
                    defaultPowerWatts = j.optInt("power", defaults.defaultPowerWatts), defaultDepreciationCentsPerHour = j.optLong("depreciation", defaults.defaultDepreciationCentsPerHour),
                    devicePowerWatts = powers, otherFees = fees,
                )
            }.getOrDefault(QuoteConfig())
        }
    }
}

internal data class QuoteResult(
    val material: Long, val electricity: Long, val depreciation: Long, val multicolor: Long,
    val markedUp: Long, val service: Long, val shipping: Long, val extra: Long, val total: Long,
)

/** Mirrors the reference project's material + electricity + depreciation + multicolor + fee quote formula. */
internal fun calculateSpoolQuote(
    config: QuoteConfig, grams: Double, pricePerGramMilliYuan: Double, hours: Double, model: String,
    colorCount: Int, plates: Int, nozzleMultiplier: Double, timeMultiplier: Double,
): QuoteResult {
    require(grams.isFinite() && pricePerGramMilliYuan.isFinite() && hours.isFinite() &&
        nozzleMultiplier.isFinite() && timeMultiplier.isFinite()) { "输入必须为有效有限数值。" }
    require(grams >= 0 && pricePerGramMilliYuan >= 0 && hours >= 0) { "重量、单价和打印时间不能为负数。" }
    require(colorCount >= 1 && plates >= 1 && nozzleMultiplier > 0 && timeMultiplier > 0) {
        "颜色数、打印盘数和倍率必须大于零。"
    }
    val material = grams * pricePerGramMilliYuan / 10.0
    val seconds = hours * 3600.0
    val factor = nozzleMultiplier * timeMultiplier
    val electricity = config.power(model) / 1000.0 * hours * config.electricityCentsPerKwh * factor
    val depreciation = hours * config.defaultDepreciationCentsPerHour * factor
    val multicolor = if (colorCount > 1) material * config.multicolorWaste + config.multicolorSurchargeCents else 0.0
    val production = material + electricity + depreciation + multicolor
    val marked = production * config.markup
    val extra = config.otherFees.filter { it.target == FeeTarget.QUOTE || it.target == FeeTarget.BOTH }.sumOf { fee ->
        when (fee.unit) {
            FeeUnit.ORDER -> fee.cents.toDouble()
            FeeUnit.PLATE -> fee.cents.toDouble() * plates.coerceAtLeast(1)
            FeeUnit.SECOND -> fee.cents.toDouble() * seconds
        }
    }
    var total = marked + config.serviceCents + config.shippingCents + extra
    if (total < config.minimumOrderCents) total = config.minimumOrderCents.toDouble()
    // The reference implementation rounds the raw cents to the nearest integer
    // first, then applies an optional upward rounding step.
    val rounded = total.roundToLong().let { value ->
        val step = config.roundingCents
        if (step <= 0) value else ceil(value.toDouble() / step).toLong() * step
    }
    fun cents(v: Double) = v.takeIf { it.isFinite() }?.roundToLong() ?: 0L
    return QuoteResult(cents(material), cents(electricity), cents(depreciation), cents(multicolor), cents(marked), config.serviceCents, config.shippingCents, cents(extra), rounded)
}

@Composable
internal fun FilamentQuoteCalculatorDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("filament_quote_calculator", Context.MODE_PRIVATE) }
    var config by remember { mutableStateOf(QuoteConfig.decode(prefs.getString("config", null))) }
    var settingsVisible by remember { mutableStateOf(false) }
    var grams by remember { mutableStateOf("100") }
    var price by remember { mutableStateOf((config.fallbackMaterialPriceMilliYuanPerGram / 1000.0).toString()) }
    var hours by remember { mutableStateOf("2") }
    var model by remember { mutableStateOf("其他机型") }
    var colorCount by remember { mutableStateOf("1") }
    var plates by remember { mutableStateOf("1") }
    var nozzleFactor by remember { mutableStateOf("1.0") }
    var timeFactor by remember { mutableStateOf("1.0") }
    var modelMenu by remember { mutableStateOf(false) }
    val result = remember(config, grams, price, hours, model, colorCount, plates, nozzleFactor, timeFactor) {
        runCatching {
            calculateSpoolQuote(
                config, grams.toDouble(), price.toDouble() * 1000.0, hours.toDouble(), model,
                colorCount.toInt(), plates.toInt(), nozzleFactor.toDouble(), timeFactor.toDouble(),
            )
        }.getOrNull()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("3D 打印报价计算器") },
        text = {
            Column(Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(grams, { grams = it }, label = { Text("耗材重量（g）") }, modifier = Modifier.weight(1f), singleLine = true)
                    OutlinedTextField(price, { price = it }, label = { Text("材料单价（元/g）") }, modifier = Modifier.weight(1f), singleLine = true)
                }
                OutlinedTextField(hours, { hours = it }, label = { Text("预计打印时间（小时）") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) {
                        OutlinedButton(onClick = { modelMenu = true }, modifier = Modifier.fillMaxWidth()) { Text("打印机：$model") }
                        DropdownMenu(expanded = modelMenu, onDismissRequest = { modelMenu = false }) {
                            (config.devicePowerWatts.keys.toList() + "其他机型").forEach { choice ->
                                DropdownMenuItem(text = { Text(choice) }, onClick = { model = choice; modelMenu = false })
                            }
                        }
                    }
                    OutlinedTextField(colorCount, { colorCount = it }, label = { Text("颜色数") }, modifier = Modifier.weight(1f), singleLine = true)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(plates, { plates = it }, label = { Text("打印盘数") }, modifier = Modifier.weight(1f), singleLine = true)
                    OutlinedTextField(nozzleFactor, { nozzleFactor = it }, label = { Text("喷嘴倍率") }, modifier = Modifier.weight(1f), singleLine = true)
                    OutlinedTextField(timeFactor, { timeFactor = it }, label = { Text("时间倍率") }, modifier = Modifier.weight(1f), singleLine = true)
                }
                TextButton(onClick = { settingsVisible = true }) { Text("报价参数设置") }
                if (result == null) {
                    Text("请检查输入：数值必须有效且不能为负数。", color = MaterialTheme.colorScheme.error)
                } else {
                    Text("报价明细", style = MaterialTheme.typography.titleMedium)
                    QuoteLine("材料成本", result.material)
                    QuoteLine("电费", result.electricity)
                    QuoteLine("设备折旧", result.depreciation)
                    QuoteLine("多色损耗", result.multicolor)
                    QuoteLine("加价后生产费用", result.markedUp)
                    QuoteLine("服务费", result.service)
                    QuoteLine("运费", result.shipping)
                    QuoteLine("其他附加费用", result.extra)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("建议报价", style = MaterialTheme.typography.titleLarge)
                        Text(formatYuan(result.total), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
                    }
                    Text("机型功率 ${config.power(model)}W · 电价 ${formatYuan(config.electricityCentsPerKwh)}/kWh · 加价倍率 ${config.markup}x", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        confirmButton = { Button(onClick = onDismiss) { Text("完成") } },
    )
    if (settingsVisible) {
        FilamentQuoteSettingsDialog(
            current = config,
            onDismiss = { settingsVisible = false },
            onSave = { updated ->
                val previousDefault = config.fallbackMaterialPriceMilliYuanPerGram / 1000.0
                if (price.toDoubleOrNull() == previousDefault) {
                    price = (updated.fallbackMaterialPriceMilliYuanPerGram / 1000.0).toString()
                }
                config = updated
                prefs.edit().putString("config", updated.encode()).apply()
                settingsVisible = false
            },
        )
    }
}

@Composable
private fun QuoteLine(label: String, cents: Long) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Text(formatYuan(cents), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun FilamentQuoteSettingsDialog(current: QuoteConfig, onDismiss: () -> Unit, onSave: (QuoteConfig) -> Unit) {
    var electricity by remember { mutableStateOf((current.electricityCentsPerKwh / 100.0).toString()) }
    var service by remember { mutableStateOf((current.serviceCents / 100.0).toString()) }
    var shipping by remember { mutableStateOf((current.shippingCents / 100.0).toString()) }
    var waste by remember { mutableStateOf((current.multicolorWaste * 100).toString()) }
    var multiFee by remember { mutableStateOf((current.multicolorSurchargeCents / 100.0).toString()) }
    var markup by remember { mutableStateOf(current.markup.toString()) }
    var minimum by remember { mutableStateOf((current.minimumOrderCents / 100.0).toString()) }
    var rounding by remember { mutableStateOf((current.roundingCents / 100.0).toString()) }
    var material by remember { mutableStateOf((current.fallbackMaterialPriceMilliYuanPerGram / 1000.0).toString()) }
    var power by remember { mutableStateOf(current.defaultPowerWatts.toString()) }
    var depreciation by remember { mutableStateOf((current.defaultDepreciationCentsPerHour / 100.0).toString()) }
    var fees by remember { mutableStateOf(current.otherFees.joinToString("\n") { "${it.name}|${it.cents / 100.0}|${it.unit.name}|${it.target.name}" }) }
    var error by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("报价参数设置") },
        text = {
            Column(Modifier.heightIn(max = 580.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Text("金额按人民币元输入，系统内部使用分。每行附加费用格式：名称|金额(元)|ORDER/PLATE/SECOND|QUOTE/COST/BOTH。", style = MaterialTheme.typography.bodySmall)
                listOf(
                    QuoteSettingField("电价（元/kWh）", electricity) { electricity = it },
                    QuoteSettingField("服务费（元/单）", service) { service = it },
                    QuoteSettingField("运费（元/单）", shipping) { shipping = it },
                    QuoteSettingField("多色材料损耗（%）", waste) { waste = it },
                    QuoteSettingField("多色固定附加费（元）", multiFee) { multiFee = it },
                    QuoteSettingField("报价加价倍率", markup) { markup = it },
                    QuoteSettingField("最低订单价（元）", minimum) { minimum = it },
                    QuoteSettingField("取整步长（元，0=不取整）", rounding) { rounding = it },
                    QuoteSettingField("默认材料价格（元/g）", material) { material = it },
                    QuoteSettingField("默认功率（W）", power) { power = it },
                    QuoteSettingField("默认折旧（元/h）", depreciation) { depreciation = it },
                ).forEach { field ->
                    OutlinedTextField(
                        value = field.value,
                        onValueChange = field.onValueChange,
                        label = { Text(field.label) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )
                }
                OutlinedTextField(fees, { fees = it }, label = { Text("其他附加费用（每行一项）") }, modifier = Modifier.fillMaxWidth(), minLines = 3)
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            Button(onClick = {
                runCatching {
                    fun cents(raw: String) = (raw.toBigDecimal() * BigDecimal(100)).setScale(0, RoundingMode.HALF_UP).longValueExact()
                    val feeRows = fees.lineSequence().filter(String::isNotBlank).map { line ->
                        val parts = line.split('|')
                        require(parts.size == 4) { "附加费用格式不正确：$line" }
                        QuoteFee(parts[0].trim(), FeeUnit.valueOf(parts[2].trim().uppercase(Locale.ROOT)), cents(parts[1].trim()), FeeTarget.valueOf(parts[3].trim().uppercase(Locale.ROOT)))
                    }.toList()
                    val materialMilliYuan = (material.toBigDecimal() * BigDecimal(1000)).setScale(0, RoundingMode.HALF_UP).longValueExact()
                    val newConfig = current.copy(
                        electricityCentsPerKwh = cents(electricity), serviceCents = cents(service), shippingCents = cents(shipping),
                        multicolorWaste = waste.toDouble() / 100.0, multicolorSurchargeCents = cents(multiFee), markup = markup.toDouble(),
                        minimumOrderCents = cents(minimum), roundingCents = cents(rounding), fallbackMaterialPriceMilliYuanPerGram = materialMilliYuan,
                        defaultPowerWatts = power.toInt(), defaultDepreciationCentsPerHour = cents(depreciation), otherFees = feeRows,
                    )
                    require(newConfig.electricityCentsPerKwh >= 0 && newConfig.serviceCents >= 0 && newConfig.shippingCents >= 0 &&
                        newConfig.multicolorWaste >= 0 && newConfig.markup > 0 && newConfig.minimumOrderCents >= 0 &&
                        newConfig.roundingCents >= 0 && newConfig.defaultPowerWatts > 0 && newConfig.defaultDepreciationCentsPerHour >= 0 &&
                        newConfig.fallbackMaterialPriceMilliYuanPerGram >= 0 && newConfig.otherFees.all { it.cents >= 0 && it.name.isNotBlank() })
                    onSave(newConfig)
                }.onFailure { error = it.message ?: "配置无效。" }
            }) { Text("保存参数") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

private fun formatYuan(cents: Long): String = "¥" + String.format(Locale.ROOT, "%.2f", cents / 100.0)
