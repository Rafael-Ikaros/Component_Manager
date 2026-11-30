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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.componentvault.android.data.InventoryDatabaseHelper
import com.componentvault.android.data.InventoryImageStore
import com.componentvault.android.data.WarehouseTreeRepository
import com.componentvault.android.data.enqueueEntity
import com.componentvault.android.data.randomId
import com.componentvault.android.data.utcNow
import com.componentvault.android.model.ComponentLabelSeed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.math.BigDecimal
import kotlin.math.abs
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

private data class LocalTypedMovement(
    val id: String,
    val movementType: String,
    val quantity: String,
    val unit: String,
    val reason: String,
    val note: String,
    val happenedAt: String,
    val sourceGroupId: String?,
    val destinationGroupId: String?,
)

private data class TypedInventorySnapshot(
    val filaments: List<LocalFilament>,
    val parts: List<LocalMiscItem>,
    val groupPaths: Map<String, String>,
    val partGroups: List<WarehouseTreeRepository.GroupOption>,
    val filamentGroups: List<WarehouseTreeRepository.GroupOption>,
    val partParents: List<Pair<String, String>>,
    val filamentParents: List<Pair<String, String>>,
)

/**
 * Filament materials are shared values across brands, while parts storage slots
 * are unique tree nodes. Keep those two child-filter semantics explicit.
 */
internal fun typedInventoryChildFilterOptions(
    isFilament: Boolean,
    groups: List<WarehouseTreeRepository.GroupOption>,
): List<WarehouseTreeRepository.GroupOption> = if (isFilament) {
    groups.distinctBy { it.leafName.trim().lowercase(Locale.ROOT) }
        .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.leafName })
} else {
    groups
}

internal fun typedInventoryChildFilterKey(
    isFilament: Boolean,
    group: WarehouseTreeRepository.GroupOption,
): String = if (isFilament) group.leafName else group.id

internal fun typedInventoryChildFilterLabel(
    isFilament: Boolean,
    group: WarehouseTreeRepository.GroupOption,
): String = if (isFilament) group.leafName else group.path

internal fun typedInventoryGroupMatchesFilters(
    isFilament: Boolean,
    group: WarehouseTreeRepository.GroupOption?,
    selectedParentId: String,
    selectedChildKey: String,
): Boolean {
    val matchesParent = selectedParentId.isBlank() || group?.parentId == selectedParentId
    val matchesChild = selectedChildKey.isBlank() || group?.let {
        typedInventoryChildFilterKey(isFilament, it).equals(selectedChildKey, ignoreCase = true)
    } == true
    return matchesParent && matchesChild
}

/** Compose's linear-gradient brush requires at least two stops. A one-color spool
 * remains a solid-color tile by duplicating that stop instead of crashing the UI. */
internal fun filamentTileGradientColors(colors: List<Color>): List<Color> = when {
    colors.isEmpty() -> listOf(Color.White, Color.White)
    colors.size == 1 -> listOf(colors.first(), colors.first())
    else -> colors
}

/** Returns the spool's remaining weight as a percentage of its initial net weight. */
internal fun filamentRemainingPercentage(remainingWeight: String, initialWeight: String): String = runCatching {
    val remaining = remainingWeight.toBigDecimal()
    val initial = initialWeight.toBigDecimal()
    require(remaining >= BigDecimal.ZERO && initial > BigDecimal.ZERO)
    remaining.multiply(BigDecimal("100"))
        .divide(initial, 1, java.math.RoundingMode.HALF_UP)
        .toPlainString() + "%"
}.getOrDefault("--")

/** Fraction used by the visual gauge. Invalid legacy values render an empty gauge. */
internal fun filamentRemainingFraction(remainingWeight: String, initialWeight: String): Float? = runCatching {
    val remaining = remainingWeight.toBigDecimal()
    val initial = initialWeight.toBigDecimal()
    require(remaining >= BigDecimal.ZERO && initial > BigDecimal.ZERO)
    (remaining.divide(initial, 6, java.math.RoundingMode.HALF_UP).toFloat())
        .takeIf { it.isFinite() }
        ?.coerceIn(0f, 1f)
}.getOrNull()

/** A dark, hue-opposed track keeps the spool-colored fill legible.
 * This is intentionally implemented with Compose color channels rather than
 * android.graphics.Color so the calculation is deterministic in local JVM tests. */
internal fun filamentProgressTrackColor(spoolColor: Color): Color {
    val red = spoolColor.red
    val green = spoolColor.green
    val blue = spoolColor.blue
    val maximum = maxOf(red, green, blue)
    val minimum = minOf(red, green, blue)
    val chroma = maximum - minimum

    var hue = when {
        chroma <= 0.000001f -> 0f
        maximum == red -> 60f * (((green - blue) / chroma) % 6f)
        maximum == green -> 60f * (((blue - red) / chroma) + 2f)
        else -> 60f * (((red - green) / chroma) + 4f)
    }
    if (hue < 0f) hue += 360f

    val sourceSaturation = if (maximum <= 0.000001f) 0f else chroma / maximum
    val saturation = if (sourceSaturation < 0.08f) {
        0.18f
    } else {
        (sourceSaturation * 0.72f).coerceIn(0.30f, 0.78f)
    }
    val value = 0.12f
    val complementaryHue = (hue + 180f) % 360f
    val outputChroma = value * saturation
    val hueSection = complementaryHue / 60f
    val secondary = outputChroma * (1f - abs((hueSection % 2f) - 1f))
    val offset = value - outputChroma

    val (r, g, b) = when {
        complementaryHue < 60f -> Triple(outputChroma, secondary, 0f)
        complementaryHue < 120f -> Triple(secondary, outputChroma, 0f)
        complementaryHue < 180f -> Triple(0f, outputChroma, secondary)
        complementaryHue < 240f -> Triple(0f, secondary, outputChroma)
        complementaryHue < 300f -> Triple(secondary, 0f, outputChroma)
        else -> Triple(outputChroma, 0f, secondary)
    }
    return Color(red = r + offset, green = g + offset, blue = b + offset)
}

