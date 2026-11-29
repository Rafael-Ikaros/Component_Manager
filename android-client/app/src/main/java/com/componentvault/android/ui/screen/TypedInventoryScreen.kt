package com.componentvault.android.ui.screen

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items as lazyColumnItems
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as lazyGridItems
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.componentvault.android.data.InventoryDatabaseHelper
import com.componentvault.android.data.InventoryImageStore
import com.componentvault.android.data.WarehouseTreeRepository
import com.componentvault.android.data.enqueueEntity
import com.componentvault.android.data.randomId
import com.componentvault.android.data.utcNow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.math.BigDecimal
import org.json.JSONArray
import java.util.Locale

private data class LocalFilament(
    val id: String, val material: String, val brand: String, val color: String,
    val colorHex: String?, val colorStops: List<String>, val remaining: String, val initial: String,
    val minimum: String, val diameter: String, val sku: String?, val spoolWeight: String?, val note: String?, val groupId: String?,
)

private data class LocalMiscItem(
    val id: String, val name: String, val sku: String?, val groupId: String?,
    val quantity: Int, val unit: String, val description: String?, val minStock: Int,
    val imageMarker: String?,
)

@Composable
internal fun TypedInventoryScreen(
    contentPadding: PaddingValues,
    inventoryType: String,
    onPrintGroupLabel: (String, String) -> Unit = { _, _ -> },
    onInventoryChanged: () -> Unit = {},
) {
    val context = LocalContext.current
    val helper = remember { InventoryDatabaseHelper(context.applicationContext) }
    val scope = rememberCoroutineScope()
    val showFilament = inventoryType == "filament"
    var refresh by remember { mutableIntStateOf(0) }
    var groupPaths by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var partGroupOptions by remember { mutableStateOf(emptyList<WarehouseTreeRepository.GroupOption>()) }
    var filamentGroupOptions by remember { mutableStateOf(emptyList<WarehouseTreeRepository.GroupOption>()) }
    var searchQuery by remember { mutableStateOf("") }
    var selectedGroupFilter by remember { mutableStateOf("") }
    var filterMenu by remember { mutableStateOf(false) }
    var filaments by remember { mutableStateOf(emptyList<LocalFilament>()) }
    var parts by remember { mutableStateOf(emptyList<LocalMiscItem>()) }
    var editorVisible by remember { mutableStateOf(false) }
    var editingFilament by remember { mutableStateOf<LocalFilament?>(null) }
    var editingPart by remember { mutableStateOf<LocalMiscItem?>(null) }
    var movementFilament by remember { mutableStateOf<LocalFilament?>(null) }
    var movementPart by remember { mutableStateOf<LocalMiscItem?>(null) }
    var message by remember { mutableStateOf<String?>(null) }

    DisposableEffect(helper) { onDispose { helper.close() } }

    LaunchedEffect(refresh) {
        val snapshot = withContext(Dispatchers.IO) {
            val db = helper.readableDatabase
            val loadedFilaments = mutableListOf<LocalFilament>()
            db.rawQuery(
                "SELECT id,material,brand,color_name,color_hex,color_stops_json,remaining_weight_g,initial_weight_g,min_stock_g,diameter_mm,sku,spool_weight_g,note,group_id FROM filament_inventory WHERE deleted=0 ORDER BY brand,material,color_name",
                null,
            ).use { c ->
                while (c.moveToNext()) loadedFilaments += LocalFilament(
                    c.getString(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4),
                    runCatching { JSONArray(c.getString(5)).let { json -> List(json.length()) { index -> json.getString(index) } } }
                        .getOrDefault(listOfNotNull(c.getString(4))),
                    c.getString(6), c.getString(7), c.getString(8) ?: "0", c.getString(9),
                    c.getString(10), c.getString(11), c.getString(12), c.getString(13),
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
            ).use { c ->
                while (c.moveToNext()) loadedPaths[c.getString(0)] = "${c.getString(1)} / ${c.getString(2)} / ${c.getString(3)}"
            }
            val loadedPartOptions = WarehouseTreeRepository.options(db, WarehouseTreeRepository.PARTS_ROOT_ID)
            val loadedFilamentOptions = WarehouseTreeRepository.options(db, WarehouseTreeRepository.FILAMENT_ROOT_ID)
            Triple(loadedFilaments, loadedParts, Triple(loadedPaths, loadedPartOptions, loadedFilamentOptions))
        }
        filaments = snapshot.first
        parts = snapshot.second
        groupPaths = snapshot.third.first
        partGroupOptions = snapshot.third.second
        filamentGroupOptions = snapshot.third.third
    }

    fun mutate(action: (SQLiteDatabase) -> Unit, onDone: (() -> Unit)? = null) {
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    helper.writableDatabase.use { db ->
                        db.beginTransaction()
                        try {
                            action(db)
                            db.setTransactionSuccessful()
                        } finally {
                            db.endTransaction()
                        }
                    }
                }
                message = "已保存，本地变更已加入同步队列。"
                refresh++
                onInventoryChanged()
                onDone?.invoke()
            } catch (error: Exception) {
                message = error.message ?: "库存操作失败。"
            }
        }
    }

    val activeGroupOptions = if (showFilament) filamentGroupOptions else partGroupOptions
    val normalizedQuery = searchQuery.trim().lowercase(Locale.ROOT)
    val filteredFilaments = filaments.filter { item ->
        (selectedGroupFilter.isBlank() || item.groupId == selectedGroupFilter) &&
            (normalizedQuery.isBlank() || listOf(item.brand, item.material, item.color, item.sku.orEmpty()).any { it.lowercase(Locale.ROOT).contains(normalizedQuery) })
    }
    val filteredParts = parts.filter { item ->
        (selectedGroupFilter.isBlank() || item.groupId == selectedGroupFilter) &&
            (normalizedQuery.isBlank() || listOf(item.name, item.sku.orEmpty(), item.description.orEmpty(), groupPaths[item.groupId].orEmpty()).any { it.lowercase(Locale.ROOT).contains(normalizedQuery) })
    }

    Box(Modifier.fillMaxSize().padding(contentPadding)) {
        Column(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp)) {
            message?.let {
                Text(
                    it,
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(bottom = 6.dp),
                )
            }

            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(if (showFilament) "搜索耗材名称、品牌、颜色或 SKU" else "搜索零件名称、SKU 或描述") },
                singleLine = true,
            )
            Box {
                OutlinedButton(onClick = { filterMenu = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(activeGroupOptions.firstOrNull { it.id == selectedGroupFilter }?.path ?: "全部分类")
                }
                DropdownMenu(expanded = filterMenu, onDismissRequest = { filterMenu = false }) {
                    DropdownMenuItem(text = { Text("全部分类") }, onClick = { selectedGroupFilter = ""; filterMenu = false })
                    activeGroupOptions.forEach { option ->
                        DropdownMenuItem(text = { Text(option.path) }, onClick = { selectedGroupFilter = option.id; filterMenu = false })
                    }
                }
            }

            if (showFilament) {
                val grouped = filteredFilaments.groupBy { item ->
                    item.brand.takeIf(String::isNotBlank) ?: "待分配品牌"
                }.toSortedMap(String.CASE_INSENSITIVE_ORDER)
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 104.dp),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 104.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (filteredFilaments.isEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            EmptyInventoryHint("暂无耗材记录。使用右下角导入按钮，可在导入界面直接创建品牌和耗材种类。")
                        }
                    }
                    grouped.forEach { (brand, itemsInBrand) ->
                        item(key = "filament-brand-$brand", span = { GridItemSpan(maxLineSpan) }) {
                            Text(brand, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 6.dp, bottom = 0.dp))
                        }
                        lazyGridItems(itemsInBrand, key = { it.id }) { item ->
                            FilamentTile(
                                item = item,
                                onOpenDetail = { editingFilament = item; editingPart = null; editorVisible = true },
                                onStockChange = { movementFilament = item },
                            )
                        }
                    }
                }
            } else {
                val grouped = filteredParts.groupBy { item ->
                    groupPaths[item.groupId]?.split(" / ")?.getOrNull(1) ?: "待分配分类"
                }.toSortedMap(String.CASE_INSENSITIVE_ORDER)
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 104.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (filteredParts.isEmpty()) item {
                        EmptyInventoryHint("暂无零件记录。使用右下角导入按钮，可在导入界面直接创建一级和二级分类。")
                    }
                    grouped.forEach { (category, itemsInCategory) ->
                        item(key = "part-category-$category") {
                            Text(category, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp, bottom = 2.dp))
                        }
                        lazyColumnItems(itemsInCategory, key = { it.id }) { item ->
                            PartInventoryCard(
                                item = item,
                                locationName = groupPaths[item.groupId],
                                groupOptions = partGroupOptions,
                                onEdit = { editingPart = item; editingFilament = null; editorVisible = true },
                                onStockChange = { movementPart = item },
                                onDelete = {
                                    val now = utcNow()
                                    mutate(action = { db ->
                                        db.execSQL("UPDATE misc_inventory SET deleted=1,updated_at=? WHERE id=?", arrayOf(now, item.id))
                                        enqueueEntity(db, "misc_item", item.id, now)
                                    })
                                },
                                onMove = { groupId ->
                                    val now = utcNow()
                                    val movementId = "move-${randomId()}"
                                    mutate(action = { db ->
                                        check(WarehouseTreeRepository.isSelectableLeaf(db, WarehouseTreeRepository.PARTS_ROOT_ID, groupId)) {
                                            "请选择零件仓库中已有的二级分类。"
                                        }
                                        db.execSQL("UPDATE misc_inventory SET group_id=?,updated_at=? WHERE id=?", arrayOf(groupId, now, item.id))
                                        enqueueEntity(db, "misc_item", item.id, now)
                                        db.insertOrThrow("typed_inventory_movements", null, ContentValues().apply {
                                            put("id", movementId); put("inventory_type", "misc"); put("item_id", item.id)
                                            put("movement_type", "adjustment"); put("quantity", "0"); put("unit", item.unit)
                                            put("reason", "零件分类转移"); put("source_group_id", item.groupId)
                                            put("destination_group_id", groupId); put("happened_at", now)
                                            put("updated_at", now); put("deleted", 0)
                                        })
                                        enqueueEntity(db, "typed_inventory_movement", movementId, now)
                                    })
                                },
                            )
                        }
                    }
                }
            }
        }

        ExtendedFloatingActionButton(
            onClick = { editingFilament = null; editingPart = null; editorVisible = true },
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
            icon = { Icon(Icons.Outlined.Inventory2, contentDescription = null) },
            text = { Text("导入") },
        )
    }

    if (editorVisible) {
        TypedInventoryEditorDialog(
            type = inventoryType,
            filament = editingFilament,
            part = editingPart,
            onDismiss = { editorVisible = false; editingFilament = null; editingPart = null },
            onSubmit = { rows ->
                val now = utcNow()
                mutate({ db ->
                    rows.forEach { row ->
                        if (showFilament) {
                            val groupId = row.groupId
                            check(groupId != null && WarehouseTreeRepository.isSelectableLeaf(db, WarehouseTreeRepository.FILAMENT_ROOT_ID, groupId)) {
                                "请选择有效的品牌和耗材种类。"
                            }
                            val path = WarehouseTreeRepository.groupPath(db, groupId) ?: error("所选耗材分类已失效。")
                            val brand = path.firstLevelName
                            val material = path.leafName
                            val previous = row.editId?.let { id ->
                                db.rawQuery("SELECT remaining_weight_g FROM filament_inventory WHERE id=? AND deleted=0", arrayOf(id))
                                    .use { c -> check(c.moveToFirst()); c.getString(0).toBigDecimal() }
                            }
                            val id = row.editId ?: "filament-${randomId()}"
                            db.insertWithOnConflict("filament_inventory", null, ContentValues().apply {
                                put("id", id); put("material", material); put("brand", brand)
                                put("color_name", row.name); put("color_hex", row.colorStops.firstOrNull() ?: row.colorHex)
                                put("color_stops_json", if (row.colorStops.size > 1) JSONArray(row.colorStops).toString() else null)
                                put("diameter_mm", row.diameter); put("initial_weight_g", row.initialWeight)
                                put("remaining_weight_g", row.remainingWeight); put("min_stock_g", row.minStock)
                                put("spool_weight_g", row.extra.takeIf(String::isNotBlank))
                                put("sku", row.sku.takeIf(String::isNotBlank)); put("note", row.description.takeIf(String::isNotBlank))
                                put("group_id", groupId); put("updated_at", now); put("deleted", 0)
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
                            check(groupId != null && WarehouseTreeRepository.isSelectableLeaf(db, WarehouseTreeRepository.PARTS_ROOT_ID, groupId)) {
                                "请选择有效的零件一级和二级分类。"
                            }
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
                                    put("id", movementId); put("inventory_type", "misc"); put("item_id", id)
                                    put("movement_type", "inbound"); put("quantity", quantity.toString())
                                    put("unit", row.unit.ifBlank { "件" }); put("reason", "零件初始入库")
                                    put("destination_group_id", groupId); put("happened_at", now)
                                    put("updated_at", now); put("deleted", 0)
                                })
                                enqueueEntity(db, "typed_inventory_movement", movementId, now)
                            }
                        }
                    }
                }, onDone = { editorVisible = false; editingFilament = null; editingPart = null })
            },
        )
    }

    movementFilament?.let { item ->
        FilamentMovementDialog(
            item = item,
            onDismiss = { movementFilament = null },
            onMovement = { amount, outbound ->
                val value = amount.toBigDecimalOrNull()
                if (value == null || value <= BigDecimal.ZERO) {
                    message = "请输入大于零的重量（g）。"
                } else {
                    val now = utcNow()
                    val movementId = "move-${randomId()}"
                    mutate({ db ->
                        val current = db.rawQuery(
                            "SELECT remaining_weight_g,group_id FROM filament_inventory WHERE id=? AND deleted=0",
                            arrayOf(item.id),
                        ).use { c -> check(c.moveToFirst()); c.getString(0).toBigDecimal() to c.getString(1) }
                        val next = current.first + if (outbound) -value else value
                        check(next >= BigDecimal.ZERO) { "耗材余量不能小于零。" }
                        db.execSQL(
                            "UPDATE filament_inventory SET remaining_weight_g=?,updated_at=? WHERE id=?",
                            arrayOf(next.stripTrailingZeros().toPlainString(), now, item.id),
                        )
                        enqueueEntity(db, "filament", item.id, now)
                        db.insertOrThrow("typed_inventory_movements", null, ContentValues().apply {
                            put("id", movementId); put("inventory_type", "filament"); put("item_id", item.id)
                            put("movement_type", if (outbound) "outbound" else "inbound")
                            put("quantity", value.stripTrailingZeros().toPlainString()); put("unit", "g")
                            put("reason", if (outbound) "耗材使用消耗" else "耗材补充入库")
                            put("source_group_id", current.second); put("destination_group_id", current.second)
                            put("happened_at", now); put("updated_at", now); put("deleted", 0)
                        })
                        enqueueEntity(db, "typed_inventory_movement", movementId, now)
                    }, onDone = { movementFilament = null })
                }
            },
        )
    }

    movementPart?.let { item ->
        MiscMovementDialog(
            item = item,
            onDismiss = { movementPart = null },
            onMovement = { amount, outbound ->
                val value = amount.toIntOrNull()
                if (value == null || value <= 0) {
                    message = "请输入正整数。"
                } else {
                    val now = utcNow()
                    val movementId = "move-${randomId()}"
                    mutate(action = { db ->
                        val current = db.rawQuery(
                            "SELECT quantity,group_id FROM misc_inventory WHERE id=? AND deleted=0", arrayOf(item.id),
                        ).use { cursor -> check(cursor.moveToFirst()); cursor.getInt(0) to cursor.getString(1) }
                        val next = current.first + if (outbound) -value else value
                        check(next >= 0) { "库存不足。" }
                        db.execSQL("UPDATE misc_inventory SET quantity=?,updated_at=? WHERE id=?", arrayOf(next, now, item.id))
                        enqueueEntity(db, "misc_item", item.id, now)
                        db.insertOrThrow("typed_inventory_movements", null, ContentValues().apply {
                            put("id", movementId); put("inventory_type", "misc"); put("item_id", item.id)
                            put("movement_type", if (outbound) "outbound" else "inbound")
                            put("quantity", value.toString()); put("unit", item.unit)
                            put("reason", if (outbound) "零件出库" else "零件补充入库")
                            put("source_group_id", current.second); put("destination_group_id", current.second)
                            put("happened_at", now); put("updated_at", now); put("deleted", 0)
                        })
                        enqueueEntity(db, "typed_inventory_movement", movementId, now)
                    }, onDone = { movementPart = null })
                }
            },
        )
    }
}

