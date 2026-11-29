package com.componentvault.android.ui.screen

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.componentvault.android.data.InventoryDatabaseHelper
import com.componentvault.android.data.enqueueEntity
import com.componentvault.android.data.randomId
import com.componentvault.android.data.WarehouseTreeRepository
import com.componentvault.android.data.utcNow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class LocalInventoryGroup(val id: String, val name: String, val parentId: String?, val type: String, val source: String, val sourceKey: String?)
private data class LocalFilament(val id: String, val material: String, val brand: String, val color: String, val colorHex: String?, val remaining: String, val initial: String, val diameter: String, val sku: String?, val spoolWeight: String?, val note: String?, val groupId: String?)
private data class LocalMiscItem(val id: String, val name: String, val sku: String?, val groupId: String?, val quantity: Int, val unit: String, val description: String?, val minStock: Int)

@Composable
internal fun TypedInventoryScreen(contentPadding: PaddingValues, onPrintGroupLabel: (String, String) -> Unit = { _, _ -> }) {
    val context = LocalContext.current
    val helper = remember { InventoryDatabaseHelper(context.applicationContext) }
    val scope = rememberCoroutineScope()
    var refresh by remember { mutableIntStateOf(0) }
    var selectedTab by remember { mutableStateOf("filament") }
    var groups by remember { mutableStateOf(emptyList<LocalInventoryGroup>()) }
    var filaments by remember { mutableStateOf(emptyList<LocalFilament>()) }
    var miscItems by remember { mutableStateOf(emptyList<LocalMiscItem>()) }
    var message by remember { mutableStateOf<String?>(null) }
    var filamentMaterial by remember { mutableStateOf("PLA") }
    var filamentBrand by remember { mutableStateOf("") }
    var filamentColor by remember { mutableStateOf("") }
    var filamentHex by remember { mutableStateOf("#FFFFFF") }
    var filamentWeight by remember { mutableStateOf("1000") }
    var filamentRemaining by remember { mutableStateOf("1000") }
    var filamentDiameter by remember { mutableStateOf("1.75") }
    var filamentSku by remember { mutableStateOf("") }
    var filamentSpoolWeight by remember { mutableStateOf("") }
    var filamentNote by remember { mutableStateOf("") }
    var editingFilamentId by remember { mutableStateOf<String?>(null) }
    var miscName by remember { mutableStateOf("") }
    var miscSku by remember { mutableStateOf("") }
    var miscUnit by remember { mutableStateOf("件") }
    var miscQuantity by remember { mutableStateOf("0") }
    var miscGroup by remember { mutableStateOf("") }
    var miscGroupMenuExpanded by remember { mutableStateOf(false) }
    var miscDescription by remember { mutableStateOf("") }
    var miscMinStock by remember { mutableStateOf("0") }
    var editingMiscId by remember { mutableStateOf<String?>(null) }

    DisposableEffect(helper) { onDispose { helper.close() } }
    LaunchedEffect(refresh) {
        val snapshot = withContext(Dispatchers.IO) {
            val db = helper.readableDatabase
            val loadedGroups = mutableListOf<LocalInventoryGroup>()
            db.rawQuery("SELECT id,name,parent_id,inventory_type,source,source_key FROM inventory_groups WHERE deleted=0 ORDER BY inventory_type,sort_order,name", null).use { c ->
                while (c.moveToNext()) loadedGroups += LocalInventoryGroup(c.getString(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4), c.getString(5))
            }
            val loadedFilaments = mutableListOf<LocalFilament>()
            db.rawQuery("SELECT id,material,brand,color_name,color_hex,remaining_weight_g,initial_weight_g,diameter_mm,sku,spool_weight_g,note,group_id FROM filament_inventory WHERE deleted=0 ORDER BY brand,material,color_name", null).use { c ->
                while (c.moveToNext()) loadedFilaments += LocalFilament(c.getString(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4), c.getString(5), c.getString(6), c.getString(7), c.getString(8), c.getString(9), c.getString(10), c.getString(11))
            }
            val loadedMisc = mutableListOf<LocalMiscItem>()
            db.rawQuery("SELECT id,name,sku,group_id,quantity,unit,description,min_stock FROM misc_inventory WHERE deleted=0 ORDER BY name", null).use { c ->
                while (c.moveToNext()) loadedMisc += LocalMiscItem(c.getString(0), c.getString(1), c.getString(2), c.getString(3), c.getInt(4), c.getString(5), c.getString(6), c.getInt(7))
            }
            Triple(loadedGroups, loadedFilaments, loadedMisc)
        }
        groups = snapshot.first; filaments = snapshot.second; miscItems = snapshot.third
    }

    fun mutate(action: (SQLiteDatabase) -> Unit) {
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    helper.writableDatabase.beginTransaction()
                    try { action(helper.writableDatabase); helper.writableDatabase.setTransactionSuccessful() }
                    finally { helper.writableDatabase.endTransaction() }
                }
                message = "已保存，本地变更已加入同步队列。"
                refresh++
            } catch (error: Exception) { message = error.message ?: "库存操作失败" }
        }
    }

    Column(Modifier.fillMaxSize().padding(contentPadding).padding(12.dp)) {
        Text("耗材库存", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("filament" to "3D 打印耗材", "misc" to "其他零件").forEach { (key, label) ->
                FilterChip(selected = selectedTab == key, onClick = { selectedTab = key }, label = { Text(label) })
            }
        }
        message?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 6.dp)) }
        when (selectedTab) {
            "filament" -> {
                Card(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                    Column(Modifier.padding(12.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("添加 3D 打印耗材卷", style = MaterialTheme.typography.titleMedium)
                        OutlinedTextField(filamentMaterial, { filamentMaterial = it }, label = { Text("材料类型") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                        OutlinedTextField(filamentBrand, { filamentBrand = it }, label = { Text("品牌") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                        OutlinedTextField(filamentColor, { filamentColor = it }, label = { Text("颜色") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                        OutlinedTextField(filamentHex, { filamentHex = it.uppercase() }, label = { Text("颜色 HEX") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                        ColorWheelPicker(value = filamentHex, onValueChange = { filamentHex = it })
                        OutlinedTextField(filamentWeight, { filamentWeight = it }, label = { Text("初始净重（g）") }, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
                        OutlinedTextField(filamentRemaining, { filamentRemaining = it }, label = { Text("当前余量（g）") }, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
                        OutlinedTextField(filamentDiameter, { filamentDiameter = it }, label = { Text("线径（mm）") }, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
                        OutlinedTextField(filamentSku, { filamentSku = it }, label = { Text("耗材编号（可选）") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                        OutlinedTextField(filamentSpoolWeight, { filamentSpoolWeight = it }, label = { Text("空卷重量（g，可选）") }, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
                        OutlinedTextField(filamentNote, { filamentNote = it }, label = { Text("备注（可选）") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                        Button(onClick = {
                            val weight = filamentWeight.toBigDecimalOrNull()
                            val remaining = filamentRemaining.toBigDecimalOrNull()
                            val diameter = filamentDiameter.toBigDecimalOrNull()
                            if (filamentBrand.isBlank() || filamentColor.isBlank() || weight == null || remaining == null || diameter == null || weight <= java.math.BigDecimal.ZERO || remaining < java.math.BigDecimal.ZERO || remaining > weight || diameter <= java.math.BigDecimal.ZERO) message = "请检查品牌、颜色、重量和线径"
                            else {
                                val id = editingFilamentId ?: "filament-${randomId()}"; val now = utcNow()
                                mutate { db ->
                                    val previous = if (editingFilamentId != null) db.rawQuery("SELECT remaining_weight_g FROM filament_inventory WHERE id=? AND deleted=0", arrayOf(id)).use { c -> check(c.moveToFirst()); c.getString(0).toBigDecimal() } else null
                                    val groupId = WarehouseTreeRepository.ensureFilamentLeaf(db, filamentBrand.trim(), filamentMaterial.trim(), now)
                                    db.insertWithOnConflict("filament_inventory", null, ContentValues().apply { put("id", id); put("material", filamentMaterial.trim()); put("brand", filamentBrand.trim()); put("color_name", filamentColor.trim()); put("color_hex", filamentHex.takeIf { it.matches(Regex("^#[0-9a-fA-F]{6}$")) }); put("diameter_mm", diameter.stripTrailingZeros().toPlainString()); put("initial_weight_g", weight.stripTrailingZeros().toPlainString()); put("remaining_weight_g", remaining.stripTrailingZeros().toPlainString()); put("spool_weight_g", filamentSpoolWeight.toBigDecimalOrNull()?.stripTrailingZeros()?.toPlainString()); put("sku", filamentSku.trim().ifBlank { null }); put("note", filamentNote.trim().ifBlank { null }); put("group_id", groupId); put("updated_at", now); put("deleted", 0) }, SQLiteDatabase.CONFLICT_REPLACE)
                                    enqueueEntity(db, "inventory_group", groupId, now)
                                    enqueueEntity(db, "filament", id, now)
                                    if (previous == null) {
                                        val movementId = "move-${randomId()}"
                                        db.insertOrThrow("typed_inventory_movements", null, ContentValues().apply { put("id", movementId); put("inventory_type", "filament"); put("item_id", id); put("movement_type", "inbound"); put("quantity", remaining.stripTrailingZeros().toPlainString()); put("unit", "g"); put("reason", "初始入库"); put("happened_at", now); put("updated_at", now); put("deleted", 0) })
                                        enqueueEntity(db, "typed_inventory_movement", movementId, now)
                                    } else if (previous != remaining) {
                                        val delta = remaining - previous
                                        val movementId = "move-${randomId()}"
                                        db.insertOrThrow("typed_inventory_movements", null, ContentValues().apply { put("id", movementId); put("inventory_type", "filament"); put("item_id", id); put("movement_type", "adjustment"); put("quantity", delta.stripTrailingZeros().toPlainString()); put("unit", "g"); put("reason", "编辑耗材时调整余量"); put("happened_at", now); put("updated_at", now); put("deleted", 0) })
                                        enqueueEntity(db, "typed_inventory_movement", movementId, now)
                                    }
                                }
                                filamentBrand = ""; filamentColor = ""; filamentSku = ""; filamentSpoolWeight = ""; filamentNote = ""; editingFilamentId = null
                                filamentHex = "#FFFFFF"; filamentWeight = "1000"; filamentRemaining = "1000"; filamentDiameter = "1.75"
                            }
                        }, enabled = filamentBrand.isNotBlank() && filamentColor.isNotBlank()) { Text(if (editingFilamentId == null) "入库耗材" else "保存耗材") }
                        if (editingFilamentId != null) TextButton(onClick = { editingFilamentId = null; filamentBrand = ""; filamentColor = ""; filamentSku = ""; filamentSpoolWeight = ""; filamentNote = ""; filamentHex = "#FFFFFF"; filamentWeight = "1000"; filamentRemaining = "1000"; filamentDiameter = "1.75" }) { Text("取消编辑") }
                    }
                }
                Spacer(Modifier.height(8.dp))
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(filaments, key = { it.id }) { item -> FilamentCard(item, onEdit = { editingFilamentId = item.id; filamentMaterial = item.material; filamentBrand = item.brand; filamentColor = item.color; filamentHex = item.colorHex ?: "#FFFFFF"; filamentWeight = item.initial; filamentRemaining = item.remaining; filamentDiameter = item.diameter; filamentSku = item.sku ?: ""; filamentSpoolWeight = item.spoolWeight ?: ""; filamentNote = item.note ?: "" }, onDelete = {
                        val now = utcNow(); mutate { db -> db.execSQL("UPDATE filament_inventory SET deleted=1,updated_at=? WHERE id=?", arrayOf(now,item.id)); enqueueEntity(db, "filament", item.id, now) }
                    }, onMovement = { amount, outbound ->
                        val value = amount.toBigDecimalOrNull()
                        if (value == null || value <= java.math.BigDecimal.ZERO) { message = "请输入正数克数"; return@FilamentCard }
                        val now = utcNow(); val movementId = "move-${randomId()}"
                        mutate { db ->
                            val current = db.rawQuery("SELECT remaining_weight_g,initial_weight_g FROM filament_inventory WHERE id=? AND deleted=0", arrayOf(item.id)).use { c -> check(c.moveToFirst()); c.getString(0).toBigDecimal() to c.getString(1).toBigDecimal() }
                            val next = current.first + if (outbound) -value else value
                            check(next >= java.math.BigDecimal.ZERO && next <= current.second) { "余量超出允许范围" }
                            db.execSQL("UPDATE filament_inventory SET remaining_weight_g=?,updated_at=? WHERE id=?", arrayOf(next.stripTrailingZeros().toPlainString(), now, item.id))
                            enqueueEntity(db, "filament", item.id, now)
                            db.insertOrThrow("typed_inventory_movements", null, ContentValues().apply { put("id", movementId); put("inventory_type", "filament"); put("item_id", item.id); put("movement_type", if (outbound) "outbound" else "inbound"); put("quantity", value.stripTrailingZeros().toPlainString()); put("unit", "g"); put("reason", if (outbound) "耗材使用" else "耗材补充"); put("happened_at", now); put("updated_at", now); put("deleted", 0) })
                            enqueueEntity(db, "typed_inventory_movement", movementId, now)
                        }
                    }) }
                }
            }
            "misc" -> {
                Card(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                    Column(Modifier.padding(12.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("添加其他零件", style = MaterialTheme.typography.titleMedium)
                        OutlinedTextField(miscName, { miscName = it }, label = { Text("物品名称") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                        OutlinedTextField(miscSku, { miscSku = it }, label = { Text("编号（可选）") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                        OutlinedTextField(miscUnit, { miscUnit = it }, label = { Text("计量单位") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                        OutlinedTextField(miscQuantity, { miscQuantity = it }, label = { Text(if (editingMiscId == null) "初始数量" else "当前数量（通过出入库调整）") }, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, readOnly = editingMiscId != null)
                        Text("所属分类", style = MaterialTheme.typography.labelLarge)
                        Box {
                            OutlinedButton(onClick = { miscGroupMenuExpanded = true }, modifier = Modifier.fillMaxWidth()) {
                                Text(groups.firstOrNull { it.id == miscGroup }?.let { miscGroupPath(groups, it) } ?: "")
                            }
                            DropdownMenu(expanded = miscGroupMenuExpanded, onDismissRequest = { miscGroupMenuExpanded = false }) {
                                groups.filter { it.type == "misc" && it.rootWarehouseId(groups) == WarehouseTreeRepository.MISC_ROOT_ID && groups.countAncestors(it) == 2 }.forEach { group ->
                                    DropdownMenuItem(text = { Text(miscGroupPath(groups, group)) }, onClick = { miscGroup = group.id; miscGroupMenuExpanded = false })
                                }
                            }
                        }
                        OutlinedTextField(miscDescription, { miscDescription = it }, label = { Text("描述（可选）") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                        OutlinedTextField(miscMinStock, { miscMinStock = it }, label = { Text("最低库存预警") }, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
                        Button(onClick = {
                            val quantity = miscQuantity.toIntOrNull(); val minimum = miscMinStock.toIntOrNull()
                            if (miscName.isBlank() || quantity == null || quantity < 0 || minimum == null || minimum < 0) message = "请检查物品名称、数量和预警值"
                            else {
                                val id = editingMiscId ?: "misc-${randomId()}"; val now = utcNow()
                                mutate { db ->
                                    val group = miscGroup.trim().ifBlank { WarehouseTreeRepository.ensureMiscDefaultLeaf(db, now) }
                                    check(db.rawQuery("SELECT 1 FROM inventory_groups WHERE id=? AND inventory_type='misc' AND deleted=0", arrayOf(group)).use { it.moveToFirst() }) { "分类不存在" }
                                    if (editingMiscId != null) {
                                        db.execSQL("UPDATE misc_inventory SET sku=?,name=?,description=?,group_id=?,unit=?,min_stock=?,updated_at=? WHERE id=?", arrayOf(miscSku.trim().ifBlank { null },miscName.trim(),miscDescription.trim().ifBlank { null },group,miscUnit.trim().ifBlank { "件" },minimum,now,id))
                                    } else {
                                        db.insertOrThrow("misc_inventory", null, ContentValues().apply { put("id", id); put("sku", miscSku.trim().ifBlank { null }); put("name", miscName.trim()); put("description", miscDescription.trim().ifBlank { null }); put("group_id", group); put("unit", miscUnit.trim().ifBlank { "件" }); put("quantity", quantity); put("min_stock", minimum); put("updated_at", now); put("deleted", 0) })
                                        if (quantity > 0) {
                                            val movementId = "move-${randomId()}"
                                            db.insertOrThrow("typed_inventory_movements", null, ContentValues().apply { put("id", movementId); put("inventory_type", "misc"); put("item_id", id); put("movement_type", "inbound"); put("quantity", quantity.toString()); put("unit", miscUnit.trim().ifBlank { "件" }); put("reason", "初始入库"); put("destination_group_id", group); put("happened_at", now); put("updated_at", now); put("deleted", 0) })
                                            enqueueEntity(db, "typed_inventory_movement", movementId, now)
                                        }
                                    }
                                    enqueueEntity(db, "misc_item", id, now)
                                }
                                miscName = ""; miscSku = ""; miscQuantity = "0"; miscDescription = ""; miscMinStock = "0"; miscUnit = "件"; miscGroup = ""; editingMiscId = null
                            }
                        }, enabled = miscName.isNotBlank()) { Text(if (editingMiscId == null) "入库物品" else "保存物品") }
                        if (editingMiscId != null) TextButton(onClick = { editingMiscId = null; miscName = ""; miscSku = ""; miscQuantity = "0"; miscDescription = ""; miscMinStock = "0"; miscUnit = "件"; miscGroup = "" }) { Text("取消编辑") }
                    }
                }
                Spacer(Modifier.height(8.dp))
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(miscItems, key = { it.id }) { item -> MiscCard(item, groups.filter { it.type == "misc" && it.rootWarehouseId(groups) == WarehouseTreeRepository.MISC_ROOT_ID && groups.countAncestors(it) == 2 }, onEdit = { editingMiscId = item.id; miscName = item.name; miscSku = item.sku ?: ""; miscQuantity = item.quantity.toString(); miscUnit = item.unit; miscGroup = item.groupId ?: ""; miscDescription = item.description ?: ""; miscMinStock = item.minStock.toString() }, onDelete = {
                        val now = utcNow(); mutate { db -> db.execSQL("UPDATE misc_inventory SET deleted=1,updated_at=? WHERE id=?", arrayOf(now,item.id)); enqueueEntity(db, "misc_item", item.id, now) }
                    }, onMoveGroup = { target ->
                        val now = utcNow(); val movementId = "move-${randomId()}"
                        mutate { db ->
                            val source = item.groupId
                            db.execSQL("UPDATE misc_inventory SET group_id=?,updated_at=? WHERE id=?", arrayOf(target.ifBlank { null },now,item.id))
                            enqueueEntity(db, "misc_item", item.id, now)
                            db.insertOrThrow("typed_inventory_movements", null, ContentValues().apply { put("id", movementId); put("inventory_type", "misc"); put("item_id", item.id); put("movement_type", "adjustment"); put("quantity", "0"); put("unit", item.unit); put("reason", "库存区域转移"); put("source_group_id", source); put("destination_group_id", target.ifBlank { null }); put("happened_at", now); put("updated_at", now); put("deleted", 0) })
                            enqueueEntity(db, "typed_inventory_movement", movementId, now)
                        }
                    }, onMovement = { amount, outbound ->
                        val value = amount.toIntOrNull()
                        if (value == null || value <= 0) { message = "请输入正整数"; return@MiscCard }
                        val now = utcNow(); val movementId = "move-${randomId()}"
                        mutate { db ->
                            val current = db.rawQuery("SELECT quantity FROM misc_inventory WHERE id=? AND deleted=0", arrayOf(item.id)).use { c -> check(c.moveToFirst()); c.getInt(0) }
                            val next = current + if (outbound) -value else value
                            check(next >= 0) { "库存不足" }
                            db.execSQL("UPDATE misc_inventory SET quantity=?,updated_at=? WHERE id=?", arrayOf(next, now, item.id))
                            enqueueEntity(db, "misc_item", item.id, now)
                            db.insertOrThrow("typed_inventory_movements", null, ContentValues().apply { put("id", movementId); put("inventory_type", "misc"); put("item_id", item.id); put("movement_type", if (outbound) "outbound" else "inbound"); put("quantity", value.toString()); put("unit", item.unit); put("reason", if (outbound) "物品出库" else "物品入库"); put("source_group_id", item.groupId); put("destination_group_id", item.groupId); put("happened_at", now); put("updated_at", now); put("deleted", 0) })
                            enqueueEntity(db, "typed_inventory_movement", movementId, now)
                        }
                    }) }
                }
            }
        }
    }


}

@Composable
private fun FilamentCard(item: LocalFilament, onEdit: () -> Unit, onDelete: () -> Unit, onMovement: (String, Boolean) -> Unit) {
    var quantity by remember(item.id) { mutableStateOf("100") }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Text("${item.material} · ${item.brand} · ${item.color}", style = MaterialTheme.typography.titleSmall)
            Text("余量 ${item.remaining} g / ${item.initial} g · ${item.diameter} mm", style = MaterialTheme.typography.bodyMedium)
            item.sku?.takeIf { it.isNotBlank() }?.let { Text("编号：$it", style = MaterialTheme.typography.bodySmall) }
            OutlinedTextField(quantity, { quantity = it }, label = { Text("重量 g") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { onMovement(quantity, true) }) { Text("补充入库") }
                Button(onClick = { onMovement(quantity, false) }) { Text("使用消耗") }
                TextButton(onClick = onEdit) { Text("编辑") }
                TextButton(onClick = onDelete) { Text("删除") }
            }
        }
    }
}

@Composable
private fun MiscCard(item: LocalMiscItem, groups: List<LocalInventoryGroup>, onEdit: () -> Unit, onDelete: () -> Unit, onMoveGroup: (String) -> Unit, onMovement: (String, Boolean) -> Unit) {
    var quantity by remember(item.id) { mutableStateOf("1") }
    var targetGroup by remember(item.id) { mutableStateOf(item.groupId ?: "") }
    var groupMenuExpanded by remember(item.id) { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Text(item.name, style = MaterialTheme.typography.titleSmall)
            Text("${item.quantity} ${item.unit}${item.sku?.let { " · $it" } ?: ""}", style = MaterialTheme.typography.bodyMedium)
            item.description?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            if (item.quantity <= item.minStock) Text("低于最低库存预警（${item.minStock}）", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall)
            OutlinedTextField(quantity, { quantity = it }, label = { Text("数量") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { onMovement(quantity, true) }) { Text("入库") }
                Button(onClick = { onMovement(quantity, false) }) { Text("出库") }
                TextButton(onClick = onEdit) { Text("编辑") }
                TextButton(onClick = onDelete) { Text("删除") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box {
                    TextButton(onClick = { groupMenuExpanded = true }) { Text(groups.firstOrNull { it.id == targetGroup }?.name.orEmpty()) }
                    DropdownMenu(expanded = groupMenuExpanded, onDismissRequest = { groupMenuExpanded = false }) {
                        groups.forEach { group -> DropdownMenuItem(text = { Text("${"　".repeat(groups.countAncestors(group))}${group.name}") }, onClick = { targetGroup = group.id; groupMenuExpanded = false }) }
                    }
                }
                TextButton(onClick = { onMoveGroup(targetGroup) }, enabled = targetGroup != (item.groupId ?: "")) { Text("转移分类") }
            }
        }
    }
}


@Composable
private fun ColorWheelPicker(value: String, onValueChange: (String) -> Unit) {
    val hues = listOf(
        Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red,
    )
    Canvas(Modifier.size(168.dp).pointerInput(Unit) {
        detectTapGestures { point ->
            val center = Offset(size.width / 2f, size.height / 2f)
            val dx = point.x - center.x
            val dy = point.y - center.y
            val radius = minOf(size.width, size.height) / 2f
            val distance = kotlin.math.sqrt(dx * dx + dy * dy)
            if (distance <= radius) {
                val hue = ((Math.toDegrees(kotlin.math.atan2(dy.toDouble(), dx.toDouble())) + 360.0) % 360.0).toFloat()
                val saturation = (distance / radius).coerceIn(0f, 1f)
                val chosen = Color.hsv(hue, saturation, 1f)
                val hex = "#%02X%02X%02X".format(
                    (chosen.red * 255).toInt().coerceIn(0, 255),
                    (chosen.green * 255).toInt().coerceIn(0, 255),
                    (chosen.blue * 255).toInt().coerceIn(0, 255),
                )
                onValueChange(hex)
            }
        }
    }) {
        val radius = minOf(size.width, size.height) / 2f
        drawCircle(brush = Brush.sweepGradient(hues), radius = radius)
        drawCircle(color = Color.White, radius = radius, style = Stroke(width = 2.dp.toPx()))
        val hsv = FloatArray(3)
        runCatching { android.graphics.Color.colorToHSV(android.graphics.Color.parseColor(value), hsv) }
        val angle = Math.toRadians(hsv[0].toDouble())
        val markerRadius = radius * hsv[1]
        val marker = Offset(size.width / 2f + kotlin.math.cos(angle).toFloat() * markerRadius, size.height / 2f + kotlin.math.sin(angle).toFloat() * markerRadius)
        drawCircle(color = Color.White, radius = 8.dp.toPx(), center = marker, style = Stroke(width = 2.dp.toPx()))
        drawCircle(color = runCatching { Color(android.graphics.Color.parseColor(value)) }.getOrDefault(Color.White), radius = 5.dp.toPx(), center = marker)
    }
}

private fun miscGroupPath(groups: List<LocalInventoryGroup>, group: LocalInventoryGroup): String {
    val parts = mutableListOf<String>()
    var current: LocalInventoryGroup? = group
    val seen = mutableSetOf<String>()
    while (current != null && seen.add(current.id)) {
        if (current.id !in setOf(WarehouseTreeRepository.MISC_ROOT_ID, WarehouseTreeRepository.FILAMENT_ROOT_ID)) parts.add(0, current.name)
        current = groups.firstOrNull { it.id == current?.parentId }
    }
    return parts.joinToString(" / ")
}

private fun LocalInventoryGroup.rootWarehouseId(groups: List<LocalInventoryGroup>): String? {
    var current: LocalInventoryGroup? = this
    val seen = mutableSetOf<String>()
    while (current != null && seen.add(current.id)) {
        if (current.id in setOf(WarehouseTreeRepository.MISC_ROOT_ID, WarehouseTreeRepository.FILAMENT_ROOT_ID)) return current.id
        current = groups.firstOrNull { it.id == current?.parentId }
    }
    return null
}

private fun List<LocalInventoryGroup>.countAncestors(group: LocalInventoryGroup): Int {
    var current = group; var depth = 0; val seen = mutableSetOf<String>()
    while (current.parentId != null && seen.add(current.id)) {
        current = firstOrNull { it.id == current.parentId } ?: break
        depth++
    }
    return depth
}
