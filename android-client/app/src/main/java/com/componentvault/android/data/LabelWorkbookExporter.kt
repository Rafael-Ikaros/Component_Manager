package com.componentvault.android.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.componentvault.android.model.ComponentRecord
import com.componentvault.android.model.ComponentAllocationRecord
import com.componentvault.android.model.toLabelSeed
import java.math.BigDecimal
import java.math.RoundingMode

internal enum class LabelWorkbookColumn(val header: String) {
    Name("名称"), Sku("SKU"), Model("型号"), PackageName("封装"), Category("分类"),
    Location("库位"), Quantity("当前数量"), LongQrText("长二维码文本"), ShortQrText("短二维码文本"),
}

internal data class FilamentWarehouseWorkbookRow(
    val id: String, val brand: String, val material: String, val color: String, val colorHex: String,
    val initialGrams: String, val remainingGrams: String, val remainingPercent: String,
    val diameterMm: String, val emptySpoolGrams: String, val sku: String, val minimumGrams: String,
    val warehousePath: String, val note: String,
)

internal data class PartsWarehouseWorkbookRow(
    val id: String, val name: String, val sku: String, val warehousePath: String,
    val quantity: Int, val unit: String, val minimumStock: Int, val description: String,
)

internal data class WarehouseWorkbookSnapshot(
    val filaments: List<FilamentWarehouseWorkbookRow> = emptyList(),
    val parts: List<PartsWarehouseWorkbookRow> = emptyList(),
) {
    companion object {
        fun read(context: Context): WarehouseWorkbookSnapshot {
            val helper = InventoryDatabaseHelper(context.applicationContext)
            try {
            val db = helper.readableDatabase
            val groups = db.rawQuery(
                "SELECT id,parent_id,name FROM inventory_groups WHERE deleted=0 AND inventory_type='misc'", null,
            ).use { cursor ->
                buildMap {
                    while (cursor.moveToNext()) put(cursor.getString(0), GroupNode(
                        if (cursor.isNull(1)) null else cursor.getString(1), cursor.getString(2),
                    ))
                }
            }
            fun path(groupId: String?): String {
                var id = groupId
                val parts = mutableListOf<String>()
                val seen = mutableSetOf<String>()
                while (!id.isNullOrBlank() && seen.add(id)) {
                    val node = groups[id] ?: break
                    if (node.name !in setOf("耗材仓库", "零件仓库")) parts += node.name
                    id = node.parentId
                }
                return parts.asReversed().joinToString(" / ")
            }
            val filaments = db.rawQuery(
                "SELECT id,brand,material,color_name,color_hex,initial_weight_g,remaining_weight_g,diameter_mm,spool_weight_g,sku,min_stock_g,group_id,note " +
                    "FROM filament_inventory WHERE deleted=0 ORDER BY brand,material,color_name,id", null,
            ).use { cursor -> buildList {
                while (cursor.moveToNext()) {
                    val initial = cursor.getString(5).toBigDecimalOrNull()
                    val remaining = cursor.getString(6).toBigDecimalOrNull()
                    val percent = if (initial != null && initial > BigDecimal.ZERO && remaining != null) {
                        remaining.multiply(BigDecimal(100)).divide(initial, 1, RoundingMode.HALF_UP).toPlainString()
                    } else ""
                    add(FilamentWarehouseWorkbookRow(
                        id = cursor.getString(0), brand = cursor.getString(1), material = cursor.getString(2),
                        color = cursor.getString(3), colorHex = cursor.getString(4).orEmpty(),
                        initialGrams = cursor.getString(5), remainingGrams = cursor.getString(6), remainingPercent = percent,
                        diameterMm = cursor.getString(7), emptySpoolGrams = cursor.getString(8).orEmpty(),
                        sku = cursor.getString(9).orEmpty(), minimumGrams = cursor.getString(10),
                        warehousePath = path(if (cursor.isNull(11)) null else cursor.getString(11)), note = cursor.getString(12).orEmpty(),
                    ))
                }
            } }
            val parts = db.rawQuery(
                "SELECT id,name,sku,group_id,quantity,unit,min_stock,description FROM misc_inventory WHERE deleted=0 ORDER BY name,id", null,
            ).use { cursor -> buildList {
                while (cursor.moveToNext()) add(PartsWarehouseWorkbookRow(
                    id = cursor.getString(0), name = cursor.getString(1), sku = cursor.getString(2).orEmpty(),
                    warehousePath = path(if (cursor.isNull(3)) null else cursor.getString(3)), quantity = cursor.getInt(4),
                    unit = cursor.getString(5), minimumStock = cursor.getInt(6), description = cursor.getString(7).orEmpty(),
                ))
            } }
            return WarehouseWorkbookSnapshot(filaments, parts)
            } finally {
                helper.close()
            }
        }

        private data class GroupNode(val parentId: String?, val name: String)
    }
}

