package com.componentvault.android.model

import java.text.Normalizer
import java.util.Locale

internal object ImportComponentName {
    private val han = Regex("\\p{IsHan}+")
    private val number = """\d+(?:\.\d+)?"""
    internal val volts = """$number\s*[mMkK]?V(?:\s*[-~–]\s*$number\s*[mMkK]?V)?"""
    internal val amps = """$number\s*[numµμ]?A"""
    private val tolerance = """(?:±|\+/-)\s*$number\s*(?:%|[pnumµμ]?[FH]|[mMkK]?Ω)"""
    private val unitSuffix = Regex("""\s*[（(]([pnumkKMµμ]?[FHVΩWA]|%)[）)]$""")
    private val brands = mapOf(
        "samsung electro-mechanics" to "三星电机", "samsung" to "三星",
        "yageo" to "国巨", "fojan" to "富捷", "chinocera" to "华瓷", "hre" to "芯声",
        "murata" to "村田", "tdk" to "东电化", "cjiang" to "长江微电",
        "uni-royal" to "厚声", "guangdong hottech" to "合科泰", "sunlord" to "顺络",
    )
    private val colors = mapOf("red" to "红色", "yellow" to "黄色", "blue" to "蓝色",
        "green" to "绿色", "white" to "白色", "orange" to "橙色", "violet" to "紫色",
        "yellowgreen" to "黄绿色", "puregreen" to "翠绿色")
    private val diodeTypes = mapOf(
        "开关二极管" to listOf("switching diode", "switch diode"),
        "肖特基二极管" to listOf("schottky"), "稳压二极管" to listOf("zener", "齐纳二极管"),
        "整流二极管" to listOf("rectifier", "rectifying diode"), "快恢复二极管" to listOf("fast recovery"),
        "高频二极管" to listOf("high frequency diode"), "变容二极管" to listOf("varactor"),
    )

    fun diodeType(vararg sources: String?): String? = sources.filterNotNull().firstNotNullOfOrNull { source ->
        diodeTypes.keys.firstOrNull { it in source } ?: diodeTypes.entries.firstOrNull { (_, aliases) ->
            aliases.any { source.contains(it, ignoreCase = true) }
        }?.key
    }

    fun switchingTitleRatings(model: String, title: String?): MatchResult? = title?.trim()?.let {
        Regex("""^${Regex.escape(model)}(?: ($amps))?(?: ($volts))? 开关二极管$""", RegexOption.IGNORE_CASE)
            .matchEntire(it)
    }

    internal fun paramKey(text: String) = key(unitSuffix.replace(text.trim(), ""))

    private fun key(text: String) = Normalizer.normalize(text.trim(), Normalizer.Form.NFKC)
        .lowercase(Locale.ROOT).replace(Regex("[\\s()-]+"), "")

    private fun normalizeSpec(value: String): String =
        value.replace(Regex("\\s+"), "").replace("+/-", "±").replace("μ", "µ").replace("KΩ", "kΩ")

    fun chineseBrand(brand: String): String? {
        val value = brand.trim()
        return han.findAll(value).joinToString("") { it.value }.ifEmpty {
            brands[value.lowercase(Locale.ROOT)].orEmpty()
        }.ifEmpty { null }
    }

    fun isPassive(kind: String?) = kind in setOf("resistance", "capacitance", "inductance")

    fun isPassiveTemplate(category: String, packageName: String, name: String): Boolean {
        val unit = when (kind(category)) {
            "resistance" -> "[mMkK]?Ω"
            "capacitance" -> "[pnumµμ]?F"
            "inductance" -> "[pnumµμ]?H"
            else -> return false
        }
        val pkg = packageName.trim()
        if (pkg.isEmpty() || pkg == "-") return false
        return Regex("""$number\s*$unit(?:\s+$tolerance)?(?:\s+$volts)?\s+${Regex.escape(pkg)}""").matches(name)
    }

    fun kind(category: String): String? {
        val value = category.lowercase(Locale.ROOT)
        return when {
            listOf("rgb", "双色", "多色", "bicolor", "bi-color", "multicolor", "multi-color").any { it in value } -> null
            listOf("led", "发光二极管").any { it in value } -> "led"
            listOf("场效应", "mosfet").any { it in value } -> "fet"
            listOf("二极管", "diode").any { it in value } && !listOf("tvs", "esd").any { it in value } -> "diode"
            "电阻" in value || "resistor" in value -> "resistance"
            "电容" in value || "capacitor" in value -> "capacitance"
            "电感" in value || "inductor" in value -> "inductance"
            else -> null
        }
    }