private data class TypedInventoryImportRow(
    val editId: String? = null,
    val groupId: String? = null,
    val name: String = "",
    val colorHex: String = "#FFFFFF",
    val colorStops: List<String> = listOf("#FFFFFF"),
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
    val scope = rememberCoroutineScope()
    val isFilament = type == "filament"
    val rootId = if (isFilament) WarehouseTreeRepository.FILAMENT_ROOT_ID else WarehouseTreeRepository.PARTS_ROOT_ID
    var groupOptions by remember(type) { mutableStateOf(emptyList<WarehouseTreeRepository.GroupOption>()) }
    var parentOptions by remember(type) { mutableStateOf(emptyList<Pair<String, String>>()) }
    var selectedParentId by remember(filament?.groupId ?: part?.groupId ?: "") { mutableStateOf("") }
    var selectedGroup by remember(filament?.groupId ?: part?.groupId ?: "") { mutableStateOf(filament?.groupId ?: part?.groupId.orEmpty()) }
    var parentMenu by remember { mutableStateOf(false) }
    var groupMenu by remember { mutableStateOf(false) }
    var creatingLevel by remember { mutableStateOf<String?>(null) }
    var newGroupName by remember { mutableStateOf("") }
    var name by remember { mutableStateOf(filament?.color ?: part?.name.orEmpty()) }
    var colorHex by remember { mutableStateOf(filament?.colorHex ?: "#FFFFFF") }
    var colorStops by remember { mutableStateOf(filament?.colorStops?.takeIf { it.size > 1 } ?: listOf(filament?.colorHex ?: "#FFFFFF", "#000000")) }
    var gradientEnabled by remember { mutableStateOf((filament?.colorStops?.size ?: 0) > 1) }
    var colorPickerIndex by remember { mutableIntStateOf(0) }
    var initialWeight by remember { mutableStateOf(filament?.initial ?: "1000") }
    var remainingWeight by remember { mutableStateOf(filament?.remaining ?: "1000") }
    var diameter by remember { mutableStateOf(filament?.diameter ?: "1.75") }
    var sku by remember { mutableStateOf(filament?.sku ?: part?.sku.orEmpty()) }
    var extra by remember { mutableStateOf(filament?.spoolWeight.orEmpty()) }
    var description by remember { mutableStateOf(filament?.note ?: part?.description.orEmpty()) }
    var quantity by remember { mutableStateOf(part?.quantity?.toString() ?: "0") }
    var unit by remember { mutableStateOf(part?.unit ?: "件") }
    var minStock by remember { mutableStateOf(part?.minStock?.toString() ?: filament?.minimum ?: "0") }
    var imageUrl by remember { mutableStateOf(part?.imageMarker.orEmpty()) }
    val photoSession = rememberComponentPhotoSession("typed-misc:${part?.id ?: "new"}", imageUrl)
    var bulkText by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var showColorPicker by remember { mutableStateOf(false) }

    DisposableEffect(helper) { onDispose { helper.close() } }

    suspend fun reloadOptions(selectGroupId: String? = null, selectParent: String? = null) {
        val loaded = withContext(Dispatchers.IO) {
            helper.readableDatabase.use { db ->
                val parents = db.rawQuery(
                    "SELECT id,name FROM inventory_groups WHERE inventory_type='misc' AND parent_id=? AND deleted=0 ORDER BY sort_order,name COLLATE NOCASE",
                    arrayOf(rootId),
                ).use { cursor -> buildList {
                    while (cursor.moveToNext()) add(cursor.getString(0) to cursor.getString(1))
                } }
                parents to WarehouseTreeRepository.options(db, rootId)
            }
        }
        parentOptions = loaded.first
        groupOptions = loaded.second
        if (selectParent != null) selectedParentId = selectParent
        if (selectGroupId != null) selectedGroup = selectGroupId
    }

    LaunchedEffect(type) {
        reloadOptions()
        val savedGroupId = filament?.groupId ?: part?.groupId
        if (!savedGroupId.isNullOrBlank()) {
            val current = groupOptions.firstOrNull { it.id == savedGroupId }
            selectedParentId = current?.parentId.orEmpty()
            selectedGroup = current?.id.orEmpty()
        }
    }

    val selectedParentName = parentOptions.firstOrNull { it.first == selectedParentId }?.second.orEmpty()
    val leafOptions = groupOptions.filter { it.parentId == selectedParentId }
    val chosen = groupOptions.firstOrNull { it.id == selectedGroup }

    fun createGroup() {
        val label = newGroupName.trim()
        if (label.isBlank()) return
        val parentId = if (creatingLevel == "parent") rootId else selectedParentId
        if (creatingLevel == "child" && parentId.isBlank()) {
            error = if (isFilament) "请先选择品牌。" else "请先选择零件一级分类。"
            return
        }
        scope.launch {
            try {
                val createdId = withContext(Dispatchers.IO) {
                    helper.writableDatabase.use { db ->
                        db.beginTransaction()
                        try {
                            val id = WarehouseTreeRepository.createMiscGroup(db, rootId, parentId, label)
                            db.setTransactionSuccessful()
                            id
                        } finally { db.endTransaction() }
                    }
                }
                val level = creatingLevel
                newGroupName = ""
                creatingLevel = null
                if (level == "parent") {
                    selectedGroup = ""
                    reloadOptions(selectParent = createdId)
                } else {
                    reloadOptions(selectGroupId = createdId)
                }
            } catch (failure: Exception) {
                error = failure.message ?: "分类创建失败。"
            }
        }
    }

    AlertDialog(
        onDismissRequest = { photoSession.finish(imageUrl, false); onDismiss() },
        title = { Text(when {
            filament != null -> "耗材详情"
            part != null -> "零件详情"
            isFilament -> "导入耗材"
            else -> "导入零件"
        }) },
        text = {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 560.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(if (isFilament) "品牌和耗材种类分开选择。缺少分类时可直接在这里创建。" else "选择零件一级和二级分类。缺少分类时可直接在这里创建。", style = MaterialTheme.typography.bodySmall)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.weight(1f)) {
                        OutlinedButton(onClick = { parentMenu = true }, modifier = Modifier.fillMaxWidth()) {
                            Text(selectedParentName.ifBlank { if (isFilament) "选择品牌" else "选择零件一级分类" })
                        }
                        DropdownMenu(expanded = parentMenu, onDismissRequest = { parentMenu = false }) {
                            parentOptions.forEach { (id, label) ->
                                DropdownMenuItem(text = { Text(label) }, onClick = {
                                    selectedParentId = id
                                    selectedGroup = ""
                                    parentMenu = false
                                })
                            }
                        }
                    }
                    TextButton(onClick = { newGroupName = ""; creatingLevel = "parent" }) {
                        Text(if (isFilament) "新建品牌" else "新建一级" )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.weight(1f)) {
                        OutlinedButton(onClick = { groupMenu = true }, modifier = Modifier.fillMaxWidth(), enabled = selectedParentId.isNotBlank()) {
                            Text(chosen?.leafName ?: if (isFilament) "选择耗材种类" else "选择零件二级分类")
                        }
                        DropdownMenu(expanded = groupMenu, onDismissRequest = { groupMenu = false }) {
                            leafOptions.forEach { option ->
                                DropdownMenuItem(text = { Text(option.leafName) }, onClick = {
                                    selectedGroup = option.id
                                    groupMenu = false
                                })
                            }
                        }
                    }
                    TextButton(onClick = { newGroupName = ""; creatingLevel = "child" }, enabled = selectedParentId.isNotBlank()) {
                        Text(if (isFilament) "新建种类" else "新建二级")
                    }
                }
                if (parentOptions.isEmpty() || selectedParentId.isBlank()) {
                    Text(if (isFilament) "尚无品牌。点击“新建品牌”添加第一个品牌。" else "尚无一级分类。点击“新建一级”添加分类。", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
                } else if (leafOptions.isEmpty()) {
                    Text(if (isFilament) "该品牌尚无耗材种类。点击“新建种类”添加。" else "该分类尚无二级分类。点击“新建二级”添加。", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
                }

                if (isFilament) {
                    OutlinedTextField(name, { name = it }, label = { Text("颜色名称") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ColorSwatch(if (gradientEnabled) colorStops else listOf(colorHex), Modifier.size(54.dp))
                        Text("启用渐变色")
                        Checkbox(checked = gradientEnabled, onCheckedChange = { enabled ->
                            gradientEnabled = enabled
                            if (enabled && colorStops.size < 2) colorStops = listOf(colorHex, "#000000")
                        })
                    }
                    if (gradientEnabled) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            colorStops.forEachIndexed { index, stop ->
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    ColorSwatch(listOf(stop), Modifier.size(34.dp).clickable { colorPickerIndex = index; showColorPicker = true })
                                    Text("颜色${index + 1}", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                                    TextButton(onClick = { colorPickerIndex = index; showColorPicker = true }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) { Text("选择") }
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            TextButton(onClick = { colorStops = colorStops + "#FFFFFF" }) { Text("添加颜色") }
                            TextButton(onClick = { if (colorStops.size > 2) colorStops = colorStops.dropLast(1) }, enabled = colorStops.size > 2) { Text("移除末尾") }
                        }
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ColorSwatch(listOf(colorHex), Modifier.size(38.dp))
                            TextButton(onClick = { colorPickerIndex = 0; showColorPicker = true }) { Text("选择颜色") }
                        }
                    }
                    OutlinedTextField(initialWeight, { initialWeight = it }, label = { Text("初始净重（g）") }, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
                    OutlinedTextField(remainingWeight, { remainingWeight = it }, label = { Text("当前余量（g）") }, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
                    OutlinedTextField(diameter, { diameter = it }, label = { Text("线径（mm）") }, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
                    OutlinedTextField(sku, { sku = it }, label = { Text("耗材编号（可选）") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    OutlinedTextField(extra, { extra = it }, label = { Text("空卷重量（g，可选）") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    OutlinedTextField(minStock, { minStock = it }, label = { Text("最低余量（g）") }, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
                    OutlinedTextField(description, { description = it }, label = { Text("备注（可选）") }, modifier = Modifier.fillMaxWidth())
                } else {
                    OutlinedTextField(name, { name = it }, label = { Text("零件名称") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    OutlinedTextField(sku, { sku = it }, label = { Text("编号（可选）") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    OutlinedTextField(quantity, { quantity = it }, label = { Text(if (part == null) "初始数量" else "当前数量（请通过出入库调整）") }, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, readOnly = part != null)
                    OutlinedTextField(unit, { unit = it }, label = { Text("计量单位") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    ComponentPhotoEditor(description = imageUrl, onDescriptionChange = { imageUrl = it }, session = photoSession)
                    OutlinedTextField(description, { description = it }, label = { Text("说明（可选）") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(minStock, { minStock = it }, label = { Text("最低库存预警") }, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
                }
                if (filament == null && part == null) {
                    Text("可批量粘贴，每行一条记录。批量内容使用当前选择的二级分类。", style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(
                        bulkText, { bulkText = it }, modifier = Modifier.fillMaxWidth(), minLines = 3, maxLines = 6,
                        label = { Text(if (isFilament) "颜色\tHEX\t初始重量\t余量\t线径\t编号\t空卷重量\t备注\t最低余量(g)" else "名称\t编号\t数量\t单位\t旧图片列(忽略)\t说明\t最低库存") },
                    )
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button(
                enabled = chosen != null && (bulkText.isNotBlank() || name.isNotBlank()) &&
                    (!isFilament || bulkText.isNotBlank() || colorHex.matches(Regex("^#[0-9A-Fa-f]{6}$"))),
                onClick = {
                    try {
                        val rows = if (filament != null || part != null || bulkText.isBlank()) {
                            listOf(TypedInventoryImportRow(
                                editId = filament?.id ?: part?.id,
                                groupId = selectedGroup,
                                name = name.trim(),
                                colorHex = colorHex.uppercase(Locale.ROOT),
                                colorStops = if (gradientEnabled) colorStops else listOf(colorHex.uppercase(Locale.ROOT)),
                                initialWeight = initialWeight.trim(), remainingWeight = remainingWeight.trim(),
                                diameter = diameter.trim(), sku = sku.trim(), extra = extra.trim(),
                                description = description.trim(), quantity = quantity.trim(), unit = unit.trim(),
                                minStock = minStock.trim(), imageUrl = imageUrl.trim(),
                            ))
                        } else bulkText.lineSequence().mapNotNull { line ->
                            val cells = line.trim().split('\t')
                            if (cells.all(String::isBlank)) null else if (isFilament) {
                                require(cells.size >= 4) { "耗材每行至少需要：颜色、HEX、初始重量、当前余量。" }
                                TypedInventoryImportRow(
                                    groupId = selectedGroup, name = cells[0].trim(), colorHex = cells.getOrElse(1) { "#FFFFFF" }.trim().uppercase(Locale.ROOT),
                                    initialWeight = cells[2].trim(), remainingWeight = cells[3].trim(),
                                    diameter = cells.getOrElse(4) { "1.75" }.trim().ifBlank { "1.75" },
                                    sku = cells.getOrElse(5) { "" }.trim(), extra = cells.getOrElse(6) { "" }.trim(),
                                    description = cells.getOrElse(7) { "" }.trim(),
                                    minStock = cells.getOrElse(8) { "0" }.trim().ifBlank { "0" },
                                )
                            } else {
                                require(cells.size >= 3) { "零件每行至少需要：名称、编号、数量。" }
                                TypedInventoryImportRow(
                                    groupId = selectedGroup, name = cells[0].trim(), sku = cells.getOrElse(1) { "" }.trim(),
                                    quantity = cells[2].trim(), unit = cells.getOrElse(3) { "件" }.trim().ifBlank { "件" },
                                    imageUrl = "", description = cells.getOrElse(5) { "" }.trim(),
                                    minStock = cells.getOrElse(6) { "0" }.trim().ifBlank { "0" },
                                )
                            }
                        }.toList()
                        require(rows.isNotEmpty()) { "没有可导入的库存记录。" }
                        if (isFilament) rows.forEach {
                            require(it.name.isNotBlank() && it.colorHex.matches(Regex("^#[0-9A-F]{6}$"))) { "耗材颜色名称或 HEX 格式不正确。" }
                            val initial = it.initialWeight.toBigDecimalOrNull()
                            val remaining = it.remainingWeight.toBigDecimalOrNull()
                            require(initial != null && remaining != null && initial > BigDecimal.ZERO && remaining >= BigDecimal.ZERO) {
                                "初始净重必须大于零，当前余量不能小于零。"
                            }
                            require(it.diameter.toBigDecimalOrNull()?.let { v -> v > BigDecimal.ZERO } == true) { "线径必须大于零。" }
                            require(it.minStock.toBigDecimalOrNull()?.let { v -> v >= BigDecimal.ZERO } == true) { "耗材最低余量必须为非负数。" }
                        } else rows.forEach {
                            require(it.name.isNotBlank()) { "零件名称不能为空。" }
                            require(it.quantity.toIntOrNull()?.let { v -> v >= 0 } == true && it.minStock.toIntOrNull()?.let { v -> v >= 0 } == true) {
                                "零件数量和最低库存必须为非负整数。"
                            }
                        }
                        photoSession.finish(imageUrl, true)
                        onSubmit(rows)
                    } catch (failure: Exception) {
                        error = failure.message ?: "请检查导入内容。"
                    }
                },
            ) { Text(if (filament != null || part != null) "保存" else "确认入库") }
        },
        dismissButton = { TextButton(onClick = { photoSession.finish(imageUrl, false); onDismiss() }) { Text("取消") } },
    )

    if (creatingLevel != null) {
        AlertDialog(
            onDismissRequest = { creatingLevel = null },
            title = { Text(when {
                creatingLevel == "parent" && isFilament -> "新建品牌"
                creatingLevel == "child" && isFilament -> "新建耗材种类"
                creatingLevel == "parent" -> "新建零件一级分类"
                else -> "新建零件二级分类"
            }) },
            text = {
                OutlinedTextField(
                    newGroupName,
                    { newGroupName = it },
                    label = { Text("分类名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = { Button(enabled = newGroupName.isNotBlank(), onClick = ::createGroup) { Text("创建") } },
            dismissButton = { TextButton(onClick = { creatingLevel = null }) { Text("取消") } },
        )
    }

    if (showColorPicker) {
        FilamentColorPickerDialog(
            value = if (gradientEnabled) colorStops.getOrElse(colorPickerIndex) { colorHex } else colorHex,
            onDismiss = { showColorPicker = false },
            onConfirm = { selected ->
                colorHex = selected
                if (gradientEnabled) colorStops = colorStops.toMutableList().also { it[colorPickerIndex] = selected }
                showColorPicker = false
            },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FilamentTile(
    item: LocalFilament,
    onOpenDetail: () -> Unit,
    onStockChange: () -> Unit,
) {
    var menu by remember(item.id) { mutableStateOf(false) }
    Box {
        val tileColors = remember(item.colorStops) {
            item.colorStops.ifEmpty { listOf("#FFFFFF") }.map { hex ->
                runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrDefault(Color.White)
            }
        }
        val labelColor = if (tileColors.map { it.luminance() }.average() > 0.52) Color(0xFF202124) else Color.White
        Card(
            modifier = Modifier.fillMaxWidth().height(108.dp).combinedClickable(
                onClick = onOpenDetail,
                onLongClick = { menu = true },
            ),
            shape = RoundedCornerShape(14.dp),
        ) {
            Column(
                Modifier.fillMaxSize().clip(RoundedCornerShape(14.dp))
                    .background(Brush.horizontalGradient(tileColors)).padding(horizontal = 6.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(item.color, color = labelColor, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                val remainingPercent = runCatching {
                    item.remaining.toBigDecimal().multiply(BigDecimal("100"))
                        .divide(item.initial.toBigDecimal(), 1, java.math.RoundingMode.HALF_UP)
                        .toPlainString() + "%"
                }.getOrDefault("--")
                Text(remainingPercent, color = labelColor, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                val low = runCatching { item.minimum.toBigDecimal() > BigDecimal.ZERO && item.remaining.toBigDecimal() <= item.minimum.toBigDecimal() }.getOrDefault(false)
                if (low) Text("低库存", color = labelColor, style = MaterialTheme.typography.labelSmall)
            }
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(text = { Text("库存变动") }, onClick = { menu = false; onStockChange() })
            DropdownMenuItem(text = { Text("编辑耗材") }, onClick = { menu = false; onOpenDetail() })
        }
    }
}

@Composable
private fun FilamentMovementDialog(
    item: LocalFilament,
    onDismiss: () -> Unit,
    onMovement: (String, Boolean) -> Unit,
) {
    var amount by remember(item.id) { mutableStateOf("100") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("耗材库存变动") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("品牌：${item.brand}")
                Text("种类：${item.material}")
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ColorSwatch(item.colorStops, Modifier.size(42.dp))
                    Column {
                        Text("颜色：${item.color}")
                        Text("当前余量：${item.remaining} g", style = MaterialTheme.typography.bodySmall)
                    }
                }
                OutlinedTextField(
                    amount,
                    { amount = it },
                    label = { Text("使用 / 补充重量（g）") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { onMovement(amount, true) }) { Text("使用消耗") }
                Button(onClick = { onMovement(amount, false) }) { Text("补充入库") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun FilamentColorPickerDialog(
    value: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    val hsv = remember(value) {
        val parsed = runCatching { android.graphics.Color.parseColor(value) }.getOrDefault(android.graphics.Color.WHITE)
        FloatArray(3).also { android.graphics.Color.colorToHSV(parsed, it) }
    }
    var hue by remember(value) { mutableFloatStateOf(hsv[0]) }
    var saturation by remember(value) { mutableFloatStateOf(hsv[1]) }
    var brightness by remember(value) { mutableFloatStateOf(hsv[2]) }
    var hexText by remember(value) { mutableStateOf(value.removePrefix("#").uppercase(Locale.ROOT)) }
    val hueColor = Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, 1f, 1f)))
    val selectedColor = Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, saturation, brightness)))
    val rainbow = listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red)

    fun updateFromHex(input: String) {
        val cleaned = input.removePrefix("#").filter { it.isDigit() || it.uppercaseChar() in 'A'..'F' }.take(6).uppercase(Locale.ROOT)
        hexText = cleaned
        if (cleaned.length == 6) {
            val parsed = runCatching { android.graphics.Color.parseColor("#$cleaned") }.getOrNull() ?: return
            val next = FloatArray(3)
            android.graphics.Color.colorToHSV(parsed, next)
            hue = next[0]; saturation = next[1]; brightness = next[2]
        }
    }
    fun updateSquare(position: Offset, width: Float, height: Float) {
        saturation = (position.x / width.coerceAtLeast(1f)).coerceIn(0f, 1f)
        brightness = (1f - position.y / height.coerceAtLeast(1f)).coerceIn(0f, 1f)
        hexText = "%06X".format(android.graphics.Color.HSVToColor(floatArrayOf(hue, saturation, brightness)) and 0xFFFFFF)
    }
    fun updateHue(x: Float, width: Float) {
        hue = (x / width.coerceAtLeast(1f)).coerceIn(0f, 1f) * 360f
        hexText = "%06X".format(android.graphics.Color.HSVToColor(floatArrayOf(hue, saturation, brightness)) and 0xFFFFFF)
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier.fillMaxWidth().widthIn(max = 520.dp),
            shape = RoundedCornerShape(30.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 8.dp,
        ) {
            Column(Modifier.padding(horizontal = 22.dp, vertical = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("选择颜色", style = MaterialTheme.typography.headlineSmall)
                Box(Modifier.fillMaxWidth().height(54.dp).clip(RoundedCornerShape(12.dp)).background(selectedColor))
                Canvas(
                    modifier = Modifier.fillMaxWidth().height(220.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .pointerInput(hue) {
                            detectTapGestures { updateSquare(it, size.width.toFloat(), size.height.toFloat()) }
                        }
                        .pointerInput(hue) {
                            detectDragGestures { change, _ ->
                                updateSquare(change.position, size.width.toFloat(), size.height.toFloat())
                            }
                        },
                ) {
                    drawRect(Brush.horizontalGradient(listOf(Color.White, hueColor)))
                    drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))
                    val center = Offset(saturation * size.width, (1f - brightness) * size.height)
                    drawCircle(Color.White, radius = 9.dp.toPx(), center = center, style = Stroke(width = 3.dp.toPx()))
                    drawCircle(Color.Black.copy(alpha = 0.45f), radius = 11.dp.toPx(), center = center, style = Stroke(width = 1.dp.toPx()))
                }
                Text("色相", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Canvas(
                    modifier = Modifier.fillMaxWidth().height(28.dp)
                        .clip(RoundedCornerShape(50))
                        .pointerInput(Unit) { detectTapGestures { updateHue(it.x, size.width.toFloat()) } }
                        .pointerInput(Unit) {
                            detectDragGestures { change, _ -> updateHue(change.position.x, size.width.toFloat()) }
                        },
                ) {
                    drawRect(Brush.horizontalGradient(rainbow))
                    val x = hue / 360f * size.width
                    drawCircle(Color.White, radius = 10.dp.toPx(), center = Offset(x, size.height / 2f), style = Stroke(width = 3.dp.toPx()))
                    drawCircle(Color.Black.copy(alpha = 0.45f), radius = 11.dp.toPx(), center = Offset(x, size.height / 2f), style = Stroke(width = 1.dp.toPx()))
                }
                OutlinedTextField(
                    value = hexText,
                    onValueChange = ::updateFromHex,
                    label = { Text("#RRGGBB") },
                    prefix = { Text("#") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) { Text("取消") }
                    TextButton(onClick = {
                        if (hexText.length == 6) onConfirm("#${hexText.uppercase(Locale.ROOT)}")
                    }, enabled = hexText.length == 6) { Text("确定") }
                }
            }
        }
    }
}

@Composable
private fun ColorSwatch(colors: List<String>, modifier: Modifier = Modifier.size(64.dp)) {
    val parsed = remember(colors) {
        colors.ifEmpty { listOf("#FFFFFF") }.map { hex ->
            runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrDefault(Color.White)
        }
    }
    val brush = if (parsed.size > 1) Brush.horizontalGradient(parsed) else Brush.horizontalGradient(listOf(parsed.first(), parsed.first()))
    Box(modifier.clip(RoundedCornerShape(10.dp)).background(brush))
}

@Composable
private fun ColorSwatch(hex: String?, modifier: Modifier = Modifier.size(64.dp)) =
    ColorSwatch(listOf(hex ?: "#FFFFFF"), modifier)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PartInventoryCard(
    item: LocalMiscItem,
    locationName: String?,
    groupOptions: List<WarehouseTreeRepository.GroupOption>,
    onEdit: () -> Unit,
    onStockChange: () -> Unit,
    onDelete: () -> Unit,
    onMove: (String) -> Unit,
) {
    var menu by remember(item.id) { mutableStateOf(false) }
    var transferDialog by remember(item.id) { mutableStateOf(false) }
    var target by remember(item.id) { mutableStateOf(item.groupId.orEmpty()) }
    var targetMenu by remember(item.id) { mutableStateOf(false) }
    val currentTarget = groupOptions.firstOrNull { it.id == target }
    Box {
        Card(
            Modifier.fillMaxWidth().combinedClickable(
                onClick = onEdit,
                onLongClick = { menu = true },
            ),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                PartImagePreview(item.imageMarker, Modifier.size(54.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(item.name, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                    Text(locationName ?: "待分配分类", style = MaterialTheme.typography.bodySmall, maxLines = 1, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    item.sku?.takeIf(String::isNotBlank)?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("${item.quantity} ${item.unit}", style = MaterialTheme.typography.titleMedium)
                    if (item.minStock > 0 && item.quantity <= item.minStock) {
                        Text("低库存", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(text = { Text("库存变动") }, onClick = { menu = false; onStockChange() })
            DropdownMenuItem(text = { Text("转移库存") }, onClick = { menu = false; transferDialog = true })
            DropdownMenuItem(text = { Text("编辑零件") }, onClick = { menu = false; onEdit() })
            DropdownMenuItem(text = { Text("删除零件") }, onClick = { menu = false; onDelete() })
        }
    }
    if (transferDialog) {
        AlertDialog(
            onDismissRequest = { transferDialog = false },
            title = { Text("转移库存") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("选择零件的新仓库位置")
                    Box {
                        OutlinedButton(onClick = { targetMenu = true }, modifier = Modifier.fillMaxWidth()) {
                            Text(currentTarget?.path ?: "选择目标分类")
                        }
                        DropdownMenu(expanded = targetMenu, onDismissRequest = { targetMenu = false }) {
                            groupOptions.forEach { option ->
                                DropdownMenuItem(text = { Text(option.path) }, onClick = { target = option.id; targetMenu = false })
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = target.isNotBlank() && target != item.groupId, onClick = {
                    transferDialog = false
                    onMove(target)
                }) { Text("确认转移") }
            },
            dismissButton = { TextButton(onClick = { transferDialog = false }) { Text("取消") } },
        )
    }
}

@Composable
private fun PartImagePreview(marker: String?, modifier: Modifier = Modifier.size(54.dp)) {
    val context = LocalContext.current
    val imageStore = remember(context) { InventoryImageStore(context) }
    val bytes by produceState<ByteArray?>(initialValue = null, marker) {
        value = withContext(Dispatchers.IO) { runCatching { imageStore.resolve(marker.orEmpty()) }.getOrNull() }
    }
    val bitmap = remember(bytes) { bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) } }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
        if (bitmap != null) Image(bitmap.asImageBitmap(), contentDescription = "零件预览图", modifier = Modifier.fillMaxSize())
        else Icon(Icons.Outlined.Inventory2, contentDescription = "零件图片占位", tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun MiscMovementDialog(
    item: LocalMiscItem,
    onDismiss: () -> Unit,
    onMovement: (String, Boolean) -> Unit,
) {
    var amount by remember(item.id) { mutableStateOf("1") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("零件库存变动") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(item.name)
                Text("当前库存：${item.quantity} ${item.unit}", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    value = amount,
                    onValueChange = { amount = it.filter(Char::isDigit) },
                    label = { Text("变动数量（${item.unit}）") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                )
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = { onMovement(amount, false) }) { Text("入库") }
                TextButton(onClick = { onMovement(amount, true) }) { Text("出库") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun EmptyInventoryHint(text: String) {
    Card(Modifier.fillMaxWidth()) { Text(text, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium) }
}
