package com.componentvault.android.ui.screen

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.componentvault.android.data.InventoryDatabaseHelper
import com.componentvault.android.data.WarehouseTreeRepository
import com.componentvault.android.data.enqueueEntity
import com.componentvault.android.data.randomId
import com.componentvault.android.data.utcNow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.math.BigDecimal
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.PI
import java.net.URL

private data class LocalFilament(
    val id: String, val material: String, val brand: String, val color: String,
    val colorHex: String?, val remaining: String, val initial: String, val diameter: String,
    val sku: String?, val spoolWeight: String?, val note: String?, val groupId: String?,
)

private data class LocalMiscItem(
    val id: String, val name: String, val sku: String?, val groupId: String?,
    val quantity: Int, val unit: String, val description: String?, val minStock: Int,
    val imageUrl: String?,
)

@Composable
internal fun TypedInventoryScreen(
    contentPadding: PaddingValues,
    onPrintGroupLabel: (String, String) -> Unit = { _, _ -> },
) {
    val context = LocalContext.current
    val helper = remember { InventoryDatabaseHelper(context.applicationContext) }
    val scope = rememberCoroutineScope()
    var refresh by remember { mutableIntStateOf(0) }
    var selectedTab by remember { mutableStateOf("filament") }
    var groupPaths by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var partGroupOptions by remember { mutableStateOf(emptyList<WarehouseTreeRepository.GroupOption>()) }
    var filaments by remember { mutableStateOf(emptyList<LocalFilament>()) }
    var parts by remember { mutableStateOf(emptyList<LocalMiscItem>()) }
    var editorVisible by remember { mutableStateOf(false) }
    var editingFilament by remember { mutableStateOf<LocalFilament?>(null) }
    var editingPart by remember { mutableStateOf<LocalMiscItem?>(null) }
    var message by remember { mutableStateOf<String?>(null) }

    DisposableEffect(helper) { onDispose { helper.close() } }

    LaunchedEffect(refresh) {
        val snapshot = withContext(Dispatchers.IO) {
            val db = helper.readableDatabase
            val loadedFilaments = mutableListOf<LocalFilament>()
            db.rawQuery(
                "SELECT id,material,brand,color_name,color_hex,remaining_weight_g,initial_weight_g,diameter_mm,sku,spool_weight_g,note,group_id FROM filament_inventory WHERE deleted=0 ORDER BY brand,material,color_name",
                null,
            ).use { c ->
                while (c.moveToNext()) loadedFilaments += LocalFilament(
                    c.getString(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4),
                    c.getString(5), c.getString(6), c.getString(7), c.getString(8), c.getString(9),
                    c.getString(10), c.getString(11),
                )
            }
            val loadedParts = mutableListOf<LocalMiscItem>()
            db.rawQuery(
                "SELECT id,name,sku,group_id,quantity,unit,description,min_stock,image_url FROM misc_inventory WHERE deleted=0 ORDER BY name COLLATE NOCASE",
                null,
            ).use { c ->
                while (c.moveToNext()) loadedParts += LocalMiscItem(
                    c.getString(0), c.getString(1), c.getString(2), c.getString(3), c.getInt(4),
                    c.getString(5), c.getString(6), c.getInt(7), c.getString(8),
                )
            }
            val loadedPaths = linkedMapOf<String, String>()
            db.rawQuery(
                "SELECT leaf.id,root.name,first_level.name,leaf.name FROM inventory_groups leaf " +
                    "JOIN inventory_groups first_level ON first_level.id=leaf.parent_id AND first_level.deleted=0 " +
                    "JOIN inventory_groups root ON root.id=first_level.parent_id AND root.deleted=0 " +
                    "WHERE leaf.deleted=0 AND leaf.inventory_type='misc' AND first_level.inventory_type='misc'",
                null,
            ).use { c -> while (c.moveToNext()) loadedPaths[c.getString(0)] = "${c.getString(1)} / ${c.getString(2)} / ${c.getString(3)}" }
            val loadedPartOptions = WarehouseTreeRepository.options(db, WarehouseTreeRepository.PARTS_ROOT_ID)
            Triple(loadedFilaments, loadedParts, loadedPaths to loadedPartOptions)
        }
        filaments = snapshot.first
        parts = snapshot.second
        groupPaths = snapshot.third.first
        partGroupOptions = snapshot.third.second
    }

    fun mutate(action: (SQLiteDatabase) -> Unit) {
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    helper.writableDatabase.beginTransaction()
                    try {
                        action(helper.writableDatabase)
                        helper.writableDatabase.setTransactionSuccessful()
                    } finally { helper.writableDatabase.endTransaction() }
                }
                message = "已保存，本地变更已加入同步队列。"
                refresh++
            } catch (error: Exception) {
                message = error.message ?: "库存操作失败。"
            }
        }
    }

    Column(Modifier.fillMaxSize().padding(contentPadding).padding(horizontal = 12.dp, vertical = 8.dp)) {
        Text("耗材与零件库存", style = MaterialTheme.typography.headlineSmall)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = selectedTab == "filament", onClick = { selectedTab = "filament" }, label = { Text("耗材库存") })
            FilterChip(selected = selectedTab == "parts", onClick = { selectedTab = "parts" }, label = { Text("零件库存") })
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Button(onClick = { editingFilament = null; editingPart = null; editorVisible = true }) {
                Text(if (selectedTab == "filament") "导入耗材" else "导入零件")
            }
        }
        message?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 4.dp)) }

        if (selectedTab == "filament") {
            val grouped = filaments.groupBy { item ->
                groupPaths[item.groupId]?.split(" / ")?.getOrNull(1)
                    ?: item.brand.takeIf(String::isNotBlank) ?: "待分配分类"
            }.toSortedMap(String.CASE_INSENSITIVE_ORDER)
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (filaments.isEmpty()) item { EmptyInventoryHint("暂无耗材记录。先在设置的仓库树中建立品牌和材料二级分类，再使用“导入耗材”。") }
                grouped.forEach { (brand, itemsInBrand) ->
                    item(key = "filament-brand-$brand") {
                        Text(brand, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp, bottom = 2.dp))
                    }
                    items(itemsInBrand, key = { it.id }) { item ->
                        FilamentInventoryCard(
                            item = item,
                            locationName = groupPaths[item.groupId],
                            onEdit = { editingFilament = item; editingPart = null; editorVisible = true },
                            onDelete = {
                                val now = utcNow()
                                mutate { db -> db.execSQL("UPDATE filament_inventory SET deleted=1,updated_at=? WHERE id=?", arrayOf(now, item.id)); enqueueEntity(db, "filament", item.id, now) }
                            },
                            onMovement = { amount, outbound ->
                                val value = amount.toBigDecimalOrNull()
                                if (value == null || value <= BigDecimal.ZERO) { message = "请输入正数克数。"; return@FilamentInventoryCard }
                                val now = utcNow(); val movementId = "move-${randomId()}"
                                mutate { db ->
                                    val current = db.rawQuery("SELECT remaining_weight_g,initial_weight_g FROM filament_inventory WHERE id=? AND deleted=0", arrayOf(item.id)).use { c -> check(c.moveToFirst()); c.getString(0).toBigDecimal() to c.getString(1).toBigDecimal() }
                                    val next = current.first + if (outbound) -value else value
                                    check(next >= BigDecimal.ZERO && next <= current.second) { "耗材余量超出允许范围。" }
                                    db.execSQL("UPDATE filament_inventory SET remaining_weight_g=?,updated_at=? WHERE id=?", arrayOf(next.stripTrailingZeros().toPlainString(), now, item.id))
                                    enqueueEntity(db, "filament", item.id, now)
                                    db.insertOrThrow("typed_inventory_movements", null, ContentValues().apply {
                                        put("id", movementId); put("inventory_type", "filament"); put("item_id", item.id)
                                        put("movement_type", if (outbound) "outbound" else "inbound"); put("quantity", value.stripTrailingZeros().toPlainString())
                                        put("unit", "g"); put("reason", if (outbound) "耗材使用" else "耗材补充")
                                        put("happened_at", now); put("updated_at", now); put("deleted", 0)
                                    })
                                    enqueueEntity(db, "typed_inventory_movement", movementId, now)
                                }
                            },
                        )
                    }
                }
            }
        } else {
            val grouped = parts.groupBy { item ->
                groupPaths[item.groupId]?.split(" / ")?.getOrNull(1) ?: "待分配分类"
            }.toSortedMap(String.CASE_INSENSITIVE_ORDER)
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (parts.isEmpty()) item { EmptyInventoryHint("暂无零件记录。先在设置的仓库树中建立一级和二级分类，再使用“导入零件”。") }
                grouped.forEach { (category, itemsInCategory) ->
                    item(key = "part-category-$category") {
                        Text(category, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp, bottom = 2.dp))
                    }
                    items(itemsInCategory, key = { it.id }) { item ->
                        PartInventoryCard(
                            item = item,
                            locationName = groupPaths[item.groupId],
                            groupOptions = partGroupOptions,
                            onEdit = { editingPart = item; editingFilament = null; editorVisible = true },
                            onDelete = {
                                val now = utcNow()
                                mutate { db -> db.execSQL("UPDATE misc_inventory SET deleted=1,updated_at=? WHERE id=?", arrayOf(now, item.id)); enqueueEntity(db, "misc_item", item.id, now) }
                            },
                            onMove = { groupId ->
                                val now = utcNow(); val movementId = "move-${randomId()}"
                                mutate { db ->
                                    check(WarehouseTreeRepository.isSelectableLeaf(db, WarehouseTreeRepository.PARTS_ROOT_ID, groupId)) { "请选择零件仓库中已有的二级分类。" }
                                    db.execSQL("UPDATE misc_inventory SET group_id=?,updated_at=? WHERE id=?", arrayOf(groupId, now, item.id))
                                    enqueueEntity(db, "misc_item", item.id, now)
                                    db.insertOrThrow("typed_inventory_movements", null, ContentValues().apply {
                                        put("id", movementId); put("inventory_type", "misc"); put("item_id", item.id); put("movement_type", "adjustment")
                                        put("quantity", "0"); put("unit", item.unit); put("reason", "零件分类转移")
                                        put("source_group_id", item.groupId); put("destination_group_id", groupId)
                                        put("happened_at", now); put("updated_at", now); put("deleted", 0)
                                    })
                                    enqueueEntity(db, "typed_inventory_movement", movementId, now)
                                }
                            },
                            onMovement = { amount, outbound ->
                                val value = amount.toIntOrNull()
                                if (value == null || value <= 0) { message = "请输入正整数。"; return@PartInventoryCard }
                                val now = utcNow(); val movementId = "move-${randomId()}"
                                mutate { db ->
                                    val current = db.rawQuery("SELECT quantity FROM misc_inventory WHERE id=? AND deleted=0", arrayOf(item.id)).use { c -> check(c.moveToFirst()); c.getInt(0) }
                                    val next = current + if (outbound) -value else value
                                    check(next >= 0) { "库存不足。" }
                                    db.execSQL("UPDATE misc_inventory SET quantity=?,updated_at=? WHERE id=?", arrayOf(next, now, item.id))
                                    enqueueEntity(db, "misc_item", item.id, now)
                                    db.insertOrThrow("typed_inventory_movements", null, ContentValues().apply {
                                        put("id", movementId); put("inventory_type", "misc"); put("item_id", item.id)
                                        put("movement_type", if (outbound) "outbound" else "inbound"); put("quantity", value.toString())
                                        put("unit", item.unit); put("reason", if (outbound) "零件出库" else "零件补充")
                                        put("source_group_id", item.groupId); put("destination_group_id", item.groupId)
                                        put("happened_at", now); put("updated_at", now); put("deleted", 0)
                                    })
                                    enqueueEntity(db, "typed_inventory_movement", movementId, now)
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    if (editorVisible) {
        TypedInventoryEditorDialog(
            type = selectedTab,
            filament = editingFilament,
            part = editingPart,
            onDismiss = { editorVisible = false; editingFilament = null; editingPart = null },
            onSubmit = { rows ->
                val now = utcNow()
                mutate { db ->
                    rows.forEach { row ->
                        if (selectedTab == "filament") {
                            val groupId = row.groupId
                            check(groupId != null && WarehouseTreeRepository.isSelectableLeaf(db, WarehouseTreeRepository.FILAMENT_ROOT_ID, groupId)) { "请选择耗材仓库中已有的品牌和材料二级分类。" }
                            val path = WarehouseTreeRepository.groupPath(db, groupId) ?: error("所选耗材库位已失效。")
                            val (brand, material) = path.firstLevelName to path.leafName
                            val previous = row.editId?.let { id -> db.rawQuery("SELECT remaining_weight_g FROM filament_inventory WHERE id=? AND deleted=0", arrayOf(id)).use { c -> check(c.moveToFirst()); c.getString(0).toBigDecimal() } }
                            val id = row.editId ?: "filament-${randomId()}"
                            db.insertWithOnConflict("filament_inventory", null, ContentValues().apply {
                                put("id", id); put("material", material); put("brand", brand)
                                put("color_name", row.name); put("color_hex", row.colorHex)
                                put("diameter_mm", row.diameter); put("initial_weight_g", row.initialWeight); put("remaining_weight_g", row.remainingWeight)
                                put("spool_weight_g", row.extra.takeIf(String::isNotBlank)); put("sku", row.sku.takeIf(String::isNotBlank))
                                put("note", row.description.takeIf(String::isNotBlank)); put("group_id", groupId); put("updated_at", now); put("deleted", 0)
                            }, SQLiteDatabase.CONFLICT_REPLACE)
                            enqueueEntity(db, "filament", id, now)
                            val next = row.remainingWeight.toBigDecimal()
                            if (previous == null || previous != next) {
                                val movementId = "move-${randomId()}"
                                db.insertOrThrow("typed_inventory_movements", null, ContentValues().apply {
                                    put("id", movementId); put("inventory_type", "filament"); put("item_id", id)
                                    put("movement_type", if (previous == null) "inbound" else "adjustment")
                                    put("quantity", if (previous == null) next.stripTrailingZeros().toPlainString() else (next - previous).stripTrailingZeros().toPlainString())
                                    put("unit", "g"); put("reason", if (previous == null) "初始耗材入库" else "编辑耗材调整余量")
                                    put("happened_at", now); put("updated_at", now); put("deleted", 0)
                                })
                                enqueueEntity(db, "typed_inventory_movement", movementId, now)
                            }
                        } else {
                            val groupId = row.groupId
                            check(groupId != null && WarehouseTreeRepository.isSelectableLeaf(db, WarehouseTreeRepository.PARTS_ROOT_ID, groupId)) { "请选择零件仓库中已有的一级和二级分类。" }
                            val id = row.editId ?: "part-${randomId()}"
                            val quantity = row.quantity.toIntOrNull() ?: error("零件数量必须为非负整数。")
                            val minimum = row.minStock.toIntOrNull() ?: error("最低库存必须为非负整数。")
                            check(quantity >= 0 && minimum >= 0) { "数量和最低库存不能小于零。" }
                            db.insertWithOnConflict("misc_inventory", null, ContentValues().apply {
                                put("id", id); put("sku", row.sku.takeIf(String::isNotBlank)); put("name", row.name)
                                put("description", row.description.takeIf(String::isNotBlank)); put("image_url", row.imageUrl.takeIf(String::isNotBlank))
                                put("group_id", groupId); put("unit", row.unit.ifBlank { "件" }); put("quantity", quantity)
                                put("min_stock", minimum); put("updated_at", now); put("deleted", 0)
                            }, SQLiteDatabase.CONFLICT_REPLACE)
                            enqueueEntity(db, "misc_item", id, now)
                            if (row.editId == null && quantity > 0) {
                                val movementId = "move-${randomId()}"
                                db.insertOrThrow("typed_inventory_movements", null, ContentValues().apply {
                                    put("id", movementId); put("inventory_type", "misc"); put("item_id", id); put("movement_type", "inbound")
                                    put("quantity", quantity.toString()); put("unit", row.unit.ifBlank { "件" }); put("reason", "零件初始入库")
                                    put("destination_group_id", groupId); put("happened_at", now); put("updated_at", now); put("deleted", 0)
                                })
                                enqueueEntity(db, "typed_inventory_movement", movementId, now)
                            }
                        }
                    }
                }
                editorVisible = false; editingFilament = null; editingPart = null
            },
        )
    }
}

private data class TypedInventoryImportRow(
    val editId: String? = null,
    val groupId: String? = null,
    val name: String = "",
    val colorHex: String = "#FFFFFF",
    val initialWeight: String = "1000",
    val remainingWeight: String = "1000",
    val diameter: String = "1.75",
    val sku: String = "",
    val extra: String = "",
    val description: String = "",
    val quantity: String = "0",
    val unit: String = "件",
    val minStock: String = "0",
    val imageUrl: String = "",
)

@Composable
private fun TypedInventoryEditorDialog(
    type: String,
    filament: LocalFilament?,
    part: LocalMiscItem?,
    onDismiss: () -> Unit,
    onSubmit: (List<TypedInventoryImportRow>) -> Unit,
) {
    val context = LocalContext.current
    val helper = remember(context) { InventoryDatabaseHelper(context.applicationContext) }
    var groupOptions by remember(type) { mutableStateOf(emptyList<WarehouseTreeRepository.GroupOption>()) }
    var selectedGroup by remember(filament?.groupId ?: part?.groupId ?: "") { mutableStateOf(filament?.groupId ?: part?.groupId.orEmpty()) }
    var groupMenu by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf(filament?.color ?: part?.name.orEmpty()) }
    var colorHex by remember { mutableStateOf(filament?.colorHex ?: "#FFFFFF") }
    var initialWeight by remember { mutableStateOf(filament?.initial ?: "1000") }
    var remainingWeight by remember { mutableStateOf(filament?.remaining ?: "1000") }
    var diameter by remember { mutableStateOf(filament?.diameter ?: "1.75") }
    var sku by remember { mutableStateOf(filament?.sku ?: part?.sku.orEmpty()) }
    var extra by remember { mutableStateOf(filament?.spoolWeight.orEmpty()) }
    var description by remember { mutableStateOf(filament?.note ?: part?.description.orEmpty()) }
    var quantity by remember { mutableStateOf(part?.quantity?.toString() ?: "0") }
    var unit by remember { mutableStateOf(part?.unit ?: "件") }
    var minStock by remember { mutableStateOf(part?.minStock?.toString() ?: "0") }
    var imageUrl by remember { mutableStateOf(part?.imageUrl.orEmpty()) }
    var bulkText by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    DisposableEffect(helper) { onDispose { helper.close() } }
    LaunchedEffect(type) {
        groupOptions = withContext(Dispatchers.IO) {
            helper.readableDatabase.let { db ->
                WarehouseTreeRepository.options(db, if (type == "filament") WarehouseTreeRepository.FILAMENT_ROOT_ID else WarehouseTreeRepository.PARTS_ROOT_ID)
            }
        }
    }
    val chosen = groupOptions.firstOrNull { it.id == selectedGroup }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(when {
            filament != null -> "编辑耗材"
            part != null -> "编辑零件"
            type == "filament" -> "导入耗材"
            else -> "导入零件"
        }) },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 560.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (type == "filament") "选择已在仓库树中建立的品牌 / 材料二级分类。" else "选择已在仓库树中建立的一级 / 二级分类。")
                Box {
                    OutlinedButton(onClick = { groupMenu = true }, modifier = Modifier.fillMaxWidth()) {
                        Text(chosen?.let { "${it.firstLevelName} / ${it.leafName}" } ?: "选择仓库二级分类")
                    }
                    DropdownMenu(expanded = groupMenu, onDismissRequest = { groupMenu = false }) {
                        groupOptions.forEach { option ->
                            DropdownMenuItem(text = { Text("${option.firstLevelName} / ${option.leafName}") }, onClick = { selectedGroup = option.id; groupMenu = false })
                        }
                    }
                }
                if (groupOptions.isEmpty()) {
                    Text("当前仓库树尚无可选二级分类。请先到设置 → 仓库树管理创建一级和二级分类。", color = MaterialTheme.colorScheme.error)
                }
                if (type == "filament") {
                    OutlinedTextField(name, { name = it }, label = { Text("颜色名称") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    OutlinedTextField(colorHex, { colorHex = it.uppercase() }, label = { Text("颜色 HEX") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    ColorWheelPicker(value = colorHex, onValueChange = { colorHex = it })
                    OutlinedTextField(initialWeight, { initialWeight = it }, label = { Text("初始净重（g）") }, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
                    OutlinedTextField(remainingWeight, { remainingWeight = it }, label = { Text("当前余量（g）") }, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
                    OutlinedTextField(diameter, { diameter = it }, label = { Text("线径（mm）") }, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
                    OutlinedTextField(sku, { sku = it }, label = { Text("耗材编号（可选）") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    OutlinedTextField(extra, { extra = it }, label = { Text("空卷重量（g，可选）") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    OutlinedTextField(description, { description = it }, label = { Text("备注（可选）") }, modifier = Modifier.fillMaxWidth())
                } else {
                    OutlinedTextField(name, { name = it }, label = { Text("零件名称") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    OutlinedTextField(sku, { sku = it }, label = { Text("编号（可选）") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    OutlinedTextField(quantity, { quantity = it }, label = { Text(if (part == null) "初始数量" else "当前数量（请通过出入库调整）") }, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, readOnly = part != null)
                    OutlinedTextField(unit, { unit = it }, label = { Text("计量单位") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    OutlinedTextField(imageUrl, { imageUrl = it }, label = { Text("预览图片 URL（可选）") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    OutlinedTextField(description, { description = it }, label = { Text("说明（可选）") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(minStock, { minStock = it }, label = { Text("最低库存预警") }, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
                }
                if (filament == null && part == null) {
                    Text("可批量粘贴，每行一条记录。分类由上方所选库位统一确定。", style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(
                        bulkText, { bulkText = it }, modifier = Modifier.fillMaxWidth(), minLines = 3, maxLines = 6,
                        label = { Text(if (type == "filament") "颜色\tHEX\t初始重量\t余量\t线径\t编号\t空卷重量\t备注" else "名称\t编号\t数量\t单位\t图片URL\t说明\t最低库存") },
                    )
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button(enabled = chosen != null && (bulkText.isNotBlank() || name.isNotBlank()) && (type != "filament" || bulkText.isNotBlank() || colorHex.matches(Regex("^#[0-9A-Fa-f]{6}$"))), onClick = {
                try {
                    val rows = if (filament != null || part != null || bulkText.isBlank()) {
                        listOf(TypedInventoryImportRow(
                            editId = filament?.id ?: part?.id, groupId = selectedGroup, name = name.trim(), colorHex = colorHex,
                            initialWeight = initialWeight.trim(), remainingWeight = remainingWeight.trim(), diameter = diameter.trim(),
                            sku = sku.trim(), extra = extra.trim(), description = description.trim(), quantity = quantity.trim(),
                            unit = unit.trim(), minStock = minStock.trim(), imageUrl = imageUrl.trim(),
                        ))
                    } else bulkText.lineSequence().mapNotNull { line ->
                        val cells = line.trim().split('\t')
                        if (cells.all(String::isBlank)) null else if (type == "filament") {
                            require(cells.size >= 4) { "耗材每行至少需要：颜色、HEX、初始重量、当前余量。" }
                            TypedInventoryImportRow(
                                groupId = selectedGroup, name = cells[0].trim(), colorHex = cells.getOrElse(1) { "#FFFFFF" }.trim().uppercase(),
                                initialWeight = cells[2].trim(), remainingWeight = cells[3].trim(), diameter = cells.getOrElse(4) { "1.75" }.trim().ifBlank { "1.75" },
                                sku = cells.getOrElse(5) { "" }.trim(), extra = cells.getOrElse(6) { "" }.trim(), description = cells.getOrElse(7) { "" }.trim(),
                            )
                        } else {
                            require(cells.size >= 3) { "零件每行至少需要：名称、编号、数量。" }
                            TypedInventoryImportRow(
                                groupId = selectedGroup, name = cells[0].trim(), sku = cells.getOrElse(1) { "" }.trim(),
                                quantity = cells[2].trim(), unit = cells.getOrElse(3) { "件" }.trim().ifBlank { "件" },
                                imageUrl = cells.getOrElse(4) { "" }.trim(), description = cells.getOrElse(5) { "" }.trim(),
                                minStock = cells.getOrElse(6) { "0" }.trim().ifBlank { "0" },
                            )
                        }
                    }.toList()
                    require(rows.isNotEmpty()) { "没有可导入的库存记录。" }
                    if (type == "filament") rows.forEach {
                        require(it.name.isNotBlank() && it.colorHex.matches(Regex("^#[0-9A-F]{6}$"))) { "耗材颜色名称或 HEX 格式不正确。" }
                        val initial = it.initialWeight.toBigDecimalOrNull(); val remaining = it.remainingWeight.toBigDecimalOrNull()
                        require(initial != null && remaining != null && initial > BigDecimal.ZERO && remaining >= BigDecimal.ZERO && remaining <= initial) { "耗材重量必须有效，余量不能超过初始重量。" }
                        require(it.diameter.toBigDecimalOrNull()?.let { v -> v > BigDecimal.ZERO } == true) { "线径必须大于零。" }
                    } else rows.forEach {
                        require(it.name.isNotBlank()) { "零件名称不能为空。" }
                        require(it.quantity.toIntOrNull()?.let { v -> v >= 0 } == true && it.minStock.toIntOrNull()?.let { v -> v >= 0 } == true) { "零件数量和最低库存必须为非负整数。" }
                        require(it.imageUrl.isBlank() || it.imageUrl.startsWith("https://") || it.imageUrl.startsWith("http://")) { "图片 URL 必须使用 HTTP 或 HTTPS。" }
                    }
                    onSubmit(rows)
                } catch (failure: Exception) { error = failure.message ?: "请检查导入内容。" }
            }) { Text(if (filament != null || part != null) "保存" else "确认入库") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun FilamentInventoryCard(
    item: LocalFilament,
    locationName: String?,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onMovement: (String, Boolean) -> Unit,
) {
    var amount by remember(item.id) { mutableStateOf("100") }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ColorSwatch(item.colorHex)
                Column(Modifier.weight(1f)) {
                    Text("${item.material} · ${item.color}", style = MaterialTheme.typography.titleSmall)
                    Text(locationName ?: "待分配仓库分类", style = MaterialTheme.typography.bodySmall)
                }
            }
            Text("余量 ${item.remaining} g / ${item.initial} g · ${item.diameter} mm", style = MaterialTheme.typography.bodyMedium)
            item.sku?.takeIf(String::isNotBlank)?.let { Text("编号：$it", style = MaterialTheme.typography.bodySmall) }
            OutlinedTextField(amount, { amount = it }, label = { Text("重量 g") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { onMovement(amount, false) }) { Text("补充入库") }
                Button(onClick = { onMovement(amount, true) }) { Text("使用消耗") }
                TextButton(onClick = onEdit) { Text("编辑") }
                TextButton(onClick = onDelete) { Text("删除") }
            }
        }
    }
}

@Composable
private fun ColorSwatch(hex: String?) {
    val color = remember(hex) {
        runCatching { Color(android.graphics.Color.parseColor(hex ?: "#FFFFFF")) }.getOrDefault(Color.White)
    }
    Box(Modifier.size(64.dp).background(color, MaterialTheme.shapes.small))
}

@Composable
private fun PartInventoryCard(
    item: LocalMiscItem,
    locationName: String?,
    groupOptions: List<WarehouseTreeRepository.GroupOption>,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onMove: (String) -> Unit,
    onMovement: (String, Boolean) -> Unit,
) {
    var amount by remember(item.id) { mutableStateOf("1") }
    var target by remember(item.id) { mutableStateOf(item.groupId.orEmpty()) }
    var menu by remember(item.id) { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                PartImagePreview(item.imageUrl)
                Column(Modifier.weight(1f)) {
                    Text(item.name, style = MaterialTheme.typography.titleSmall)
                    Text(locationName ?: "待分配分类", style = MaterialTheme.typography.bodySmall)
                }
            }
            Text("${item.quantity} ${item.unit}${item.sku?.let { " · $it" } ?: ""}", style = MaterialTheme.typography.bodyMedium)
            item.description?.takeIf(String::isNotBlank)?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            if (item.quantity <= item.minStock) Text("低于最低库存预警（${item.minStock}）", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall)
            OutlinedTextField(amount, { amount = it }, label = { Text("数量") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { onMovement(amount, false) }) { Text("入库") }
                Button(onClick = { onMovement(amount, true) }) { Text("出库") }
                TextButton(onClick = onEdit) { Text("编辑") }
                TextButton(onClick = onDelete) { Text("删除") }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box {
                    TextButton(onClick = { menu = true }) { Text("转移到：${groupOptions.firstOrNull { it.id == target }?.path ?: "选择分类"}") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        groupOptions.forEach { option -> DropdownMenuItem(text = { Text(option.path) }, onClick = { target = option.id; menu = false }) }
                    }
                }
                TextButton(onClick = { onMove(target) }, enabled = target.isNotBlank() && target != item.groupId) { Text("确认转移") }
            }
        }
    }
}

@Composable
private fun PartImagePreview(url: String?) {
    val bitmap by produceState<Bitmap?>(initialValue = null, url) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val source = url?.takeIf { it.startsWith("https://") || it.startsWith("http://") } ?: return@runCatching null
                URL(source).openConnection().apply { connectTimeout = 4000; readTimeout = 4000 }.getInputStream().use(BitmapFactory::decodeStream)
            }.getOrNull()
        }
    }
    Box(Modifier.size(64.dp).background(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.shapes.small), contentAlignment = Alignment.Center) {
        if (bitmap != null) Image(bitmap!!.asImageBitmap(), contentDescription = "零件预览图", modifier = Modifier.fillMaxSize())
        else Icon(Icons.Outlined.Inventory2, contentDescription = "零件图片占位", tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun EmptyInventoryHint(text: String) {
    Card(Modifier.fillMaxWidth()) { Text(text, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium) }
}

@Composable
private fun ColorWheelPicker(value: String, onValueChange: (String) -> Unit) {
    val colors = listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red)
    val selectedHsv = remember(value) {
        runCatching {
            FloatArray(3).also { hsv ->
                android.graphics.Color.colorToHSV(android.graphics.Color.parseColor(value), hsv)
            }
        }.getOrDefault(floatArrayOf(0f, 0f, 1f))
    }
    androidx.compose.foundation.Canvas(
        Modifier.size(168.dp).pointerInput(Unit) {
            detectTapGestures { point ->
                val centerX = size.width / 2f
                val centerY = size.height / 2f
                val dx = point.x - centerX
                val dy = point.y - centerY
                val radius = minOf(centerX, centerY)
                val saturation = (hypot(dx.toDouble(), dy.toDouble()).toFloat() / radius).coerceIn(0f, 1f)
                val hue = ((atan2(dy.toDouble(), dx.toDouble()) * 180.0 / PI) + 360.0) % 360.0
                val argb = Color.hsv(hue.toFloat(), saturation, 1f).toArgb()
                onValueChange(String.format(Locale.US, "#%06X", argb and 0xFFFFFF))
            }
        },
    ) {
        val radius = minOf(size.width, size.height) / 2f
        drawCircle(androidx.compose.ui.graphics.Brush.sweepGradient(colors), radius)
        val angle = selectedHsv[0].toDouble() * PI / 180.0
        val selectorRadius = radius * selectedHsv[1]
        val center = androidx.compose.ui.geometry.Offset(
            x = size.width / 2f + (kotlin.math.cos(angle) * selectorRadius).toFloat(),
            y = size.height / 2f + (kotlin.math.sin(angle) * selectorRadius).toFloat(),
        )
        drawCircle(Color.White, 7.dp.toPx(), center, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.dp.toPx()))
    }
}