    fun suggest(category: String, packageName: String, model: String?, brand: String?,
                parameters: Map<String, String>, title: String? = null, diodeTypeHint: String? = null): String? {
        val kind = kind(category) ?: return null
        val fields = parameters.entries.groupBy { key(unitSuffix.replace(it.key.trim(), "")) }
        fun explicit(pattern: String, vararg keys: String): String? {
            val values = keys.flatMap { fields[key(it)].orEmpty() }
                .map { (label, raw) ->
                    val value = raw.trim()
                    val unit = unitSuffix.find(label.trim())?.groupValues?.get(1)
                    if (unit != null && Regex(number).matches(value)) value + unit else value
                }
                .filter { Regex(pattern).matches(it) }.map(::normalizeSpec).distinct()
            return values.singleOrNull()
        }
        fun inTitle(pattern: String): String? = title?.let {
            Regex("""(?:^|\s)($pattern)(?=\s|$)""").findAll(it)
                .map { match -> normalizeSpec(match.groupValues[1]) }.distinct().singleOrNull()
        }
        fun join(vararg values: String?) = values.filterNotNull().filter { it.isNotBlank() }.joinToString(" ")
            .takeIf { it.isNotBlank() && it.length <= 4000 }

        if (kind == "led") {
            val color = explicit("""(?:[\p{IsHan}]+色|[A-Za-z -]+)""", "Illumination Color", "Emitting Color", "发光颜色", "发光色")
                ?.let { if (han.containsMatchIn(it)) it else colors[key(it)] }
                ?: inTitle("""(?:红|黄|蓝|绿|白|橙|紫|翠绿|黄绿|暖白|冷白)色""") ?: return null
            val forward = explicit(volts, "Voltage - Forward(Vf)", "Forward Voltage", "Forward Voltage(Vf)",
                "正向压降", "正向压降(Vf)", "正向电压", "正向耐压")
                ?: return null
            val reverse = explicit(volts, "Reverse Voltage", "Reverse Voltage(Vr)", "Voltage - Reverse (Vr)",
                "反向耐压", "反向电压", "反向电压(Vr)")
            val pkg = packageName.trim().takeUnless { it == "-" }
            return join("LED", color, forward, reverse, pkg)
        }
        if (kind == "fet" || kind == "diode") {
            val mpn = model?.trim()?.takeIf { it.isNotEmpty() && '\n' !in it && '\r' !in it } ?: return null
            val voltage = if (kind == "fet") explicit(volts, "Drain to Source Voltage", "VDS", "漏源耐压", "漏源电压")
                else explicit(volts, "Voltage - DC Reverse(Vr)", "Voltage - DC Reverse (Vr) (Max)",
                    "Reverse Voltage", "Peak Reverse Voltage", "VRRM", "反向耐压", "反向电压", "直流反向耐压(Vr)")
            val current = if (kind == "fet") explicit(amps, "Current - Continuous Drain(Id)", "Continuous Drain Current", "连续漏极电流")
                else explicit(amps, "Current - Rectified", "Average Rectified Current", "Forward Current",
                    "Continuous Forward Current", "整流电流", "正向平均电流", "正向电流", "连续正向电流")
            val type = if (kind == "fet") "场效应管" else diodeType(category, diodeTypeHint, title) ?: "二极管"
            if (type == "开关二极管") {
                val ratings = switchingTitleRatings(mpn, title)
                val titleCurrent = ratings?.groups?.get(1)?.value?.let(::normalizeSpec)
                val titleVoltage = ratings?.groups?.get(2)?.value?.let(::normalizeSpec)
                return join(mpn, current ?: titleCurrent, voltage ?: titleVoltage, type)
            }
            return join(mpn, type, voltage, current)
        }
        val (unit, aliases) = when (kind) {
            "resistance" -> """[mMkK]?Ω""" to listOf("Resistance", "阻值", "电阻值")
            "capacitance" -> """[pnumµμ]?F""" to listOf("Capacitance", "容值", "容量", "容值(电容量)")
            else -> """[pnumµμ]?H""" to listOf("Inductance", "电感值", "电感量", "感值")
        }
        val primaryPattern = """$number\s*$unit"""
        val primary = explicit(primaryPattern, *(aliases + "Value").toTypedArray()) ?: inTitle(primaryPattern) ?: return null
        val precision = explicit(tolerance, "Tolerance", "精度", "容差", "误差", "阻值精度") ?: inTitle(tolerance)
        val rated = explicit(volts, "Voltage Rating", "Voltage Rating (DC)", "Rated Voltage", "Voltage-Supply(Max)", "耐压", "额定电压", "工作电压")
            ?: inTitle(volts)
        val chineseBrand = brand?.let(::chineseBrand)
        return join(primary, precision, rated, packageName.trim().takeUnless { it == "-" }, chineseBrand)
    }
}
