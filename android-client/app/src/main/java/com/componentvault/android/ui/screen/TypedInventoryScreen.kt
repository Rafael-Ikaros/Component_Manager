package com.componentvault.android.ui.screen

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.componentvault.android.data.InventoryDatabaseHelper
import com.componentvault.android.data.InventoryClassificationService
import com.componentvault.android.data.enqueueEntity
import com.componentvault.android.data.randomId
import com.componentvault.android.data.utcNow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class LocalInventoryGroup(val id: String, val name: String, val parentId: String?, val type: String, val source: String, val sourceKey: String?)
private data class LocalFilament(val id: String, val material: String, val brand: String, val color: String, val colorHex: String?, val remaining: String, val initial: String, val diameter: String, val sku: String?, val spoolWeight: String?, val note: String?)
private data class LocalMiscItem(val id: String, val name: String, val sku: String?, val groupId: String?, val quantity: Int, val unit: String, val description: String?, val minStock: Int)

@Composable
internal fun TypedInventoryScreen(contentPadding: PaddingValues, onPrintGroupLabel: (String, String) -> Unit = { _, _ -> }) {
    val context = LocalContext.current
    val helper = remember { InventoryDatabaseHelper(context.applicationContext) }
    val scope = rememberCoroutineScope()
    var refresh by remember { mutableIntStateOf(0) }
    var selectedTab by remember { mutableStateOf("component") }
    var groups by remember { mutableStateOf(emptyList<LocalInventoryGroup>()) }
    var filaments by remember { mutableStateOf(emptyList<LocalFilament>()) }
    var miscItems by remember { mutableStateOf(emptyList<LocalMiscItem>()) }
    var message by remember { mutableStateOf<String?>(null) }
    val migrationPreferences = remember { context.getSharedPreferences("component_vault_inventory", Context.MODE_PRIVATE) }
    var migrationDialogVisible by remember { mutableStateOf(migrationPreferences.getBoolean("legacy_classification_migration_pending", false)) }
    var groupName by remember { mutableStateOf("") }
    var groupParent by remember { mutableStateOf("lcsc-component-library") }
    var editingGroupId by remember { mutableStateOf<String?>(null) }
    var editingGroupName by remember { mutableStateOf("") }
    var assignmentSku by remember { mutableStateOf("") }
    var assignmentGroupId by remember { mutableStateOf("") }
    var assignmentMenuExpanded by remember { mutableStateOf(false) }
    var groupParentMenuExpanded by remember { mutableStateOf(false) }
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
            db.rawQuery("SELECT id,material,brand,color_name,color_hex,remaining_weight_g,initial_weight_g,diameter_mm,sku,spool_weight_g,note FROM filament_inventory WHERE deleted=0 ORDER BY brand,material,color_name", null).use { c ->
                while (c.moveToNext()) loadedFilaments += LocalFilament(c.getString(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4), c.getString(5), c.getString(6), c.getString(7), c.getString(8), c.getString(9), c.getString(10))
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

    Column(Modifier.fillMaxWidth().padding(contentPadding).padding(12.dp)) {
        Text("其他库存", style = MaterialTheme.typography.headlineSmall)
        Text("电子元件分类、3D 打印耗材和零散物品均保存在本机，并通过同步服务跨设备同步。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("component" to "元件分类", "filament" to "3D 耗材", "misc" to "零散物品").forEach { (key, label) ->
                FilterChip(selected = selectedTab == key, onClick = { selectedTab = key }, label = { Text(label) })
            }
        }
        message?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 6.dp)) }
        when (selectedTab) {
            "component" -> {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("元件库 → 元件类型 → 元件封装", style = MaterialTheme.typography.titleMedium)
                        Text("使用本地三级分类树。元件类型和封装均可自定义；封装节点下不再建立第四级分类。", style = MaterialTheme.typography.bodySmall)
                        OutlinedTextField(groupName, { groupName = it }, label = { Text("分类名称") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                        Box {
                            Button(onClick = { groupParentMenuExpanded = true }) {
                                val selectedParent = groups.firstOrNull { it.id == groupParent }
                                Text("父分类：${selectedParent?.name ?: "元件库"}")
                            }
                            DropdownMenu(expanded = groupParentMenuExpanded, onDismissRequest = { groupParentMenuExpanded = false }) {
                                groups.filter { it.type == "component" && groups.countAncestors(it) <= 1 }.forEach { parent ->
                                    DropdownMenuItem(text = { Text("${"　".repeat(groups.countAncestors(parent))}${parent.name}${if (parent.id == "lcsc-component-library") "（添加元件类型）" else "（添加元件封装）"}") }, onClick = {
                                        groupParent = parent.id
                                        groupParentMenuExpanded = false
                                    })
                                }
                            }
                        }
                        Button(onClick = {
                            val name = groupName.trim()
                            if (name.isBlank()) { message = "请输入分类名称" } else {
                                val id = "component-${randomId()}"; val now = utcNow()
                                mutate { db ->
                                    val parent = groupParent.trim().ifBlank { "lcsc-component-library" }
                                    var parentDepth = 0
                                    var cursorId: String? = parent
                                    val visited = mutableSetOf<String>()
                                    while (cursorId != null && cursorId != "lcsc-component-library") {
                                        check(visited.add(cursorId)) { "分类树存在循环" }
                                        cursorId = db.rawQuery("SELECT parent_id FROM inventory_groups WHERE id=? AND inventory_type='component' AND deleted=0", arrayOf(cursorId)).use { c ->
                                            check(c.moveToFirst()) { "父分类不存在" }
                                            if (c.isNull(0)) null else c.getString(0)
                                        }
                                        parentDepth++
                                    }
                                    check(cursorId == "lcsc-component-library" && parentDepth < 2) { "分类最多三级：元件库 → 元件类型 → 元件封装" }
                                    db.insertOrThrow("inventory_groups", null, ContentValues().apply { put("id", id); put("inventory_type", "component"); put("parent_id", parent); put("name", name); put("source", "custom"); put("sort_order", 0); put("updated_at", now); put("deleted", 0) })
                                    enqueueEntity(db, "inventory_group", id, now)
                                }
                                groupName = ""; groupParent = "lcsc-component-library"
                            }
                        }, enabled = groupName.isNotBlank()) { Text("添加分类") }
                        Button(onClick = { classifyExistingComponents(helper, ::mutate) }) { Text("自动分类现有元件") }
                        HorizontalDivider()
                        Text("人工调整元件分类", style = MaterialTheme.typography.titleSmall)
                        OutlinedTextField(assignmentSku, { assignmentSku = it }, label = { Text("元件料号") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                        Box {
                            Button(onClick = { assignmentMenuExpanded = true }, enabled = groups.any { it.type == "component" }) {
                                Text(groups.firstOrNull { it.id == assignmentGroupId }?.name ?: "选择目标分类")
                            }
                            DropdownMenu(expanded = assignmentMenuExpanded, onDismissRequest = { assignmentMenuExpanded = false }) {
                                groups.filter { it.type == "component" && it.id != "lcsc-component-library" }.forEach { group ->
                                    DropdownMenuItem(text = { Text("${"　".repeat(groups.countAncestors(group))}${group.name}") }, onClick = {
                                        assignmentGroupId = group.id
                                        assignmentMenuExpanded = false
                                    })
                                }
                            }
                        }
                        Button(onClick = {
                            val sku = assignmentSku.trim()
                            val target = assignmentGroupId
                            if (sku.isBlank() || target.isBlank()) { message = "请输入料号并选择分类" } else {
                                val now = utcNow()
                                mutate { db ->
                                    val componentId = db.rawQuery("SELECT id FROM components WHERE UPPER(sku)=? AND deleted=0 LIMIT 2", arrayOf(sku.uppercase())).use { c ->
                                        check(c.moveToFirst()) { "没有找到该料号" }
                                        val id = c.getString(0)
                                        check(!c.moveToNext()) { "存在重复料号，请先处理冲突记录" }
                                        id
                                    }
                                    check(db.rawQuery("SELECT 1 FROM inventory_groups WHERE id=? AND inventory_type='component' AND deleted=0", arrayOf(target)).use { it.moveToFirst() }) { "目标分类不存在" }
                                    db.insertWithOnConflict("component_group_assignments", null, ContentValues().apply {
                                        put("component_id", componentId); put("group_id", target); put("classification_method", "manual")
                                        put("confidence", 100); put("updated_at", now); put("deleted", 0)
                                    }, SQLiteDatabase.CONFLICT_REPLACE)
                                    enqueueEntity(db, "component_group_assignment", componentId, now)
                                }
                                assignmentSku = ""
                            }
                        }, enabled = assignmentSku.isNotBlank() && assignmentGroupId.isNotBlank()) { Text("保存人工分类") }
                    }
                }
                Spacer(Modifier.height(8.dp))
                LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(groups.filter { it.type == "component" }, key = { it.id }) { group ->
                        val depth = groups.countAncestors(group)
                        Row(Modifier.fillMaxWidth().padding(start = (depth * 16).dp).padding(vertical = 5.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column(Modifier.weight(1f)) {
                                Text("📁 ${group.name}", style = MaterialTheme.typography.bodyMedium)
                                val levelName = when { group.id == "lcsc-component-library" -> "元件库"; depth == 1 -> "元件类型"; else -> "元件封装" }
                                Text(levelName, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (group.id != "lcsc-component-library") TextButton(onClick = { editingGroupId = group.id; editingGroupName = group.name }) { Text("重命名") }
                            TextButton(onClick = {
                                val pathParts = mutableListOf<String>()
                                var currentGroup: LocalInventoryGroup? = group
                                val seenGroups = mutableSetOf<String>()
                                while (currentGroup != null && seenGroups.add(currentGroup.id)) {
                                    pathParts.add(0, currentGroup.name)
                                    val parentId = currentGroup.parentId
                                    currentGroup = if (parentId.isNullOrBlank()) null else groups.firstOrNull { it.id == parentId }
                                }
                                val path = pathParts.joinToString(" / ")
                                onPrintGroupLabel(group.id, path)
                            }) { Text("打印标签") }
                            if (group.source != "builtin" && group.id != "lcsc-component-library") TextButton(onClick = {
                                val now = utcNow()
                                mutate { db ->
                                    val usage = db.rawQuery("SELECT (SELECT COUNT(*) FROM inventory_groups WHERE parent_id=? AND deleted=0)+(SELECT COUNT(*) FROM component_group_assignments WHERE group_id=? AND deleted=0)", arrayOf(group.id,group.id)).use { c -> c.moveToFirst(); c.getInt(0) }
                                    check(usage == 0) { "分类仍有子分类或元件，请先移动库存后再删除" }
                                    db.execSQL("UPDATE inventory_groups SET deleted=1,updated_at=? WHERE id=?", arrayOf(now,group.id))
                                    enqueueEntity(db, "inventory_group", group.id, now)
                                }
                            }) { Text("删除") }
                        }
                    }
                }
            }
            "filament" -> {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("添加 3D 打印耗材卷", style = MaterialTheme.typography.titleMedium)
                        OutlinedTextField(filamentMaterial, { filamentMaterial = it }, label = { Text("材料类型") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                        OutlinedTextField(filamentBrand, { filamentBrand = it }, label = { Text("品牌") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                        OutlinedTextField(filamentColor, { filamentColor = it }, label = { Text("颜色") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                        OutlinedTextField(filamentHex, { filamentHex = it }, label = { Text("颜色 HEX") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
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
                                    db.insertWithOnConflict("filament_inventory", null, ContentValues().apply { put("id", id); put("material", filamentMaterial.trim()); put("brand", filamentBrand.trim()); put("color_name", filamentColor.trim()); put("color_hex", filamentHex.takeIf { it.matches(Regex("^#[0-9a-fA-F]{6}$")) }); put("diameter_mm", diameter.stripTrailingZeros().toPlainString()); put("initial_weight_g", weight.stripTrailingZeros().toPlainString()); put("remaining_weight_g", remaining.stripTrailingZeros().toPlainString()); put("spool_weight_g", filamentSpoolWeight.toBigDecimalOrNull()?.stripTrailingZeros()?.toPlainString()); put("sku", filamentSku.trim().ifBlank { null }); put("note", filamentNote.trim().ifBlank { null }); put("updated_at", now); put("deleted", 0) }, SQLiteDatabase.CONFLICT_REPLACE)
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
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
            else -> {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("零散物品区域树", style = MaterialTheme.typography.titleMedium)
                        OutlinedTextField(groupName, { groupName = it }, label = { Text("区域名称") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                        OutlinedTextField(groupParent, { groupParent = it }, label = { Text("父区域 ID（留空建立根区域）") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                        Button(onClick = {
                            val name = groupName.trim()
                            if (name.isBlank()) message = "请输入区域名称" else {
                                val id = "misc-${randomId()}"; val now = utcNow()
                                mutate { db ->
                                    val parent = groupParent.trim().ifBlank { null }
                                    if (parent != null) check(db.rawQuery("SELECT 1 FROM inventory_groups WHERE id=? AND inventory_type='misc' AND deleted=0", arrayOf(parent)).use { it.moveToFirst() }) { "父区域不存在" }
                                    db.insertOrThrow("inventory_groups", null, ContentValues().apply { put("id", id); put("inventory_type", "misc"); put("parent_id", parent); put("name", name); put("source", "custom"); put("sort_order", 0); put("updated_at", now); put("deleted", 0) })
                                    enqueueEntity(db, "inventory_group", id, now)
                                }
                                groupName = ""; groupParent = ""
                            }
                        }, enabled = groupName.isNotBlank()) { Text("添加区域") }
                        groups.filter { it.type == "misc" }.forEach { group ->
                            Row(Modifier.fillMaxWidth().padding(start = (groups.countAncestors(group) * 16).dp), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("📁 ${group.name}", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                                if (group.id != "lcsc-component-library") TextButton(onClick = { editingGroupId = group.id; editingGroupName = group.name }) { Text("重命名") }
                                TextButton(onClick = {
                                    val now = utcNow()
                                    mutate { db ->
                                        val usage = db.rawQuery("SELECT (SELECT COUNT(*) FROM inventory_groups WHERE parent_id=? AND deleted=0)+(SELECT COUNT(*) FROM misc_inventory WHERE group_id=? AND deleted=0)", arrayOf(group.id,group.id)).use { c -> c.moveToFirst(); c.getInt(0) }
                                        check(usage == 0) { "区域仍有子区域或物品，请先移动库存后再删除" }
                                        db.execSQL("UPDATE inventory_groups SET deleted=1,updated_at=? WHERE id=?", arrayOf(now,group.id))
                                        enqueueEntity(db, "inventory_group", group.id, now)
                                    }
                                }, enabled = group.source != "builtin" && group.id != "lcsc-component-library") { Text("删除") }
                            }
                        }
                        HorizontalDivider()
                        Text("添加零散物品", style = MaterialTheme.typography.titleMedium)
                        OutlinedTextField(miscName, { miscName = it }, label = { Text("物品名称") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                        OutlinedTextField(miscSku, { miscSku = it }, label = { Text("编号（可选）") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                        OutlinedTextField(miscUnit, { miscUnit = it }, label = { Text("计量单位") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                        OutlinedTextField(miscQuantity, { miscQuantity = it }, label = { Text(if (editingMiscId == null) "初始数量" else "当前数量（通过出入库调整）") }, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, readOnly = editingMiscId != null)
                        OutlinedTextField(miscGroup, { miscGroup = it }, label = { Text("库存区域 ID（可选）") }, modifier = Modifier.fillMaxWidth(), singleLine = true, readOnly = editingMiscId != null)
                        OutlinedTextField(miscDescription, { miscDescription = it }, label = { Text("描述（可选）") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                        OutlinedTextField(miscMinStock, { miscMinStock = it }, label = { Text("最低库存预警") }, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
                        Button(onClick = {
                            val quantity = miscQuantity.toIntOrNull(); val minimum = miscMinStock.toIntOrNull()
                            if (miscName.isBlank() || quantity == null || quantity < 0 || minimum == null || minimum < 0) message = "请检查物品名称、数量和预警值"
                            else {
                                val id = editingMiscId ?: "misc-${randomId()}"; val now = utcNow()
                                mutate { db ->
                                    val group = miscGroup.trim().ifBlank { null }
                                    if (group != null) check(db.rawQuery("SELECT 1 FROM inventory_groups WHERE id=? AND inventory_type='misc' AND deleted=0", arrayOf(group)).use { it.moveToFirst() }) { "区域不存在" }
                                    if (editingMiscId != null) {
                                        db.execSQL("UPDATE misc_inventory SET sku=?,name=?,description=?,unit=?,min_stock=?,updated_at=? WHERE id=?", arrayOf(miscSku.trim().ifBlank { null },miscName.trim(),miscDescription.trim().ifBlank { null },miscUnit.trim().ifBlank { "件" },minimum,now,id))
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
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(miscItems, key = { it.id }) { item -> MiscCard(item, groups.filter { it.type == "misc" }, onEdit = { editingMiscId = item.id; miscName = item.name; miscSku = item.sku ?: ""; miscQuantity = item.quantity.toString(); miscUnit = item.unit; miscGroup = item.groupId ?: ""; miscDescription = item.description ?: ""; miscMinStock = item.minStock.toString() }, onDelete = {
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
    if (migrationDialogVisible) {
        AlertDialog(
            onDismissRequest = { migrationDialogVisible = false },
            title = { Text("迁移旧版元件分类") },
            text = { Text("检测到旧版元件库存。可以按照元件类别和封装自动建立新版分类关系，保留现有库存数量、流水及实际库位。无法识别的元件会保留待分类状态。") },
            confirmButton = { TextButton(onClick = {
                migrationDialogVisible = false
                classifyExistingComponents(helper) { action ->
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                helper.writableDatabase.beginTransaction()
                                try { action(helper.writableDatabase); helper.writableDatabase.setTransactionSuccessful() }
                                finally { helper.writableDatabase.endTransaction() }
                            }
                            migrationPreferences.edit().putBoolean("legacy_classification_migration_pending", false).apply()
                            message = "旧库存分类迁移已完成。"
                            refresh++
                        } catch (error: Exception) { message = error.message ?: "迁移失败" }
                    }
                }
            }) { Text("确认迁移") } },
            dismissButton = { TextButton(onClick = { migrationDialogVisible = false }) { Text("稍后") } },
        )
    }
    editingGroupId?.let { groupId ->
        AlertDialog(
            onDismissRequest = { editingGroupId = null },
            title = { Text("重命名库存分类") },
            text = { OutlinedTextField(editingGroupName, { editingGroupName = it }, label = { Text("分类名称") }, singleLine = true) },
            confirmButton = { TextButton(onClick = {
                val name = editingGroupName.trim()
                if (name.isNotBlank()) {
                    val now = utcNow()
                    mutate { db ->
                        db.execSQL("UPDATE inventory_groups SET name=?,updated_at=? WHERE id=? AND deleted=0", arrayOf(name,now,groupId))
                        enqueueEntity(db, "inventory_group", groupId, now)
                    }
                }
                editingGroupId = null
            }) { Text("保存") } },
            dismissButton = { TextButton(onClick = { editingGroupId = null }) { Text("取消") } },
        )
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
                    TextButton(onClick = { groupMenuExpanded = true }) { Text(groups.firstOrNull { it.id == targetGroup }?.name ?: "选择存放区域") }
                    DropdownMenu(expanded = groupMenuExpanded, onDismissRequest = { groupMenuExpanded = false }) {
                        DropdownMenuItem(text = { Text("未分配区域") }, onClick = { targetGroup = ""; groupMenuExpanded = false })
                        groups.forEach { group -> DropdownMenuItem(text = { Text("${"　".repeat(groups.countAncestors(group))}${group.name}") }, onClick = { targetGroup = group.id; groupMenuExpanded = false }) }
                    }
                }
                TextButton(onClick = { onMoveGroup(targetGroup) }, enabled = targetGroup != (item.groupId ?: "")) { Text("转移区域") }
            }
        }
    }
}

private fun List<LocalInventoryGroup>.countAncestors(group: LocalInventoryGroup): Int {
    var current = group; var depth = 0; val seen = mutableSetOf<String>()
    while (current.parentId != null && seen.add(current.id)) {
        current = firstOrNull { it.id == current.parentId } ?: break
        depth++
    }
    return depth
}

private fun classifyExistingComponents(helper: InventoryDatabaseHelper, mutate: ((SQLiteDatabase) -> Unit) -> Unit) {
    mutate { db -> InventoryClassificationService.classifyUnassigned(db) }
}