internal object LabelWorkbookExporter {
    // null identifies stock without a location; the outer null selection means all components.
    data class Row(val component: ComponentRecord, val location: String, val quantity: Int, val locationId: String?)

    val defaultColumns = setOf(
        LabelWorkbookColumn.Name, LabelWorkbookColumn.Sku,
        LabelWorkbookColumn.LongQrText, LabelWorkbookColumn.ShortQrText,
    )

    fun rows(
        components: List<ComponentRecord>,
        allocations: List<ComponentAllocationRecord> = emptyList(),
        selectedLocationIds: Set<String?>? = null,
    ): List<Row> {
        val active = components.filterNot(ComponentRecord::deleted)
        if (selectedLocationIds == null) return active.map { Row(it, it.location, it.quantity, null) }
        if (selectedLocationIds.isEmpty()) return emptyList()
        val byComponent = allocations.groupBy(ComponentAllocationRecord::componentId)
        return active.flatMap { component ->
            val assigned = byComponent[component.id].orEmpty()
            if (assigned.isNotEmpty()) {
                assigned.filter { it.locationId.takeIf(String::isNotBlank) in selectedLocationIds }
                    .map { Row(component, it.locationId, it.quantity, it.locationId.takeIf(String::isNotBlank)) }
            } else {
                val locationId = component.location.takeIf(String::isNotBlank)
                if (locationId in selectedLocationIds) listOf(Row(component, component.location, component.quantity, locationId))
                else emptyList()
            }
        }
    }

    fun export(components: List<ComponentRecord>, columns: Set<LabelWorkbookColumn>): ByteArray =
        exportRows(rows(components), columns)

    fun exportRows(
        exportRows: List<Row>,
        columns: Set<LabelWorkbookColumn>,
        warehouse: WarehouseWorkbookSnapshot = WarehouseWorkbookSnapshot(),
    ): ByteArray {
        require(columns.isNotEmpty()) { "请至少选择一个导出字段。" }
        val orderedColumns = LabelWorkbookColumn.entries.filter(columns::contains)
        val labelRows = buildList {
            add(orderedColumns.map { it.header })
            exportRows.forEach { row ->
                val component = row.component
                val seed = component.toLabelSeed().copy(location = row.location, quantity = row.quantity)
                add(orderedColumns.map { column ->
                    when (column) {
                        LabelWorkbookColumn.Name -> component.name
                        LabelWorkbookColumn.Sku -> component.sku
                        LabelWorkbookColumn.Model -> seed.model.orEmpty()
                        LabelWorkbookColumn.PackageName -> component.packageName
                        LabelWorkbookColumn.Category -> component.category
                        LabelWorkbookColumn.Location -> row.location
                        LabelWorkbookColumn.Quantity -> row.quantity
                        LabelWorkbookColumn.LongQrText -> runCatching {
                            ComponentLabelCodec.buildQrPayload(seed, ComponentLabelTemplate.Qr30x40)?.rawValue.orEmpty()
                        }.getOrDefault("")
                        LabelWorkbookColumn.ShortQrText -> runCatching {
                            ComponentLabelCodec.buildQrPayload(seed, ComponentLabelTemplate.Qr10x40)?.rawValue.orEmpty()
                        }.getOrDefault("")
                    }
                })
            }
        }
        val filamentRows: List<List<Any?>> = buildList {
            add(listOf("记录 ID", "品牌", "耗材类型", "颜色", "颜色 HEX", "初始净重(g)", "当前余量(g)", "剩余比例(%)", "线径(mm)", "空卷重量(g)", "SKU", "最低余量(g)", "仓库路径", "备注"))
            warehouse.filaments.forEach { row -> add(listOf(row.id, row.brand, row.material, row.color, row.colorHex,
                row.initialGrams, row.remainingGrams, row.remainingPercent, row.diameterMm, row.emptySpoolGrams,
                row.sku, row.minimumGrams, row.warehousePath, row.note)) }
        }
        val partsRows: List<List<Any?>> = buildList {
            add(listOf("记录 ID", "零件名称", "SKU", "收纳位路径", "当前数量", "单位", "最低库存", "说明"))
            warehouse.parts.forEach { row -> add(listOf(row.id, row.name, row.sku, row.warehousePath,
                row.quantity, row.unit, row.minimumStock, row.description)) }
        }
        return InventoryWorkbookWriter.writeSheets(listOf(
            "标签打印数据" to labelRows,
            "耗材仓库" to filamentRows,
            "零件仓库" to partsRows,
        ))
    }
}
