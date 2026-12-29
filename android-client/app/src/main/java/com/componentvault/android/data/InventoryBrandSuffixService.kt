package com.componentvault.android.data

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import com.componentvault.android.model.ComponentRecord
import com.componentvault.android.model.ImportComponentName
import com.componentvault.android.model.ComponentOfficialMetadata
import com.componentvault.android.model.officialParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.time.Instant

internal enum class BrandSuffixStatus { Ready, IndividualReview, AlreadyPresent, UnknownBrand, NameNeedsReview, NoSpecifications }
internal enum class WarehouseNamingMode { Catalog, Suffix }

internal data class BrandSuffixRow(
    val component: ComponentRecord,
    val suggested: String?,
    val fromCatalog: Boolean,
    val status: BrandSuffixStatus,
)

internal data class BrandSuffixPreview(val scope: String, val rows: List<BrandSuffixRow>)
internal data class BrandSuffixChange(
    val entryId: String, val sku: String, val before: String, val after: String, val version: String,
)
internal data class BrandSuffixResult(val changed: Int, val conflicts: Int)

internal class InventoryBrandSuffixService(
    private val helper: InventoryDatabaseHelper,
    private val components: suspend () -> List<ComponentRecord>,
    private val catalog: InventoryImportCatalog,
    private val scopeKey: () -> String,
) {
    private val brandLine = Regex("""^(?:品牌|制造商|brand|manufacturer)\s*[:：]\s*(.+)$""", RegexOption.IGNORE_CASE)
    private val modelLine = Regex("""^(?:型号|model)\s*[:：]\s*(.+)$""", RegexOption.IGNORE_CASE)
    private val ledPrefix = Regex("""^(?:LED|(?:表面贴装|片式|贴片|直插|单色)?发光二极管)\s+""", RegexOption.IGNORE_CASE)

    suspend fun preview(allowLookup: Boolean, ids: Set<String>? = null,
                        mode: WarehouseNamingMode = WarehouseNamingMode.Suffix,
                        lookupQuery: String = ""): BrandSuffixPreview {
        val scope = scopeKey()
        val query = lookupQuery.trim()
        val rows = components().filter {
            val kind = ImportComponentName.kind(it.category)
            !it.deleted && kind != null && (mode == WarehouseNamingMode.Catalog || ImportComponentName.isPassive(kind)) &&
                (ids == null || it.id in ids)
        }.map { component ->
            currentCoroutineContext().ensureActive()
            val lookup = allowLookup && (component.sku.contains(query, ignoreCase = true) ||
                component.name.contains(query, ignoreCase = true))
            val brands = notes(component, brandLine)
            val storedBrand = brands.mapNotNull(ImportComponentName::chineseBrand).distinct().singleOrNull()
                ?.takeIf { brands.all { source -> ImportComponentName.chineseBrand(source) == it } }
            val template = ImportComponentName.isPassiveTemplate(component.category, component.packageName, component.name)
            val models = notes(component, modelLine)
            if (mode == WarehouseNamingMode.Catalog) {
                val metadata = if (lookup) exactMetadata(component, models) else null
                val learned = catalog.hasLearnedName(component.sku, models.singleOrNull(), component.name)
                return@map catalogName(component, brands, models, metadata, learned)
            }
            val catalogBrand = if (lookup && template && brands.isEmpty() && LcscPublicCatalog.normalizeSku(component.sku) != null) {
                exactMetadata(component, models)?.let { ImportComponentName.chineseBrand(it.brand ?: it.vendor.orEmpty()) }
            } else null
            val brand = storedBrand ?: catalogBrand
            val status = when {
                brand != null && component.name.endsWith(" $brand") -> BrandSuffixStatus.AlreadyPresent
                !template -> BrandSuffixStatus.NameNeedsReview
                brand == null -> BrandSuffixStatus.UnknownBrand
                else -> BrandSuffixStatus.Ready
            }
            BrandSuffixRow(component, brand?.takeIf { status == BrandSuffixStatus.Ready }?.let { "${component.name} $it" },
                catalogBrand != null, status)
        }.sortedWith(compareBy({ it.status.ordinal }, { it.component.sku }))
        check(scopeKey() == scope)
        return BrandSuffixPreview(scope, rows)
    }

    private suspend fun exactMetadata(component: ComponentRecord, models: List<String>): ComponentOfficialMetadata? {
        val sku = LcscPublicCatalog.normalizeSku(component.sku) ?: return null
        return catalog.lookupPublicPartMetadata(sku).metadata?.takeIf {
            it.sku.equals(sku, ignoreCase = true) &&
                models.all { model -> model.equals(it.model?.trim(), ignoreCase = true) } &&
                ImportComponentName.kind(it.category.orEmpty()) == ImportComponentName.kind(component.category) &&
                (it.packageName.isNullOrBlank() || it.packageName.trim().equals(component.packageName, ignoreCase = true))
        }
    }

    private fun catalogName(component: ComponentRecord, brands: List<String>, models: List<String>,
                            metadata: ComponentOfficialMetadata?, learned: Boolean): BrandSuffixRow {
        val explicitBrand = brands.singleOrNull()
        val brand = explicitBrand ?: if (brands.isEmpty()) metadata?.brand ?: metadata?.vendor else null
        val model = models.singleOrNull() ?: if (models.isEmpty()) metadata?.model else null
        val name = component.name
        val noSuffix = brand?.let(ImportComponentName::chineseBrand)?.let { name.removeSuffix(" $it") } ?: name
        val passiveTemplate = ImportComponentName.isPassiveTemplate(component.category, component.packageName, noSuffix)
        val fields = component.officialParameters().toMutableMap()
        metadata?.parameters?.filterValues { it.isNotBlank() && it != "-" }?.forEach { (metaKey, metaValue) ->
            val normalized = ImportComponentName.paramKey(metaKey)
            fields.keys.removeAll { ImportComponentName.paramKey(it) == normalized }
            fields[metaKey] = metaValue
        }
        fun putFallback(canonicalKey: String, aliases: List<String>, value: String) {
            val aliasKeys = aliases.mapTo(hashSetOf(), ImportComponentName::paramKey)
            if (fields.keys.none { ImportComponentName.paramKey(it) in aliasKeys }) {
                fields[canonicalKey] = value
            }
        }
        val kind = ImportComponentName.kind(component.category)
        val volts = ImportComponentName.volts
        val amps = ImportComponentName.amps
        val namedDiode = if (kind == "diode") ImportComponentName.diodeType(name) else null
        val ledSpecs = if (kind == "led") {
            val pkg = component.packageName.trim()
            name.replaceFirst(ledPrefix, "").let { if (pkg.isBlank() || pkg == "-") it else it.removeSuffix(" $pkg") }
        } else ""
        val compactLed = if (kind == "led") {
            Regex("""^([\p{IsHan}]+色)\s+($volts)(?:\s+($volts))?$""").matchEntire(ledSpecs)
        } else null
        if (kind == "led") {
            val colorAliases = listOf("Illumination Color", "Emitting Color", "发光颜色", "发光色")
            val forwardAliases = listOf("Voltage - Forward(Vf)", "Forward Voltage", "Forward Voltage(Vf)", "正向压降", "正向压降(Vf)", "正向电压", "正向耐压")
            val reverseAliases = listOf("Reverse Voltage", "Reverse Voltage(Vr)", "Voltage - Reverse (Vr)", "反向耐压", "反向电压", "反向电压(Vr)")
            compactLed?.let {
                putFallback("发光颜色", colorAliases, it.groupValues[1])
                putFallback("正向压降", forwardAliases, it.groupValues[2])
                it.groups[3]?.value?.let { reverse -> putFallback("反向耐压", reverseAliases, reverse) }
            } ?: Regex("""^([\p{IsHan}]+色)(?=\s+(?:正向压降|反向耐压))""").find(ledSpecs)?.let {
                putFallback("发光颜色", colorAliases, it.groupValues[1])
            }
            Regex("""(正向压降|反向耐压)\s+($volts)""")
                .findAll(ledSpecs).forEach {
                    val key = it.groupValues[1]
                    putFallback(key, if (key == "正向压降") forwardAliases else reverseAliases, it.groupValues[2])
                }
        }
        if (model != null && kind in setOf("diode", "fet")) {
            val type = if (kind == "fet") "场效应管" else namedDiode ?: "二极管"
            val part = Regex.escape(model)
            val label = Regex.escape(type)
            val stored = if (type == "开关二极管") {
                ImportComponentName.switchingTitleRatings(model, name)
            } else {
                Regex("""^$part $label(?: ($volts))?(?: ($amps))?$""").matchEntire(name)
            }
            val voltAliases = if (kind == "fet") listOf("Drain to Source Voltage", "VDS", "漏源耐压", "漏源电压")
                else listOf("Voltage - DC Reverse(Vr)", "Voltage - DC Reverse (Vr) (Max)", "Reverse Voltage", "Peak Reverse Voltage", "VRRM", "反向耐压", "反向电压", "直流反向耐压(Vr)")
            val ampAliases = if (kind == "fet") listOf("Current - Continuous Drain(Id)", "Continuous Drain Current", "连续漏极电流")
                else listOf("Current - Rectified", "Average Rectified Current", "Forward Current", "Continuous Forward Current", "整流电流", "正向平均电流", "正向电流", "连续正向电流")
            stored?.groups?.get(if (type == "开关二极管") 2 else 1)?.value?.let {
                putFallback(if (kind == "fet") "漏源耐压" else "反向耐压", voltAliases, it)
            }
            stored?.groups?.get(if (type == "开关二极管") 1 else 2)?.value?.let {
                putFallback(if (kind == "fet") "连续漏极电流" else "整流电流", ampAliases, it)
            }
        }
        val storedTitle = notes(component, Regex("""^官方描述[：:](.+)$""")).singleOrNull()
        val proposed = ImportComponentName.suggest(component.category, component.packageName, model, brand, fields,
            noSuffix.takeIf { passiveTemplate } ?: metadata?.description ?: storedTitle,
            diodeTypeHint = namedDiode ?: ImportComponentName.diodeType(metadata?.category))
        val withoutBrand = explicitBrand?.let { name.removePrefix("$it ") } ?: name
        val clearlyGenerated = passiveTemplate || name.equals(component.sku, true) ||
            (model != null && (withoutBrand.equals(model, true) ||
                withoutBrand.startsWith("$model ", true) && Regex(
                    """(?:[\d.]+\s*(?:mA|A|V)|片式发光二极管|发光二极管|肖特基二极管|开关二极管|二极管|场效应管|[\p{IsHan}]+色)(?:\s+(?:[\d.]+\s*(?:mA|A|V)|片式发光二极管|发光二极管|肖特基二极管|开关二极管|二极管|场效应管|[\p{IsHan}]+色))*"""
                ).matches(withoutBrand.drop(model.length).trim()))) ||
            compactLed != null || Regex("""^[\p{IsHan}]+色\s+(?:正向压降|反向耐压)\s+\d.*$""").matches(ledSpecs)
        val status = when {
            proposed == null -> BrandSuffixStatus.NoSpecifications
            proposed == name -> BrandSuffixStatus.AlreadyPresent
            clearlyGenerated && !learned -> BrandSuffixStatus.Ready
            else -> BrandSuffixStatus.IndividualReview
        }
        return BrandSuffixRow(component, proposed?.takeIf { it != name }, metadata != null, status)
    }

    suspend fun apply(preview: BrandSuffixPreview, ids: Set<String>): BrandSuffixResult = withContext(Dispatchers.IO) {
        val selected = preview.rows.filter { it.component.id in ids && it.suggested != null &&
            it.status in setOf(BrandSuffixStatus.Ready, BrandSuffixStatus.IndividualReview) }
        val batch = randomId()
        var changed = 0
        helper.writableDatabase.let { db ->
            db.beginTransaction()
            try {
                check(scopeKey() == preview.scope)
                createAudit(db)
                for (entry in selected) {
                    val component = entry.component
                    val name = requireNotNull(entry.suggested)
                    if (name.length > 4000) continue
                    val timestamp = newVersion(component.updatedAt)
                    if (!writeName(db, component.id, component.sku, component.name, component.updatedAt, name, timestamp)) continue
                    db.insertOrThrow("brand_suffix_audit", null, ContentValues().apply {
                        put("id", randomId())
                        put("batch", batch)
                        put("scope", preview.scope)
                        put("component_id", component.id)
                        put("sku", component.sku)
                        put("before_name", component.name)
                        put("after_name", name)
                        put("version", timestamp)
                    })
                    changed++
                }
                check(scopeKey() == preview.scope)
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
        BrandSuffixResult(changed, selected.size - changed)
    }

    suspend fun recent(): List<BrandSuffixChange> = withContext(Dispatchers.IO) {
        val scope = scopeKey()
        helper.readableDatabase.let { db ->
            val exists = db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name='brand_suffix_audit'", null)
                .use { it.moveToFirst() }
            if (!exists) return@let emptyList()
            db.rawQuery(
                """SELECT id, sku, before_name, after_name, version FROM brand_suffix_audit
                   WHERE scope=? AND reverted_at IS NULL AND batch=(SELECT batch FROM brand_suffix_audit
                   WHERE scope=? ORDER BY rowid DESC LIMIT 1) ORDER BY sku""",
                arrayOf(scope, scope),
            ).use { cursor ->
                buildList {
                    while (cursor.moveToNext()) add(BrandSuffixChange(cursor.getString(0), cursor.getString(1),
                        cursor.getString(2), cursor.getString(3), cursor.getString(4)))
                }
            }
        }
    }

    suspend fun undo(entry: BrandSuffixChange): Boolean = withContext(Dispatchers.IO) {
        val scope = scopeKey()
        helper.writableDatabase.let { db ->
            db.beginTransaction()
            try {
                val ident = db.rawQuery(
                    "SELECT component_id FROM brand_suffix_audit WHERE id=? AND scope=? AND version=? AND reverted_at IS NULL",
                    arrayOf(entry.entryId, scope, entry.version),
                ).use { if (it.moveToFirst()) it.getString(0) else null } ?: return@let false
                val now = newVersion(entry.version)
                if (!writeName(db, ident, entry.sku, entry.after, entry.version, entry.before, now)) return@let false
                db.execSQL("UPDATE brand_suffix_audit SET reverted_at=? WHERE id=?", arrayOf(now, entry.entryId))
                check(scopeKey() == scope)
                db.setTransactionSuccessful()
                true
            } finally {
                db.endTransaction()
            }
        }
    }

    private fun writeName(db: SQLiteDatabase, id: String, sku: String, before: String, expected: String,
                          after: String, timestamp: String): Boolean {
        val count = db.update("components", ContentValues().apply {
            put("name", after)
            put("updated_at", timestamp)
        }, "id=? AND sku=? AND name=? AND updated_at=? AND deleted=0", arrayOf(id, sku, before, expected))
        if (count == 0) return false
        enqueueEntity(db, "component", id, timestamp)
        return true
    }

    private fun newVersion(prior: String): String {
        val now = utcNow()
        val before = runCatching { Instant.parse(prior) }.getOrNull() ?: return now
        return if (Instant.parse(now) > before) now else before.plusMillis(1).toString()
    }

    private fun notes(component: ComponentRecord, regex: Regex) = component.description.lineSequence()
        .mapNotNull { regex.matchEntire(it.trim())?.groupValues?.get(1)?.trim()?.takeIf(String::isNotBlank) }.distinct().toList()

    private fun createAudit(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS brand_suffix_audit (
            id TEXT PRIMARY KEY, batch TEXT NOT NULL, scope TEXT NOT NULL, component_id TEXT NOT NULL,
            sku TEXT NOT NULL, before_name TEXT NOT NULL, after_name TEXT NOT NULL, version TEXT NOT NULL, reverted_at TEXT
        )""")
    }
}