@Composable
internal fun TypedInventoryScreen(
    contentPadding: PaddingValues,
    inventoryType: String,
    onPrintGroupLabel: (String, String) -> Unit = { _, _ -> },
    onPrintTypedItemLabel: (ComponentLabelSeed) -> Unit = {},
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
    var partParentOptions by remember { mutableStateOf(emptyList<Pair<String, String>>()) }
    var filamentParentOptions by remember { mutableStateOf(emptyList<Pair<String, String>>()) }
    var searchQuery by remember { mutableStateOf("") }
    var selectedParentFilter by remember { mutableStateOf("") }
    var selectedChildFilter by remember { mutableStateOf("") }
    var parentFilterMenu by remember { mutableStateOf(false) }
    var childFilterMenu by remember { mutableStateOf(false) }
    var filaments by remember { mutableStateOf(emptyList<LocalFilament>()) }
    var parts by remember { mutableStateOf(emptyList<LocalMiscItem>()) }
    var editorVisible by remember { mutableStateOf(false) }
    var importChooserVisible by remember { mutableStateOf(false) }
    var rfidBatchVisible by remember { mutableStateOf(false) }
    var editingFilament by remember { mutableStateOf<LocalFilament?>(null) }
    var editingPart by remember { mutableStateOf<LocalMiscItem?>(null) }
    var movementFilament by remember { mutableStateOf<LocalFilament?>(null) }
    var movementPart by remember { mutableStateOf<LocalMiscItem?>(null) }
    var detailFilament by remember { mutableStateOf<LocalFilament?>(null) }
    var detailPart by remember { mutableStateOf<LocalMiscItem?>(null) }
    var recentTypedMovements by remember { mutableStateOf(emptyList<LocalTypedMovement>()) }
    var message by remember { mutableStateOf<String?>(null) }


    LaunchedEffect(inventoryType) {
        selectedParentFilter = ""
        selectedChildFilter = ""
        parentFilterMenu = false
        childFilterMenu = false
    }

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
            val loadedPartParents = WarehouseTreeRepository.parentOptions(db, WarehouseTreeRepository.PARTS_ROOT_ID)
            val loadedFilamentParents = WarehouseTreeRepository.parentOptions(db, WarehouseTreeRepository.FILAMENT_ROOT_ID)
            TypedInventorySnapshot(
                filaments = loadedFilaments,
                parts = loadedParts,
                groupPaths = loadedPaths,
                partGroups = loadedPartOptions,
                filamentGroups = loadedFilamentOptions,
                partParents = loadedPartParents,
                filamentParents = loadedFilamentParents,
            )
        }
        filaments = snapshot.filaments
        parts = snapshot.parts
        detailFilament?.id?.let { selectedId ->
            detailFilament = snapshot.filaments.firstOrNull { it.id == selectedId }
        }
        detailPart?.id?.let { selectedId ->
            detailPart = snapshot.parts.firstOrNull { it.id == selectedId }
        }
        groupPaths = snapshot.groupPaths
        partGroupOptions = snapshot.partGroups
        filamentGroupOptions = snapshot.filamentGroups
        partParentOptions = snapshot.partParents
        filamentParentOptions = snapshot.filamentParents
    }

    LaunchedEffect(detailFilament?.id, detailPart?.id, refresh) {
        val selectedId = detailFilament?.id ?: detailPart?.id
        val selectedType = if (detailFilament != null) "filament" else "misc"
        recentTypedMovements = if (selectedId.isNullOrBlank()) emptyList() else withContext(Dispatchers.IO) {
            helper.readableDatabase.rawQuery(
                "SELECT id,movement_type,quantity,unit,reason,COALESCE(note,''),happened_at," +
                    "source_group_id,destination_group_id " +
                    "FROM typed_inventory_movements WHERE inventory_type=? AND item_id=? AND deleted=0 " +
                    "ORDER BY happened_at DESC,updated_at DESC LIMIT 8",
                arrayOf(selectedType, selectedId),
            ).use { cursor -> buildList {
                while (cursor.moveToNext()) add(LocalTypedMovement(
                    id = cursor.getString(0), movementType = cursor.getString(1), quantity = cursor.getString(2),
                    unit = cursor.getString(3), reason = cursor.getString(4), note = cursor.getString(5),
                    happenedAt = cursor.getString(6),
                    sourceGroupId = if (cursor.isNull(7)) null else cursor.getString(7),
                    destinationGroupId = if (cursor.isNull(8)) null else cursor.getString(8),
                ))
            } }
        }
    }

    fun mutate(
        action: (SQLiteDatabase) -> Unit,
        onDone: (() -> Unit)? = null,
        onError: ((String) -> Unit)? = null,
    ) {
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
                val details = error.message ?: "库存操作失败。"
                message = details
                onError?.invoke(details)
            }
        }
    }

    val activeGroupOptions = if (showFilament) filamentGroupOptions else partGroupOptions
    val activeParentOptions = if (showFilament) filamentParentOptions else partParentOptions
    // Keep the child selector independent from the parent selector. For filament,
    // the child value is a material name shared by every brand; for parts it is
    // the unique storage-slot group ID.
    val activeChildOptions = typedInventoryChildFilterOptions(showFilament, activeGroupOptions)
    val selectedParentName = activeParentOptions.firstOrNull { it.first == selectedParentFilter }?.second
    val selectedChildName = activeChildOptions.firstOrNull {
        typedInventoryChildFilterKey(showFilament, it).equals(selectedChildFilter, ignoreCase = true)
    }?.let { typedInventoryChildFilterLabel(showFilament, it) }
    val normalizedQuery = searchQuery.trim().lowercase(Locale.ROOT)
    fun matchesWarehouse(groupId: String?): Boolean = typedInventoryGroupMatchesFilters(
        isFilament = showFilament,
        group = activeGroupOptions.firstOrNull { it.id == groupId },
        selectedParentId = selectedParentFilter,
        selectedChildKey = selectedChildFilter,
    )
    val filteredFilaments = filaments.filter { item ->
        matchesWarehouse(item.groupId) &&
            (normalizedQuery.isBlank() || listOf(item.brand, item.material, item.color, item.sku.orEmpty(), groupPaths[item.groupId].orEmpty()).any { it.lowercase(Locale.ROOT).contains(normalizedQuery) })
    }
    val filteredParts = parts.filter { item ->
        matchesWarehouse(item.groupId) &&
            (normalizedQuery.isBlank() || listOf(item.name, item.sku.orEmpty(), item.description.orEmpty(), groupPaths[item.groupId].orEmpty()).any { it.lowercase(Locale.ROOT).contains(normalizedQuery) })
    }
    val existingRfidTagUids = remember(filaments) {
        filaments.mapNotNull { item ->
            item.sku?.takeIf { it.startsWith("RFID:", ignoreCase = true) }?.substringAfter(':')
                ?: Regex("RFID UID:\\s*([0-9A-Fa-f]+)").find(item.note.orEmpty())?.groupValues?.getOrNull(1)
        }.map { it.uppercase(Locale.ROOT) }.toSet()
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
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.weight(1f)) {
                    OutlinedButton(
                        onClick = { parentFilterMenu = true },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = activeParentOptions.isNotEmpty(),
                    ) {
                        Text(
                            "${if (showFilament) "品牌筛选" else "货架筛选"}：${selectedParentName ?: "全部"}",
                            maxLines = 1,
                        )
                    }
                    DropdownMenu(expanded = parentFilterMenu, onDismissRequest = { parentFilterMenu = false }) {
                        DropdownMenuItem(text = { Text(if (showFilament) "全部品牌" else "全部货架") }, onClick = {
                            selectedParentFilter = ""; parentFilterMenu = false
                        })
                        activeParentOptions.forEach { (id, name) ->
                            DropdownMenuItem(text = { Text(name) }, onClick = {
                                selectedParentFilter = id; parentFilterMenu = false
                            })
                        }
                    }
                }
                Box(Modifier.weight(1f)) {
                    OutlinedButton(
                        onClick = { childFilterMenu = true },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = activeChildOptions.isNotEmpty(),
                    ) {
                        Text(
                            "${if (showFilament) "材料类型筛选" else "收纳位筛选"}：${selectedChildName ?: "全部"}",
                            maxLines = 1,
                        )
                    }
                    DropdownMenu(expanded = childFilterMenu, onDismissRequest = { childFilterMenu = false }) {
                        DropdownMenuItem(text = { Text(if (showFilament) "全部材料类型" else "全部收纳位") }, onClick = {
                            selectedChildFilter = ""; childFilterMenu = false
                        })
                        activeChildOptions.forEach { option ->
                            DropdownMenuItem(text = { Text(typedInventoryChildFilterLabel(showFilament, option)) }, onClick = {
                                selectedChildFilter = typedInventoryChildFilterKey(showFilament, option); childFilterMenu = false
                            })
                        }
                    }
                }
            }

            if (showFilament) {
                val grouped = filteredFilaments.groupBy { item ->
                    item.brand.takeIf(String::isNotBlank) ?: "待分配品牌"
                }.toSortedMap(String.CASE_INSENSITIVE_ORDER)
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 126.dp),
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
                                onOpenDetail = { detailFilament = item; detailPart = null },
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
                                onEdit = { detailPart = item; detailFilament = null },
                                onStockChange = { movementPart = item },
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
            onClick = {
                if (showFilament) importChooserVisible = true
                else { editingFilament = null; editingPart = null; editorVisible = true }
            },
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
            icon = { Icon(Icons.Outlined.Inventory2, contentDescription = null) },
            text = { Text("导入") },
        )
    }

    detailFilament?.let { item ->
        TypedInventoryDetailDialog(
            filament = item,
            part = null,
            locationName = groupPaths[item.groupId],
            recentMovements = recentTypedMovements,
            groupPaths = groupPaths,
            onDismiss = { detailFilament = null },
            onEdit = { editingFilament = item; editingPart = null; editorVisible = true; detailFilament = null },
            onStockChange = { movementFilament = item },
            onPrint = {
                onPrintTypedItemLabel(ComponentLabelSeed(
                    sku = item.sku?.takeIf(String::isNotBlank) ?: "FILAMENT-${item.id.takeLast(10)}",
                    name = listOf(item.brand, item.material, item.color).filter(String::isNotBlank).joinToString(" ") + " · ${item.remaining}g",
                    category = "耗材",
                    packageName = item.material,
                    location = groupPaths[item.groupId].orEmpty(),
                    quantity = item.remaining.toBigDecimalOrNull()?.toInt() ?: 0,
                    minStock = item.minimum.toBigDecimalOrNull()?.toInt() ?: 0,
                    brand = item.brand,
                    sourceLabel = "耗材库存",
                    rawPayload = "component-vault://typed-inventory/filament/${item.id}",
                ))
            },
            onDelete = {
                val now = utcNow()
                mutate({ db ->
                    db.execSQL("UPDATE filament_inventory SET deleted=1,updated_at=? WHERE id=?", arrayOf(now, item.id))
                    enqueueEntity(db, "filament", item.id, now)
                }, onDone = { detailFilament = null })
            },
        )
    }
    detailPart?.let { item ->
        TypedInventoryDetailDialog(
            filament = null,
            part = item,
            locationName = groupPaths[item.groupId],
            recentMovements = recentTypedMovements,
            groupPaths = groupPaths,
            onDismiss = { detailPart = null },
            onEdit = { editingPart = item; editingFilament = null; editorVisible = true; detailPart = null },
            onStockChange = { movementPart = item },
            onPrint = {
                val path = groupPaths[item.groupId].orEmpty().split(" / ")
                onPrintTypedItemLabel(ComponentLabelSeed(
                    sku = item.sku?.takeIf(String::isNotBlank) ?: "PART-${item.id.takeLast(10)}",
                    name = item.name,
                    category = path.getOrNull(1).orEmpty().ifBlank { "零件" },
                    packageName = path.getOrNull(2).orEmpty(),
                    location = groupPaths[item.groupId].orEmpty(),
                    quantity = item.quantity,
                    minStock = item.minStock,
                    sourceLabel = "零件库存",
                    rawPayload = "component-vault://typed-inventory/misc/${item.id}",
                ))
            },
            onDelete = {
                val now = utcNow()
                mutate({ db ->
                    db.execSQL("UPDATE misc_inventory SET deleted=1,updated_at=? WHERE id=?", arrayOf(now, item.id))
                    enqueueEntity(db, "misc_item", item.id, now)
                }, onDone = { detailPart = null })
            },
        )
    }

    if (importChooserVisible) {
        AlertDialog(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp),
            properties = DialogProperties(usePlatformDefaultWidth = false),
            shape = RoundedCornerShape(18.dp),
            onDismissRequest = { importChooserVisible = false },
            title = { Text("选择导入方式") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Card(
                        modifier = Modifier.fillMaxWidth().clickable {
                            importChooserVisible = false
                            editingFilament = null
                            editingPart = null
                            editorVisible = true
                        },
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    ) {
                        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text("手动导入", style = MaterialTheme.typography.titleMedium)
                            Text("手动填写品牌、材料类型、颜色和每卷重量信息。", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Card(
                        modifier = Modifier.fillMaxWidth().clickable {
                            importChooserVisible = false
                            rfidBatchVisible = true
                        },
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                    ) {
                        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text("RFID 批量识别导入", style = MaterialTheme.typography.titleMedium)
                            Text("连续扫描多卷耗材，自动去重，支持逐卷编辑后统一入库。", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Text(
                        "RFID 识别支持已实现协议的 Bambu Lab、Creality 兼容及 Snapmaker MIFARE Classic 标签；需要手机具备 MIFARE Classic 读取能力。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { importChooserVisible = false }) { Text("取消") } },
        )
    }

    if (rfidBatchVisible) {
        FilamentRfidBatchImportScreen(
            existingTagUids = existingRfidTagUids,
            onDismiss = { rfidBatchVisible = false },
            onImport = { scannedDrafts, complete ->
                val now = utcNow()
                mutate(action = { db ->
                    val batchUids = mutableSetOf<String>()
                    scannedDrafts.forEach { scanned ->
                        val uid = scanned.tagUid.trim().uppercase(Locale.ROOT)
                        check(uid.isNotBlank() && batchUids.add(uid)) { "扫描清单中存在重复的 RFID UID：$uid" }
                        val duplicate = db.rawQuery(
                            "SELECT 1 FROM filament_inventory WHERE deleted=0 AND (UPPER(COALESCE(sku,''))=? OR UPPER(COALESCE(note,'')) LIKE ?) LIMIT 1",
                            arrayOf("RFID:$uid", "%RFID UID: $uid%"),
                        ).use { it.moveToFirst() }
                        check(!duplicate) { "该 RFID 标签已存在于耗材库存：$uid" }

                        val initial = scanned.initialWeight.toBigDecimalOrNull()
                            ?: error("${scanned.brand} ${scanned.material} 的初始净重无效。")
                        val remaining = scanned.remainingWeight.toBigDecimalOrNull()
                            ?: error("${scanned.brand} ${scanned.material} 的当前余量无效。")
                        check(initial > BigDecimal.ZERO && remaining >= BigDecimal.ZERO && remaining <= initial) {
                            "${scanned.brand} ${scanned.material} 的当前余量必须在 0 到初始净重之间。"
                        }
                        check(scanned.colorHex.matches(Regex("^#[0-9A-Fa-f]{6}$"))) { "${scanned.colorName} 的颜色 HEX 格式无效。" }
                        check(scanned.diameter.toBigDecimalOrNull()?.let { it > BigDecimal.ZERO } == true) { "${scanned.brand} ${scanned.material} 的线径无效。" }
                        check(scanned.minStock.toBigDecimalOrNull()?.let { it >= BigDecimal.ZERO } == true) { "最低余量必须为非负数。" }
                        check(scanned.spoolWeight.isBlank() || scanned.spoolWeight.toBigDecimalOrNull()?.let { it >= BigDecimal.ZERO } == true) {
                            "空卷重量必须为非负数。"
                        }

                        val parentId = WarehouseTreeRepository.parentOptions(db, WarehouseTreeRepository.FILAMENT_ROOT_ID)
                            .firstOrNull { it.second.equals(scanned.brand.trim(), ignoreCase = true) }?.first
                            ?: WarehouseTreeRepository.createMiscGroup(
                                db, WarehouseTreeRepository.FILAMENT_ROOT_ID, WarehouseTreeRepository.FILAMENT_ROOT_ID, scanned.brand.trim(),
                            )
                        val materialId = WarehouseTreeRepository.options(db, WarehouseTreeRepository.FILAMENT_ROOT_ID)
                            .firstOrNull { it.parentId == parentId && it.leafName.equals(scanned.material.trim(), ignoreCase = true) }?.id
                            ?: WarehouseTreeRepository.createMiscGroup(
                                db, WarehouseTreeRepository.FILAMENT_ROOT_ID, parentId, scanned.material.trim(),
                            )
                        val itemId = "filament-${randomId()}"
                        val colorStops = scanned.colorStops.ifEmpty { listOf(scanned.colorHex) }
                        val uidMarker = "RFID UID: $uid (${scanned.tagFamily})"
                        val userNote = scanned.note.trim().takeUnless { it.contains("RFID UID: $uid", ignoreCase = true) }
                        val note = listOf(uidMarker, userNote).filterNotNull().joinToString("\n")
                        db.insertOrThrow("filament_inventory", null, ContentValues().apply {
                            put("id", itemId); put("material", scanned.material.trim()); put("brand", scanned.brand.trim())
                            put("color_name", scanned.colorName.trim()); put("color_hex", scanned.colorHex.uppercase(Locale.ROOT))
                            put("color_stops_json", if (colorStops.size > 1) JSONArray(colorStops).toString() else null)
                            put("diameter_mm", scanned.diameter); put("initial_weight_g", initial.stripTrailingZeros().toPlainString())
                            put("remaining_weight_g", remaining.stripTrailingZeros().toPlainString()); put("min_stock_g", scanned.minStock)
                            put("spool_weight_g", scanned.spoolWeight.takeIf(String::isNotBlank)); put("sku", scanned.sku.ifBlank { "RFID:$uid" })
                            put("note", note); put("group_id", materialId); put("updated_at", now); put("deleted", 0)
                        })
                        enqueueEntity(db, "filament", itemId, now)
                        if (remaining > BigDecimal.ZERO) {
                            val movementId = "move-${randomId()}"
                            db.insertOrThrow("typed_inventory_movements", null, ContentValues().apply {
                                put("id", movementId); put("inventory_type", "filament"); put("item_id", itemId)
                                put("movement_type", "inbound"); put("quantity", remaining.stripTrailingZeros().toPlainString())
                                put("unit", "g"); put("reason", "RFID 批量导入初始入库")
                                put("destination_group_id", materialId); put("happened_at", now)
                                put("updated_at", now); put("deleted", 0)
                            })
                            enqueueEntity(db, "typed_inventory_movement", movementId, now)
                        }
                    }
                }, onDone = {
                    message = "已批量导入 ${scannedDrafts.size} 卷耗材，每卷均建立独立库存记录。"
                    complete(null)
                }, onError = { error -> complete(error) })
            },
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
            onMovement = { amount, movementType, reason, note ->
                val entered = amount.toBigDecimalOrNull()
                val valid = when (movementType) {
                    "adjustment" -> entered != null && entered.compareTo(BigDecimal.ZERO) != 0
                    else -> entered != null && entered > BigDecimal.ZERO
                }
                if (!valid || entered == null) {
                    message = "请输入有效的重量变动（g）；库存调整允许正数或负数，但不能为零。"
                } else {
                    val delta = if (movementType == "outbound") entered.abs().negate() else entered
                    val now = utcNow()
                    val movementId = "move-${randomId()}"
                    mutate({ db ->
                        val current = db.rawQuery(
                            "SELECT remaining_weight_g,initial_weight_g,group_id FROM filament_inventory WHERE id=? AND deleted=0",
                            arrayOf(item.id),
                        ).use { c ->
                            check(c.moveToFirst())
                            Triple(c.getString(0).toBigDecimal(), c.getString(1).toBigDecimal(), c.getString(2))
                        }
                        val next = current.first + delta
                        check(next >= BigDecimal.ZERO) { "耗材余量不能小于零。" }
                        check(next <= current.second) { "调整后的余量不能超过该卷耗材的初始净重（100%）。如需新增耗材，请导入一卷新的耗材记录。" }
                        db.execSQL(
                            "UPDATE filament_inventory SET remaining_weight_g=?,updated_at=? WHERE id=?",
                            arrayOf(next.stripTrailingZeros().toPlainString(), now, item.id),
                        )
                        enqueueEntity(db, "filament", item.id, now)
                        db.insertOrThrow("typed_inventory_movements", null, ContentValues().apply {
                            put("id", movementId); put("inventory_type", "filament"); put("item_id", item.id)
                            put("movement_type", movementType)
                            put("quantity", if (movementType == "adjustment") delta.stripTrailingZeros().toPlainString() else entered.abs().stripTrailingZeros().toPlainString())
                            put("unit", "g")
                            put("reason", reason.ifBlank { "耗材库存变动" }); put("note", note.takeIf(String::isNotBlank))
                            put("source_group_id", current.third); put("destination_group_id", current.third)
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
            onMovement = { amount, movementType, reason, note ->
                val entered = amount.toIntOrNull()
                val valid = when (movementType) {
                    "adjustment" -> entered != null && entered != 0
                    else -> entered != null && entered > 0
                }
                if (!valid || entered == null) {
                    message = "请输入有效的整数变动数量；库存调整允许正数或负数，但不能为零。"
                } else {
                    val delta = when (movementType) {
                        "inbound" -> entered
                        "outbound" -> -entered
                        else -> entered
                    }
                    val now = utcNow()
                    val movementId = "move-${randomId()}"
                    mutate(action = { db ->
                        val current = db.rawQuery(
                            "SELECT quantity,group_id FROM misc_inventory WHERE id=? AND deleted=0", arrayOf(item.id),
                        ).use { cursor -> check(cursor.moveToFirst()); cursor.getInt(0) to cursor.getString(1) }
                        val next = current.first + delta
                        check(next >= 0) { "库存不足，变动后库存不能小于零。" }
                        db.execSQL("UPDATE misc_inventory SET quantity=?,updated_at=? WHERE id=?", arrayOf(next, now, item.id))
                        enqueueEntity(db, "misc_item", item.id, now)
                        db.insertOrThrow("typed_inventory_movements", null, ContentValues().apply {
                            put("id", movementId); put("inventory_type", "misc"); put("item_id", item.id)
                            put("movement_type", movementType)
                            put("quantity", if (movementType == "adjustment") delta.toString() else kotlin.math.abs(entered).toString())
                            put("unit", item.unit)
                            put("reason", reason.ifBlank { "零件库存变动" }); put("note", note.takeIf(String::isNotBlank))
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
    var name by remember { mutableStateOf(filament?.color ?: part?.name ?: "") }
    var colorHex by remember { mutableStateOf(filament?.colorHex ?: "#FFFFFF") }
    var colorStops by remember { mutableStateOf(filament?.colorStops?.takeIf { it.size > 1 } ?: listOf(filament?.colorHex ?: "#FFFFFF", "#000000")) }
    var gradientEnabled by remember { mutableStateOf((filament?.colorStops?.size ?: 0) > 1) }
    var colorPickerIndex by remember { mutableIntStateOf(0) }
    var initialWeight by remember { mutableStateOf(filament?.initial ?: "1000") }
    var remainingWeight by remember { mutableStateOf(filament?.remaining ?: "1000") }
    var diameter by remember { mutableStateOf(filament?.diameter ?: "1.75") }
    var sku by remember { mutableStateOf(filament?.sku ?: part?.sku ?: "") }
    var extra by remember { mutableStateOf(filament?.spoolWeight.orEmpty()) }
    var description by remember { mutableStateOf(filament?.note ?: part?.description ?: "") }
    var quantity by remember { mutableStateOf(part?.quantity?.toString() ?: "0") }
    var unit by remember { mutableStateOf(part?.unit ?: "件") }
    var minStock by remember { mutableStateOf(part?.minStock?.toString() ?: filament?.minimum ?: "0") }
    var imageUrl by remember { mutableStateOf(part?.imageMarker.orEmpty()) }
    val photoSession = rememberComponentPhotoSession("typed-misc:${part?.id ?: "new"}", imageUrl)
    var bulkText by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var showColorPicker by remember { mutableStateOf(false) }

    DisposableEffect(helper) { onDispose { helper.close() } }

    suspend fun reloadOptions(selectGroupId: String? = null, selectParent: String? = null): List<WarehouseTreeRepository.GroupOption> {
        val loaded = withContext(Dispatchers.IO) {
            helper.readableDatabase.use { db ->
                WarehouseTreeRepository.parentOptions(db, rootId) to WarehouseTreeRepository.options(db, rootId)
            }
        }
        parentOptions = loaded.first
        groupOptions = loaded.second
        if (selectParent != null) selectedParentId = selectParent
        if (selectGroupId != null) selectedGroup = selectGroupId
        return loaded.second
    }

    LaunchedEffect(type, filament?.groupId, part?.groupId) {
        var loadedOptions = reloadOptions()
        val savedGroupId = filament?.groupId ?: part?.groupId
        if (!savedGroupId.isNullOrBlank()) {
            val current = loadedOptions.firstOrNull { it.id == savedGroupId }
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
        modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 18.dp),
        properties = DialogProperties(usePlatformDefaultWidth = false),
        shape = RoundedCornerShape(18.dp),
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
                        OutlinedButton(onClick = { parentMenu = true }, modifier = Modifier.fillMaxWidth(), enabled = parentOptions.isNotEmpty()) {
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
                        OutlinedButton(
                            onClick = { groupMenu = true },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = selectedParentId.isNotBlank() && leafOptions.isNotEmpty(),
                        ) {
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
                    TextButton(onClick = { newGroupName = ""; creatingLevel = "child" }, enabled = parentOptions.isNotEmpty() && selectedParentId.isNotBlank()) {
                        Text(if (isFilament) "新建种类" else "新建二级")
                    }
                }
                when {
                    parentOptions.isEmpty() -> Text(
                        if (isFilament) "尚无一级品牌，点击“新建品牌”添加。" else "尚无一级分类，点击“新建一级”添加分类。",
                        color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall,
                    )
                    selectedParentId.isBlank() -> Text(
                        if (isFilament) "请选择一级品牌，再选择对应耗材种类。" else "请选择一级分类，再选择对应二级分类。",
                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
                    )
                    leafOptions.isEmpty() -> Text(
                        if (isFilament) "该品牌尚无二级耗材种类，点击“新建种类”添加。" else "该一级分类尚无二级分类，点击“新建二级”添加。",
                        color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall,
                    )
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
                    ComponentPhotoEditor(description = imageUrl, onDescriptionChange = { imageUrl = it }, session = photoSession, title = "零件照片")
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
                            require(
                                initial != null && remaining != null && initial > BigDecimal.ZERO &&
                                    remaining >= BigDecimal.ZERO && remaining <= initial
                            ) {
                                "初始净重必须大于零，当前余量必须在 0 到初始净重之间（不能超过 100%）。"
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
            ) { Text(if (filament != null || part != null) "保存" else if (isFilament) "导入耗材" else "确认入库") }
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
        val safeColors = remember(tileColors) { filamentTileGradientColors(tileColors) }
        val representativeColor = remember(safeColors) {
            Color(
                red = safeColors.map { it.red }.average().toFloat(),
                green = safeColors.map { it.green }.average().toFloat(),
                blue = safeColors.map { it.blue }.average().toFloat(),
            )
        }
        val frameColor = remember(representativeColor) { filamentProgressTrackColor(representativeColor) }
        val labelColor = if (tileColors.map { it.luminance() }.average() > 0.52) Color(0xFF202124) else Color.White
        val remainingPercent = filamentRemainingPercentage(item.remaining, item.initial)
        val remainingFraction = filamentRemainingFraction(item.remaining, item.initial)
        val low = runCatching {
            item.minimum.toBigDecimal() > BigDecimal.ZERO && item.remaining.toBigDecimal() <= item.minimum.toBigDecimal()
        }.getOrDefault(false)
        Card(
            modifier = Modifier.fillMaxWidth().height(76.dp).combinedClickable(
                onClick = onOpenDetail,
                onLongClick = { menu = true },
            ),
            shape = RoundedCornerShape(11.dp),
            colors = CardDefaults.cardColors(containerColor = frameColor),
            border = androidx.compose.foundation.BorderStroke(1.dp, frameColor.copy(alpha = 0.95f)),
        ) {
            Row(
                Modifier.fillMaxSize().padding(3.dp).clip(RoundedCornerShape(8.dp)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Left information field and right gauge share one dark, high-contrast
                // outer color-card frame; the colored spool swatch no longer floats alone.
                Column(
                    Modifier.weight(1f).fillMaxHeight()
                        .background(Brush.horizontalGradient(safeColors))
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                    horizontalAlignment = Alignment.Start,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(item.material, color = labelColor, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                    Text(item.color, color = labelColor, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(remainingPercent, color = labelColor, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                        if (low) Text("低库存", color = labelColor, style = MaterialTheme.typography.labelSmall)
                    }
                }
                FilamentRemainingIndicator(
                    fraction = remainingFraction,
                    colors = safeColors,
                    modifier = Modifier.width(18.dp).fillMaxHeight()
                        .padding(start = 1.dp, end = 1.dp),
                )
            }
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(text = { Text("库存变动") }, onClick = { menu = false; onStockChange() })
        }
    }
}

/** Compact vertical gauge: no numeric labels, only five coarse tick marks. */
@Composable
private fun FilamentRemainingIndicator(
    fraction: Float?,
    colors: List<Color>,
    modifier: Modifier = Modifier,
) {
    val safeColors = filamentTileGradientColors(colors)
    val representativeColor = remember(safeColors) {
        Color(
            red = safeColors.map { it.red }.average().toFloat(),
            green = safeColors.map { it.green }.average().toFloat(),
            blue = safeColors.map { it.blue }.average().toFloat(),
        )
    }
    val trackColor = remember(representativeColor) { filamentProgressTrackColor(representativeColor) }
    Canvas(modifier.background(trackColor).padding(horizontal = 3.dp, vertical = 5.dp)) {
        val radius = CornerRadius(3.dp.toPx(), 3.dp.toPx())
        drawRoundRect(
            color = Color(0xFF080A0D),
            size = Size(size.width, size.height),
            cornerRadius = radius,
        )
        val visibleFraction = fraction?.coerceIn(0f, 1f) ?: 0f
        val filledHeight = size.height * visibleFraction
        if (filledHeight > 0f) {
            drawRoundRect(
                brush = Brush.verticalGradient(safeColors, startY = 0f, endY = size.height),
                topLeft = Offset(0f, size.height - filledHeight),
                size = Size(size.width, filledHeight),
                cornerRadius = radius,
            )
        }
        // 100%, 75%, 50%, 25%, 0% — visible ticks, without distracting text.
        for (index in 0..4) {
            val y = size.height * (index / 4f)
            drawLine(
                color = Color.White.copy(alpha = 0.96f),
                start = Offset(-1.dp.toPx(), y),
                end = Offset(size.width + 1.dp.toPx(), y),
                strokeWidth = 2.1.dp.toPx(),
            )
        }
        drawRoundRect(
            color = Color.White.copy(alpha = 0.6f),
            size = Size(size.width, size.height),
            cornerRadius = radius,
            style = Stroke(width = 0.8.dp.toPx()),
        )
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun FilamentMovementDialog(
    item: LocalFilament,
    onDismiss: () -> Unit,
    onMovement: (String, String, String, String) -> Unit,
) {
    var amount by remember(item.id) { mutableStateOf("100") }
    var movementType by remember(item.id) { mutableStateOf("outbound") }
    var reason by remember(item.id) { mutableStateOf("耗材使用消耗") }
    var note by remember(item.id) { mutableStateOf("") }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier.fillMaxWidth().imePadding().navigationBarsPadding().padding(horizontal = 24.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("耗材库存变动", style = MaterialTheme.typography.titleLarge)
            Text("品牌：${item.brand}")
            Text("种类：${item.material}")
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ColorSwatch(item.colorStops, Modifier.size(42.dp))
                Column {
                    Text("颜色：${item.color}")
                    Text("当前余量：${item.remaining} g", style = MaterialTheme.typography.bodySmall)
                    Text("初始净重：${item.initial} g", style = MaterialTheme.typography.bodySmall)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("outbound" to "出库", "adjustment" to "调整").forEach { (type, label) ->
                    FilterChip(
                        selected = movementType == type,
                        onClick = {
                            movementType = type
                            reason = if (type == "outbound") "耗材使用消耗" else "耗材余量调整"
                            amount = if (type == "adjustment") "-1" else "1"
                        },
                        label = { Text(label) },
                    )
                }
            }
            OutlinedTextField(
                amount, { amount = it },
                label = { Text(if (movementType == "adjustment") "余量调整（g，可正可负，不超过初始净重）" else "出库重量（g）") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true, modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(reason, { reason = it }, label = { Text("变动原因") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(note, { note = it }, label = { Text("备注（可选）") }, minLines = 2, modifier = Modifier.fillMaxWidth())
            Button(onClick = { onMovement(amount, movementType, reason, note) }, modifier = Modifier.fillMaxWidth()) { Text("保存库存变动") }
            TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) { Text("取消") }
        }
    }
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

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun MiscMovementDialog(
    item: LocalMiscItem,
    onDismiss: () -> Unit,
    onMovement: (String, String, String, String) -> Unit,
) {
    var amount by remember(item.id) { mutableStateOf("1") }
    var movementType by remember(item.id) { mutableStateOf("outbound") }
    var reason by remember(item.id) { mutableStateOf("零件出库") }
    var note by remember(item.id) { mutableStateOf("") }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier.fillMaxWidth().imePadding().navigationBarsPadding().padding(horizontal = 24.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("零件库存变动", style = MaterialTheme.typography.titleLarge)
            Text(item.name, style = MaterialTheme.typography.titleMedium)
            Text("当前库存：${item.quantity} ${item.unit}", style = MaterialTheme.typography.bodySmall)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("inbound" to "入库", "outbound" to "出库", "adjustment" to "调整").forEach { (type, label) ->
                    FilterChip(
                        selected = movementType == type,
                        onClick = {
                            movementType = type
                            reason = when (type) { "inbound" -> "零件入库"; "outbound" -> "零件出库"; else -> "零件库存调整" }
                            amount = if (type == "adjustment") "-1" else "1"
                        },
                        label = { Text(label) },
                    )
                }
            }
            OutlinedTextField(
                value = amount,
                onValueChange = { value ->
                    amount = value.filterIndexed { index, char -> char.isDigit() || (char == '-' && index == 0) }
                },
                label = { Text(if (movementType == "adjustment") "库存调整（${item.unit}，可正可负）" else "变动数量（${item.unit}）") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true, modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(reason, { reason = it }, label = { Text("变动原因") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(note, { note = it }, label = { Text("备注（可选）") }, minLines = 2, modifier = Modifier.fillMaxWidth())
            Button(onClick = { onMovement(amount, movementType, reason, note) }, modifier = Modifier.fillMaxWidth()) { Text("保存库存变动") }
            TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) { Text("取消") }
        }
    }
}

@Composable
private fun EmptyInventoryHint(text: String) {
    Card(Modifier.fillMaxWidth()) { Text(text, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TypedInventoryDetailDialog(
    filament: LocalFilament?,
    part: LocalMiscItem?,
    locationName: String?,
    recentMovements: List<LocalTypedMovement>,
    groupPaths: Map<String, String>,
    onDismiss: () -> Unit,
    onEdit: () -> Unit,
    onStockChange: () -> Unit,
    onPrint: () -> Unit,
    onDelete: () -> Unit,
) {
    val isFilament = filament != null
    val title = filament?.let { "${it.brand} ${it.material} ${it.color}" } ?: part?.name.orEmpty()
    var deleteConfirmation by remember(filament?.id ?: part?.id) { mutableStateOf(false) }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth().fillMaxHeight(0.96f).padding(12.dp),
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 8.dp,
        ) {
            Column(Modifier.fillMaxSize()) {
                TopAppBar(
                    title = { Text(title, maxLines = 1) },
                    navigationIcon = { TextButton(onClick = onDismiss) { Text("返回") } },
                )
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item {
                        SectionPane(title = if (isFilament) "耗材信息" else "零件信息") {
                            if (filament != null) {
                                ColorSwatch(filament.colorStops, Modifier.fillMaxWidth().height(96.dp))
                                ValueBlock(label = "品牌", value = filament.brand)
                                ValueBlock(label = "耗材种类", value = filament.material)
                                ValueBlock(label = "颜色", value = filament.color)
                                ValueBlock(label = "线径", value = "${filament.diameter} mm")
                                ValueBlock(label = "初始净重", value = "${filament.initial} g")
                                ValueBlock(label = "当前余量", value = "${filament.remaining} g")
                                ValueBlock(label = "最低余量", value = "${filament.minimum} g")
                                Text(
                                    filamentRemainingPercentage(filament.remaining, filament.initial),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                filament.sku?.takeIf(String::isNotBlank)?.let { ValueBlock(label = "耗材编号", value = it) }
                                filament.note?.takeIf(String::isNotBlank)?.let { ValueBlock(label = "备注", value = it) }
                            } else if (part != null) {
                                PartImagePreview(part.imageMarker, Modifier.fillMaxWidth().height(160.dp))
                                ValueBlock(label = "零件名称", value = part.name)
                                part.sku?.takeIf(String::isNotBlank)?.let { ValueBlock(label = "编号", value = it) }
                                ValueBlock(label = "当前库存", value = "${part.quantity} ${part.unit}")
                                ValueBlock(label = "最低库存", value = "${part.minStock} ${part.unit}")
                                part.description?.takeIf(String::isNotBlank)?.let { ValueBlock(label = "说明", value = it) }
                            }
                            ValueBlock(label = "存储仓位", value = locationName?.takeIf(String::isNotBlank) ?: "尚未分配仓位")
                        }
                    }
                    item {
                        SectionPane(title = "操作") {
                            Button(onClick = onEdit, modifier = Modifier.fillMaxWidth()) { Text(if (isFilament) "编辑耗材" else "编辑零件") }
                            OutlinedButton(onClick = onStockChange, modifier = Modifier.fillMaxWidth()) { Text("记录库存变动") }
                            OutlinedButton(onClick = onPrint, modifier = Modifier.fillMaxWidth()) { Text("打印标签") }
                            TextButton(onClick = { deleteConfirmation = true }, modifier = Modifier.fillMaxWidth()) { Text("删除${if (isFilament) "耗材" else "零件"}", color = MaterialTheme.colorScheme.error) }
                        }
                    }
                    item {
                        SectionPane(title = "最近库存变动") {
                            if (recentMovements.isEmpty()) {
                                Text("暂无库存变动记录。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            } else recentMovements.forEachIndexed { index, movement ->
                                if (index > 0) androidx.compose.material3.HorizontalDivider()
                                Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text(when (movement.movementType) {
                                            "inbound" -> "入库"
                                            "outbound" -> "出库"
                                            else -> "库存调整"
                                        }, style = MaterialTheme.typography.titleSmall)
                                        Text("${movement.quantity} ${movement.unit}", style = MaterialTheme.typography.titleSmall)
                                    }
                                    Text(movement.reason, style = MaterialTheme.typography.bodyMedium)
                                    movement.note.takeIf(String::isNotBlank)?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                                    val sourcePath = movement.sourceGroupId?.let(groupPaths::get)
                                    val destinationPath = movement.destinationGroupId?.let(groupPaths::get)
                                    when {
                                        sourcePath != null && destinationPath != null && sourcePath != destinationPath ->
                                            Text("仓位：$sourcePath → $destinationPath", style = MaterialTheme.typography.bodySmall)
                                        destinationPath != null ->
                                            Text("仓位：$destinationPath", style = MaterialTheme.typography.bodySmall)
                                        sourcePath != null ->
                                            Text("仓位：$sourcePath", style = MaterialTheme.typography.bodySmall)
                                    }
                                    Text(formatShortLocalTimestamp(movement.happenedAt), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (deleteConfirmation) {
        AlertDialog(
            onDismissRequest = { deleteConfirmation = false },
            title = { Text("确认删除") },
            text = { Text("确定删除${if (isFilament) "该耗材" else "该零件"}吗？此操作会将记录标记为已删除。") },
            confirmButton = {
                TextButton(onClick = { deleteConfirmation = false; onDelete() }) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { deleteConfirmation = false }) { Text("取消") } },
        )
    }
}

