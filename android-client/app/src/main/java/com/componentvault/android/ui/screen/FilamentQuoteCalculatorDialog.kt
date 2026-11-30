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
internal fun FilamentQuotePricingSettingsPane() {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("filament_quote_calculator", Context.MODE_PRIVATE) }
    var config by remember { mutableStateOf(QuoteConfig.decode(prefs.getString("config", null))) }
    var defaultNozzle by remember { mutableStateOf(prefs.getString("nozzle_multiplier", "1.0") ?: "1.0") }
    var defaultPrinter by remember { mutableStateOf(prefs.getString("default_printer", "A1") ?: "A1") }
    var defaultTime by remember { mutableStateOf(prefs.getString("time_multiplier", "1.0") ?: "1.0") }
    var prices by remember { mutableStateOf(prefs.getString("material_prices", "PLA Basic=0.067\nPETG Basic=0.067\nABS=0.067\nTPU=0.12") ?: "") }
    var powers by remember { mutableStateOf(config.devicePowerWatts.entries.joinToString("\n") { "${it.key}=${it.value}" }) }
    var electricity by remember { mutableStateOf((config.electricityCentsPerKwh / 100.0).toString()) }
    var service by remember { mutableStateOf((config.serviceCents / 100.0).toString()) }
    var depreciation by remember { mutableStateOf((config.defaultDepreciationCentsPerHour / 100.0).toString()) }
    var markup by remember { mutableStateOf(config.markup.toString()) }
    var waste by remember { mutableStateOf((config.multicolorWaste * 100).toString()) }
    var multiFee by remember { mutableStateOf((config.multicolorSurchargeCents / 100.0).toString()) }
    var minimum by remember { mutableStateOf((config.minimumOrderCents / 100.0).toString()) }
    var rounding by remember { mutableStateOf((config.roundingCents / 100.0).toString()) }
    var feeRows by remember { mutableStateOf(config.otherFees.joinToString("\n") { "${it.name}|${it.cents / 100.0}|${it.unit.name}|${it.target.name}" }) }
    var materialDefault by remember { mutableStateOf((config.fallbackMaterialPriceMilliYuanPerGram / 1000.0).toString()) }
    var error by remember { mutableStateOf("") }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("材料单价", style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(prices, { prices = it }, Modifier.fillMaxWidth(), label = { Text("每行：材料类型=元/g") }, minLines = 4)
        Text("打印机与倍率", style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(powers, { powers = it }, Modifier.fillMaxWidth(), label = { Text("打印机功率，每行：型号=W") }, minLines = 4)
        OutlinedTextField(defaultPrinter, { defaultPrinter = it }, Modifier.fillMaxWidth(), label = { Text("默认打印机型号") }, singleLine = true)
        OutlinedTextField(defaultNozzle, { defaultNozzle = it }, Modifier.fillMaxWidth(), label = { Text("默认喷嘴倍率") }, singleLine = true)
        OutlinedTextField(defaultTime, { defaultTime = it }, Modifier.fillMaxWidth(), label = { Text("默认时间倍率") }, singleLine = true)
        Text("报价参数", style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(electricity, { electricity = it }, Modifier.fillMaxWidth(), label = { Text("电价（元/kWh）") }, singleLine = true)
        OutlinedTextField(service, { service = it }, Modifier.fillMaxWidth(), label = { Text("服务费（元/单）") }, singleLine = true)
        OutlinedTextField(depreciation, { depreciation = it }, Modifier.fillMaxWidth(), label = { Text("设备折旧（元/h）") }, singleLine = true)
        OutlinedTextField(markup, { markup = it }, Modifier.fillMaxWidth(), label = { Text("报价加价倍率") }, singleLine = true)
        OutlinedTextField(waste, { waste = it }, Modifier.fillMaxWidth(), label = { Text("多色材料损耗（%）") }, singleLine = true)
        OutlinedTextField(multiFee, { multiFee = it }, Modifier.fillMaxWidth(), label = { Text("多色固定费用（元）") }, singleLine = true)
        OutlinedTextField(minimum, { minimum = it }, Modifier.fillMaxWidth(), label = { Text("最低订单价（元）") }, singleLine = true)
        OutlinedTextField(rounding, { rounding = it }, Modifier.fillMaxWidth(), label = { Text("报价取整步长（元，0=不取整）") }, singleLine = true)
        OutlinedTextField(feeRows, { feeRows = it }, Modifier.fillMaxWidth(), label = { Text("预设附加费用：名称|金额|ORDER/PLATE/SECOND|QUOTE/COST/BOTH") }, minLines = 3)
        OutlinedTextField(materialDefault, { materialDefault = it }, Modifier.fillMaxWidth(), label = { Text("未配置材料默认单价（元/g）") }, singleLine = true)
        if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
        Button(onClick = {
            runCatching {
                val newPowers = powers.lineSequence().filter(String::isNotBlank).associate { line ->
                    val p = line.split('='); require(p.size == 2 && p[0].isNotBlank()); p[0].trim() to p[1].trim().toInt().also { require(it > 0) }
                }
                val newPrices = prices.lineSequence().filter(String::isNotBlank).associate { line ->
                    val p = line.split('='); require(p.size == 2 && p[0].isNotBlank()); p[0].trim() to p[1].trim().toBigDecimal().also { require(it >= BigDecimal.ZERO) }.toPlainString()
                }
                val cents: (String) -> Long = { raw -> (raw.toBigDecimal() * BigDecimal(100)).toLong() }
                val newFees = feeRows.lineSequence().filter(String::isNotBlank).map { line ->
                    val p = line.split('|'); require(p.size == 4 && p[0].isNotBlank())
                    QuoteFee(p[0].trim(), FeeUnit.valueOf(p[2].trim().uppercase(Locale.ROOT)), cents(p[1].trim()), FeeTarget.valueOf(p[3].trim().uppercase(Locale.ROOT)))
                }.toList()
                val updated = config.copy(
                    electricityCentsPerKwh = cents(electricity), serviceCents = cents(service),
                    defaultDepreciationCentsPerHour = cents(depreciation), markup = markup.toDouble(),
                    multicolorWaste = waste.toDouble() / 100.0, multicolorSurchargeCents = cents(multiFee),
                    minimumOrderCents = cents(minimum), roundingCents = cents(rounding), otherFees = newFees,
                    fallbackMaterialPriceMilliYuanPerGram = (materialDefault.toBigDecimal() * BigDecimal(1000)).toLong(),
                    devicePowerWatts = newPowers,
                )
                require(updated.electricityCentsPerKwh >= 0 && updated.serviceCents >= 0 && updated.markup > 0 &&
                    updated.multicolorWaste >= 0 && updated.minimumOrderCents >= 0 && updated.roundingCents >= 0 &&
                    updated.otherFees.all { it.cents >= 0 })
                require(defaultNozzle.toDouble() > 0 && defaultTime.toDouble() > 0)
                prefs.edit().putString("config", updated.encode()).putString("default_printer", defaultPrinter)
                    .putString("nozzle_multiplier", defaultNozzle).putString("time_multiplier", defaultTime).putString("material_prices", newPrices.entries.joinToString("\n") { "${it.key}=${it.value}" }).apply()
                config = updated; error = "参数已保存。"
            }.onFailure { error = it.message ?: "参数格式错误。" }
        }, Modifier.fillMaxWidth()) { Text("保存报价参数") }
    }
}
