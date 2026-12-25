package com.componentvault.android.ui.screen

import com.componentvault.android.R

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.material3.ListItem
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
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items as lazyColumnItems
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.items as lazyGridItems
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.componentvault.android.data.InventoryDatabaseHelper
import com.componentvault.android.data.InventoryImageStore
import com.componentvault.android.data.TYPED_MOVEMENT_KIND_SQL
import com.componentvault.android.data.WarehouseTreeRepository
import com.componentvault.android.data.enqueueEntity
import com.componentvault.android.data.randomId
import com.componentvault.android.data.utcNow
import com.componentvault.android.model.ComponentLabelSeed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.math.BigDecimal
import org.json.JSONArray
import java.util.Locale
import java.text.Normalizer

internal fun normalizeTypedInventorySearch(value: String): String =
    Normalizer.normalize(value, Normalizer.Form.NFKC).lowercase(Locale.ROOT)

private fun isFilamentLowStock(item: LocalFilament): Boolean {
    val minimum = item.minimum.toBigDecimalOrNull() ?: return false
    val remaining = item.remaining.toBigDecimalOrNull() ?: return false
    return minimum > BigDecimal.ZERO && remaining <= minimum
}

private data class LocalFilament(
    val id: String, val material: String, val brand: String, val color: String,
    val colorHex: String?, val colorStops: List<String>, val remaining: String, val initial: String,
    val minimum: String, val diameter: String, val sku: String?, val spoolWeight: String?, val note: String?, val groupId: String?,
    val tagUids: Set<String> = emptySet(),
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

// A canceled Compose effect can still be finishing synchronous SQLite work on IO.
// Keep the helper alive for the whole operation, including its last cursor or transaction.
private suspend fun <T> withTypedInventoryDatabase(
    context: Context,
    writable: Boolean = false,
    operation: (SQLiteDatabase) -> T,
): T = withContext(Dispatchers.IO) {
    val helper = InventoryDatabaseHelper(context.applicationContext)
    try {
        operation(if (writable) helper.writableDatabase else helper.readableDatabase)
    } finally {
        helper.close()
    }
}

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

/**
 * Keep typed-inventory filter choices aligned with records that actually exist.
 * The warehouse tree can intentionally contain empty categories for future stock;
 * those nodes should not appear as selectable filters until an item uses them.
 */
internal fun typedInventoryExistingParentFilterOptions(
    parentOptions: List<Pair<String, String>>,
    groups: List<WarehouseTreeRepository.GroupOption>,
    existingGroupIds: Set<String>,
): List<Pair<String, String>> {
    val existingParentIds = groups.asSequence()
        .filter { it.id in existingGroupIds }
        .map { it.parentId }
        .toSet()
    return parentOptions.filter { (id, _) -> id in existingParentIds }
}

/** Returns only in-use material nodes for filament filters; parts keep their full tree. */
internal fun typedInventoryExistingChildFilterGroups(
    isFilament: Boolean,
    groups: List<WarehouseTreeRepository.GroupOption>,
    existingGroupIds: Set<String>,
): List<WarehouseTreeRepository.GroupOption> = if (isFilament) {
    groups.filter { it.id in existingGroupIds }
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
/** A fixed light-neutral track; never derive its background from filament color. */
internal fun filamentProgressTrackColor(): Color = Color(0xFFE1E4E8)

internal fun filamentRemainingFraction(remainingWeight: String, initialWeight: String): Float? = runCatching {
    val remaining = remainingWeight.toBigDecimal()
    val initial = initialWeight.toBigDecimal()
    require(remaining >= BigDecimal.ZERO && initial > BigDecimal.ZERO)
    (remaining.divide(initial, 6, java.math.RoundingMode.HALF_UP).toFloat())
        .takeIf { it.isFinite() }
        ?.coerceIn(0f, 1f)
}.getOrNull()

/**
 * All filament gauges use the same neutral track regardless of spool color.
 * The actual position is separately marked with a double-stroke indicator.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TypedInventoryScreen(
    contentPadding: PaddingValues,
    inventoryType: String,
    dockAction: Boolean = false,
    onPrintGroupLabel: (String, String) -> Unit = { _, _ -> },
    onPrintTypedItemLabel: (ComponentLabelSeed) -> Unit = {},
    onInventoryChanged: () -> Unit = {},
    dockAddRequested: Boolean = false,
    onDockAddHandled: () -> Unit = {},
    snackbarHostState: SnackbarHostState,
    onAddActionExpandedChange: (Boolean) -> Unit = {},
) {
    val text = rememberFeatureText()
    val context = LocalContext.current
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
    var lowStockOnly by remember { mutableStateOf(false) }
    var filaments by remember { mutableStateOf(emptyList<LocalFilament>()) }
    var parts by remember { mutableStateOf(emptyList<LocalMiscItem>()) }
    var editorVisible by remember { mutableStateOf(false) }
    var importChooserVisible by remember { mutableStateOf(false) }
    var rfidBatchVisible by remember { mutableStateOf(false) }
    var editingFilament by remember { mutableStateOf<LocalFilament?>(null) }
    var editingPart by remember { mutableStateOf<LocalMiscItem?>(null) }
    var movementFilament by remember { mutableStateOf<LocalFilament?>(null) }
    var initialFilamentMovementType by remember { mutableStateOf("outbound") }
    var movementPart by remember { mutableStateOf<LocalMiscItem?>(null) }
    var detailFilament by remember { mutableStateOf<LocalFilament?>(null) }
    var detailPart by remember { mutableStateOf<LocalMiscItem?>(null) }
    var partActions by remember { mutableStateOf<LocalMiscItem?>(null) }
    var partToTransfer by remember { mutableStateOf<LocalMiscItem?>(null) }
    var partToDelete by remember { mutableStateOf<LocalMiscItem?>(null) }
    var recentTypedMovements by remember { mutableStateOf(emptyList<LocalTypedMovement>()) }

    val onAddOrImport = remember(showFilament) {
        {
            if (showFilament) importChooserVisible = true
            else { editingFilament = null; editingPart = null; editorVisible = true }
        }
    }
    LaunchedEffect(dockAddRequested) {
        if (dockAddRequested) {
            onDockAddHandled()
            onAddOrImport()
        }
    }

    LaunchedEffect(inventoryType) {
        selectedParentFilter = ""
        selectedChildFilter = ""
        lowStockOnly = false
    }

    LaunchedEffect(refresh) {
        val snapshot = withTypedInventoryDatabase(context) { db ->
            val loadedFilaments = mutableListOf<LocalFilament>()
            db.rawQuery(
                "SELECT id,material,brand,color_name,color_hex,color_stops_json,remaining_weight_g,initial_weight_g,min_stock_g,diameter_mm,sku,spool_weight_g,note,group_id,rfid_tag_uids_json FROM filament_inventory WHERE deleted=0 ORDER BY brand,material,color_name",
                null,
            ).use { c ->
                while (c.moveToNext()) loadedFilaments += LocalFilament(
                    c.getString(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4),
                    runCatching { JSONArray(c.getString(5)).let { json -> List(json.length()) { index -> json.getString(index) } } }
                        .getOrDefault(listOfNotNull(c.getString(4))),
                    c.getString(6), c.getString(7), c.getString(8) ?: "0", c.getString(9),
                    c.getString(10), c.getString(11), c.getString(12), c.getString(13),
                    com.componentvault.android.data.FilamentRfidTags.read(c.getString(14), c.getString(10), c.getString(12)),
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
            val loadedPartOptions = WarehouseTreeRepository.options(db, WarehouseTreeRepository.PARTS_ROOT_ID)
            val loadedFilamentOptions = WarehouseTreeRepository.options(db, WarehouseTreeRepository.FILAMENT_ROOT_ID)
            val loadedPartParents = WarehouseTreeRepository.parentOptions(db, WarehouseTreeRepository.PARTS_ROOT_ID)
            val loadedFilamentParents = WarehouseTreeRepository.parentOptions(db, WarehouseTreeRepository.FILAMENT_ROOT_ID)
            TypedInventorySnapshot(
                filaments = loadedFilaments,
                parts = loadedParts,
                groupPaths = (loadedPartOptions + loadedFilamentOptions).associate { it.id to it.path },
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
        recentTypedMovements = if (selectedId.isNullOrBlank()) emptyList() else withTypedInventoryDatabase(context) { db ->
            db.rawQuery(
                "SELECT id,$TYPED_MOVEMENT_KIND_SQL,quantity,unit,reason,COALESCE(note,''),happened_at," +
                    "source_group_id,destination_group_id " +
                    "FROM typed_inventory_movements tm WHERE inventory_type=? AND item_id=? AND deleted=0 " +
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
        successMessage: String = text.get(R.string.feature_saved_locally_changes_have_been_queued_for_sync_0),
    ) {
        scope.launch {
            try {
                withTypedInventoryDatabase(context, writable = true) { db ->
                    db.beginTransaction()
                    try {
                        action(db)
                        db.setTransactionSuccessful()
                    } finally {
                        db.endTransaction()
                    }
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Exception) {
                val details = error.message ?: text.get(R.string.feature_inventory_operation_failed_1)
                if (onError != null) onError(details)
                else snackbarHostState.showSnackbar(details, withDismissAction = true)
                return@launch
            }
            refresh++
            onInventoryChanged()
            onDone?.invoke()
            snackbarHostState.showSnackbar(successMessage, withDismissAction = true)
        }
    }

    // The query includes every non-deleted spool, including those with 0 g remaining.
    // Unassigned legacy spools stay in the unfiltered list and supply no category option.
    val currentFilamentGroupIds = remember(filaments) {
        filaments.mapNotNull { it.groupId }.toSet()
    }
    val activeGroupOptions = remember(showFilament, filamentGroupOptions, partGroupOptions, currentFilamentGroupIds) {
        if (showFilament) typedInventoryExistingChildFilterGroups(true, filamentGroupOptions, currentFilamentGroupIds)
        else partGroupOptions
    }
    val activeParentOptions = remember(showFilament, filamentParentOptions, filamentGroupOptions, partParentOptions, currentFilamentGroupIds) {
        if (showFilament) typedInventoryExistingParentFilterOptions(filamentParentOptions, filamentGroupOptions, currentFilamentGroupIds)
        else partParentOptions
    }
    // Keep the child selector independent from the parent selector. For filament,
    // the child value is a material name shared by every brand; for parts it is
    // the unique storage-slot group ID.
    val activeChildOptions = remember(showFilament, activeGroupOptions) {
        typedInventoryChildFilterOptions(showFilament, activeGroupOptions)
    }
    LaunchedEffect(showFilament, activeParentOptions, activeChildOptions) {
        if (selectedParentFilter.isNotBlank() && activeParentOptions.none { it.first == selectedParentFilter }) {
            selectedParentFilter = ""
        }
        val availableChildKeys = activeChildOptions.map { typedInventoryChildFilterKey(showFilament, it) }.toSet()
        if (selectedChildFilter.isNotBlank() && selectedChildFilter !in availableChildKeys) {
            selectedChildFilter = ""
        }
    }
    val selectedParentName = activeParentOptions.firstOrNull { it.first == selectedParentFilter }?.second
    val selectedChildName = activeChildOptions.firstOrNull {
        typedInventoryChildFilterKey(showFilament, it).equals(selectedChildFilter, ignoreCase = true)
    }?.let { typedInventoryChildFilterLabel(showFilament, it) }
    val normalizedQuery = normalizeTypedInventorySearch(searchQuery.trim())
    val groupsById = remember(activeGroupOptions) { activeGroupOptions.associateBy { it.id } }
    fun matchesWarehouse(groupId: String?): Boolean = typedInventoryGroupMatchesFilters(
        isFilament = showFilament,
        group = groupsById[groupId],
        selectedParentId = selectedParentFilter,
        selectedChildKey = selectedChildFilter,
    )
    val indexedFilaments = remember(filaments, groupPaths) {
        filaments.map { item ->
            item to listOf(item.brand, item.material, item.color, item.sku.orEmpty(), groupPaths[item.groupId].orEmpty())
                .map(::normalizeTypedInventorySearch)
        }
    }
    val indexedParts = remember(parts, groupPaths) {
        parts.map { item ->
            item to listOf(item.name, item.sku.orEmpty(), item.description.orEmpty(), groupPaths[item.groupId].orEmpty())
                .map(::normalizeTypedInventorySearch)
        }
    }
    val filteredFilaments = remember(indexedFilaments, normalizedQuery, selectedParentFilter, selectedChildFilter, groupsById, lowStockOnly, showFilament) {
        if (!showFilament) emptyList() else indexedFilaments.mapNotNull { (item, fields) ->
            item.takeIf {
                matchesWarehouse(item.groupId) &&
                    (!lowStockOnly || isFilamentLowStock(item)) &&
                    (normalizedQuery.isBlank() || fields.any { normalizedQuery in it })
            }
        }
    }
    val filteredParts = remember(indexedParts, normalizedQuery, selectedParentFilter, selectedChildFilter, groupsById, lowStockOnly, showFilament) {
        if (showFilament) emptyList() else indexedParts.mapNotNull { (item, fields) ->
            item.takeIf {
                matchesWarehouse(item.groupId) &&
                    (!lowStockOnly || (item.minStock > 0 && item.quantity <= item.minStock)) &&
                    (normalizedQuery.isBlank() || fields.any { normalizedQuery in it })
            }
        }
    }
    val existingRfidTagUids = remember(filaments) {
        filaments.flatMap { it.tagUids }.toSet()
    }

    Box(Modifier.fillMaxSize().padding(contentPadding).consumeWindowInsets(contentPadding).imePadding()) {
        Column(
            Modifier.fillMaxSize().padding(horizontal = inventoryContentEdge(), vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val inventoryControls: @Composable () -> Unit = {
                Column(
                    Modifier.fillMaxWidth().testTag("typed_inventory_controls"),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    VaultSearchBar(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = text.get(
                            if (showFilament) R.string.feature_search_filament_brand_color_or_sku_2
                            else R.string.feature_search_parts_sku_or_description_3,
                        ),
                    )
                    VaultFilterChipRow {
                        FilterChip(selected = !lowStockOnly, onClick = { lowStockOnly = false },
                            label = { Text(text.get(R.string.feature_all_6)) })
                        FilterChip(selected = lowStockOnly, onClick = { lowStockOnly = true },
                            label = { Text(text.get(R.string.feature_low_stock_125)) })
                        VaultDropdownFilterChip(
                            label = "${text.get(if (showFilament) R.string.feature_brand_4 else R.string.feature_shelf_5)}: ${selectedParentName ?: text.get(R.string.feature_all_6)}",
                            selected = selectedParentName != null,
                            onClear = if (selectedParentName != null) ({ selectedParentFilter = "" }) else null,
                        ) { dismiss ->
                            DropdownMenuItem(text = { Text(text.get(if (showFilament) R.string.feature_all_brands_7 else R.string.feature_all_shelves_8)) },
                                onClick = { selectedParentFilter = ""; dismiss() })
                            activeParentOptions.forEach { (id, name) ->
                                DropdownMenuItem(text = { Text(name) }, onClick = { selectedParentFilter = id; dismiss() })
                            }
                        }
                        VaultDropdownFilterChip(
                            label = "${text.get(if (showFilament) R.string.feature_material_9 else R.string.feature_storage_slot_10)}: ${selectedChildName ?: text.get(R.string.feature_all_6)}",
                            selected = selectedChildName != null,
                            onClear = if (selectedChildName != null) ({ selectedChildFilter = "" }) else null,
                        ) { dismiss ->
                            DropdownMenuItem(text = { Text(text.get(if (showFilament) R.string.feature_all_materials_11 else R.string.feature_all_storage_slots_12)) },
                                onClick = { selectedChildFilter = ""; dismiss() })
                            activeChildOptions.forEach { option ->
                                DropdownMenuItem(
                                    text = { Text(text.displayGroupPath(typedInventoryChildFilterLabel(showFilament, option))) },
                                    onClick = { selectedChildFilter = typedInventoryChildFilterKey(showFilament, option); dismiss() },
                                )
                            }
                        }
                    }
                }
            }

            if (showFilament) {
                val unassigned = text.get(R.string.feature_unassigned_brand_13)
                val grouped = remember(filteredFilaments, unassigned) {
                    filteredFilaments.groupBy { item -> item.brand.ifBlank { unassigned } }
                        .toSortedMap(String.CASE_INSENSITIVE_ORDER)
                }
                val gridState = rememberLazyGridState()
                VaultScrollDirection({ gridState.firstVisibleItemIndex to gridState.firstVisibleItemScrollOffset }, onAddActionExpandedChange)
                LazyVerticalGrid(
                    state = gridState,
                    columns = GridCells.Adaptive(minSize = 126.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)),
                    modifier = Modifier.fillMaxSize().testTag("typed_inventory_filament_grid"),
                    contentPadding = PaddingValues(bottom = 80.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    item(key = "filament-controls", span = { GridItemSpan(maxLineSpan) }) { inventoryControls() }
                    if (filteredFilaments.isEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            EmptyInventoryHint(text.get(R.string.feature_no_filament_yet_use_import_to_add_a_spool_and_create_brands_or_mat_14))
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
                                onStockChange = { initialFilamentMovementType = "outbound"; movementFilament = item },
                            )
                        }
                    }
                }
            } else {
                val unassigned = text.get(R.string.feature_unassigned_category_15)
                val grouped = remember(filteredParts, groupPaths, unassigned) {
                    filteredParts.groupBy { item -> groupPaths[item.groupId]?.split(" / ")?.getOrNull(1) ?: unassigned }
                        .toSortedMap(String.CASE_INSENSITIVE_ORDER)
                }
                val listState = rememberLazyListState()
                VaultScrollDirection({ listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }, onAddActionExpandedChange)
                LazyColumn(
                    Modifier.fillMaxSize().testTag("typed_inventory_parts_list"),
                    state = listState,
                    contentPadding = PaddingValues(bottom = 80.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    item(key = "parts-controls") { inventoryControls() }
                    if (filteredParts.isEmpty()) item {
                        EmptyInventoryHint(text.get(R.string.feature_no_parts_yet_use_import_to_add_parts_and_create_categories_16))
                    }
                    grouped.forEach { (category, itemsInCategory) ->
                        item(key = "part-category-$category") {
                            Text(category, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp, bottom = 2.dp))
                        }
                        lazyColumnItems(itemsInCategory, key = { it.id }) { item ->
                            PartInventoryCard(
                                item = item,
                                locationName = groupPaths[item.groupId],
                                onOpen = { detailPart = item; detailFilament = null },
                                onActions = { partActions = item },
                            )
                        }
                    }
                }
            }
        }

        if (!dockAction) {
            InventoryAddImportFloatingActionButton(
                onClick = onAddOrImport,
                modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
            )
        }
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
            onStockChange = { initialFilamentMovementType = "outbound"; movementFilament = item },
            onRestock = { initialFilamentMovementType = "inbound"; movementFilament = item },
            onPrint = {
                onPrintTypedItemLabel(ComponentLabelSeed(
                    sku = item.sku?.takeIf(String::isNotBlank) ?: "FILAMENT-${item.id.takeLast(10)}",
                    name = item.material.ifBlank { text.get(R.string.feature_3d_printing_filament_20) },
                    category = "耗材",
                    packageName = item.material,
                    location = groupPaths[item.groupId].orEmpty(),
                    quantity = 0,
                    minStock = 0,
                    brand = item.brand,
                    color = item.color,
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
            onClearSecondTag = if (item.tagUids.size > 1) {
                {
                    val tags = item.tagUids.toList()
                    val sideA = tags.first()
                    val sideB = tags.drop(1).toSet()
                    val cleanedNote = item.note
                        ?.lines()
                        ?.filterNot { line ->
                            val match = Regex("RFID UID:\\s*([0-9A-Fa-f]+)", RegexOption.IGNORE_CASE).find(line)
                            match != null && match.groupValues[1].uppercase(Locale.ROOT) in sideB
                        }
                        ?.joinToString("\n")
                        ?.trim()
                        ?.takeIf(String::isNotBlank)
                    val now = utcNow()
                    mutate({ db ->
                        db.execSQL(
                            "UPDATE filament_inventory SET rfid_tag_uids_json=?,note=?,updated_at=? WHERE id=?",
                            arrayOf(JSONArray(listOf(sideA)).toString(), cleanedNote, now, item.id),
                        )
                        enqueueEntity(db, "filament", item.id, now)
                    }, onDone = {
                        val prefs = context.getSharedPreferences(com.componentvault.android.data.InventoryPreferenceKeys.PREFS_NAME, android.content.Context.MODE_PRIVATE)
                        com.componentvault.android.data.FilamentRfidDeliveryState.acknowledge(prefs, emptyMap(), setOf(item.id))
                        detailFilament = item.copy(tagUids = setOf(sideA), note = cleanedNote)
                    })
                }
            } else null,
        )
    }
    fun editPart(item: LocalMiscItem) {
        editingPart = item
        editingFilament = null
        editorVisible = true
        detailPart = null
    }

    fun printPart(item: LocalMiscItem) {
        val path = groupPaths[item.groupId].orEmpty().split(" / ")
        onPrintTypedItemLabel(ComponentLabelSeed(
            sku = item.sku?.takeIf(String::isNotBlank) ?: "PART-${item.id.takeLast(10)}",
            name = item.name,
            category = path.getOrNull(1).orEmpty().ifBlank { text.get(R.string.feature_parts_23) },
            packageName = path.getOrNull(2).orEmpty(),
            location = groupPaths[item.groupId].orEmpty(),
            quantity = item.quantity,
            minStock = item.minStock,
            sourceLabel = "零件库存",
            rawPayload = "component-vault://typed-inventory/misc/${item.id}",
        ))
    }

    fun deletePart(item: LocalMiscItem) {
        val now = utcNow()
        mutate({ db ->
            db.execSQL("UPDATE misc_inventory SET deleted=1,updated_at=? WHERE id=?", arrayOf(now, item.id))
            enqueueEntity(db, "misc_item", item.id, now)
        }, onDone = { detailPart = null })
    }

    partActions?.let { item ->
        VaultQuickActionSheet(onDismissRequest = { partActions = null }) {
            Text(item.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
            val actions = listOf(
                Triple(R.string.feature_stock_change_126, R.drawable.v2_arrow_left_right) { movementPart = item },
                Triple(R.string.feature_transfer_stock_142, R.drawable.v2_boxes) { partToTransfer = item },
                Triple(R.string.feature_edit_part_175, R.drawable.v2_pencil) { editPart(item) },
                Triple(R.string.feature_print_label_177, R.drawable.v2_tag) { printPart(item) },
                Triple(R.string.feature_delete_188, R.drawable.v2_trash2) { partToDelete = item },
            )
            actions.forEachIndexed { index, (label, iconRes, action) ->
                val isDelete = label == R.string.feature_delete_188
                val tint = if (isDelete) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                ListItem(
                    leadingContent = {
                        Icon(painterResource(iconRes), contentDescription = null, modifier = Modifier.size(18.dp), tint = tint)
                    },
                    headlineContent = { Text(text.get(label), color = if (isDelete) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface) },
                    trailingContent = {
                        Icon(painterResource(R.drawable.v2_chevron_right), contentDescription = null, modifier = Modifier.size(15.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    },
                    modifier = Modifier.fillMaxWidth().clickable {
                        partActions = null
                        action()
                    },
                )
            }
        }
    }
    partToTransfer?.let { item ->
        PartTransferDialog(item = item, groupOptions = partGroupOptions, onDismiss = { partToTransfer = null }) { groupId ->
            val now = utcNow()
            val movementId = "move-${randomId()}"
            mutate(action = { db ->
                check(WarehouseTreeRepository.isSelectableLeaf(db, WarehouseTreeRepository.PARTS_ROOT_ID, groupId)) {
                    text.get(R.string.feature_select_an_existing_second_level_parts_category_17)
                }
                db.execSQL("UPDATE misc_inventory SET group_id=?,updated_at=? WHERE id=?", arrayOf(groupId, now, item.id))
                enqueueEntity(db, "misc_item", item.id, now)
                db.insertOrThrow("typed_inventory_movements", null, ContentValues().apply {
                    put("id", movementId); put("inventory_type", "misc"); put("item_id", item.id)
                    put("movement_type", "adjustment"); put("quantity", "0"); put("unit", text.displayUnit(item.unit))
                    put("reason", "零件分类转移"); put("source_group_id", item.groupId)
                    put("destination_group_id", groupId); put("happened_at", now)
                    put("updated_at", now); put("deleted", 0)
                })
                enqueueEntity(db, "typed_inventory_movement", movementId, now)
            })
        }
    }
    partToDelete?.let { item ->
        TypedInventoryDeleteConfirmation(
            isFilament = false,
            onDismiss = { partToDelete = null },
            onDelete = { partToDelete = null; deletePart(item) },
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
            onEdit = { editPart(item) },
            onStockChange = { movementPart = item },
            onPrint = { printPart(item) },
            onDelete = { deletePart(item) },
        )
    }

    if (importChooserVisible) {
        VaultQuickActionSheet(onDismissRequest = { importChooserVisible = false }) {
            Column(
                Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(text.get(R.string.feature_choose_import_method_25), style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp))
                ListItem(
                    headlineContent = { Text(text.get(R.string.feature_manual_import_26)) },
                    supportingContent = { Text(text.get(R.string.feature_enter_the_brand_material_color_and_weight_of_each_spool_27)) },
                    leadingContent = { Icon(painterResource(R.drawable.v2_pencil), contentDescription = null, modifier = Modifier.size(20.dp)) },
                    modifier = Modifier.fillMaxWidth().clickable {
                        importChooserVisible = false
                        editingFilament = null
                        editingPart = null
                        editorVisible = true
                    },
                )
                ListItem(
                    headlineContent = { Text(text.get(R.string.feature_batch_rfid_import_28)) },
                    supportingContent = { Text(text.get(R.string.feature_scan_multiple_spools_skip_duplicates_review_each_spool_then_import_29)) },
                    leadingContent = { Icon(painterResource(R.drawable.v2_boxes), contentDescription = null, modifier = Modifier.size(20.dp)) },
                    modifier = Modifier.fillMaxWidth().clickable {
                        importChooserVisible = false
                        rfidBatchVisible = true
                    },
                )
                Text(
                    text.get(R.string.feature_rfid_supports_the_implemented_bambu_lab_creality_compatible_and_sn_30),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 10.dp),
                )
            }
        }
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
                        val uids = scanned.tagUids.map(com.componentvault.android.data.FilamentRfidTags::normalize)
                        check(uids.all(batchUids::add)) { text.get(R.string.feature_duplicate_rfid_uid_in_the_scan_list_value_31, uid) }
                        com.componentvault.android.data.FilamentRfidTags.ensureAvailable(db, uids)

                        val initial = scanned.initialWeight.toBigDecimalOrNull()
                            ?: error(text.get(R.string.feature_invalid_initial_net_weight_for_value_value_33, scanned.brand, scanned.material))
                        val remaining = scanned.remainingWeight.toBigDecimalOrNull()
                            ?: error(text.get(R.string.feature_invalid_remaining_weight_for_value_value_34, scanned.brand, scanned.material))
                        check(initial > BigDecimal.ZERO && remaining >= BigDecimal.ZERO && remaining <= initial) {
                            text.get(R.string.feature_remaining_weight_for_value_value_must_be_between_zero_and_the_init_35, scanned.brand, scanned.material)
                        }
                        check(scanned.colorHex.matches(Regex("^#[0-9A-Fa-f]{6}$"))) { text.get(R.string.feature_invalid_hex_color_for_value_36, scanned.colorName) }
                        check(scanned.diameter.toBigDecimalOrNull()?.let { it > BigDecimal.ZERO } == true) { text.get(R.string.feature_invalid_diameter_for_value_value_37, scanned.brand, scanned.material) }
                        check(scanned.minStock.toBigDecimalOrNull()?.let { it >= BigDecimal.ZERO } == true) { text.get(R.string.feature_minimum_remaining_weight_must_not_be_negative_38) }
                        check(scanned.spoolWeight.isBlank() || scanned.spoolWeight.toBigDecimalOrNull()?.let { it >= BigDecimal.ZERO } == true) {
                            text.get(R.string.feature_empty_spool_weight_must_not_be_negative_39)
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
                        val uidMarker = uids.joinToString("\n") { "RFID UID: $it (${scanned.tagFamily})" }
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
                            put("rfid_tag_uids_json", JSONArray(uids).toString())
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
                    complete(null)
                }, onError = { error -> complete(error) },
                    successMessage = text.get(R.string.feature_imported_value_spools_as_separate_inventory_records_41, scannedDrafts.size),
                )
            },
        )
    }

    if (editorVisible) {
        var saveError by remember { mutableStateOf<String?>(null) }
        TypedInventoryEditorDialog(
            type = inventoryType,
            filament = editingFilament,
            part = editingPart,
            saveError = saveError,
            onDismiss = { editorVisible = false; editingFilament = null; editingPart = null },
            onSubmit = { rows ->
                saveError = null
                val now = utcNow()
                mutate({ db ->
                    rows.forEach { row ->
                        if (showFilament) {
                            val groupId = row.groupId
                            check(groupId != null && WarehouseTreeRepository.isSelectableLeaf(db, WarehouseTreeRepository.FILAMENT_ROOT_ID, groupId)) {
                                text.get(R.string.feature_select_a_valid_brand_and_material_42)
                            }
                            val path = WarehouseTreeRepository.groupPath(db, groupId) ?: error(text.get(R.string.feature_the_selected_filament_category_is_no_longer_available_43))
                            val brand = path.firstLevelName
                            val material = path.leafName
                            val previous = row.editId?.let { id ->
                                db.rawQuery("SELECT remaining_weight_g,group_id FROM filament_inventory WHERE id=? AND deleted=0", arrayOf(id))
                                    .use { c -> check(c.moveToFirst()); c.getString(0).toBigDecimal() to c.getString(1) }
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
                            if (previous == null || previous.first.compareTo(next) != 0) {
                                val movementId = "move-${randomId()}"
                                db.insertOrThrow("typed_inventory_movements", null, ContentValues().apply {
                                    put("id", movementId); put("inventory_type", "filament"); put("item_id", id)
                                    put("movement_type", if (previous == null) "inbound" else "adjustment")
                                    put("quantity", (next - (previous?.first ?: BigDecimal.ZERO)).stripTrailingZeros().toPlainString())
                                    put("unit", "g"); put("reason", if (previous == null) text.get(R.string.feature_initial_filament_stock_44) else text.get(R.string.feature_remaining_weight_adjusted_when_editing_filament_45))
                                    put("source_group_id", previous?.second); put("destination_group_id", groupId)
                                    put("happened_at", now); put("updated_at", now); put("deleted", 0)
                                })
                                enqueueEntity(db, "typed_inventory_movement", movementId, now)
                            }
                        } else {
                            val groupId = row.groupId
                            check(groupId != null && WarehouseTreeRepository.isSelectableLeaf(db, WarehouseTreeRepository.PARTS_ROOT_ID, groupId)) {
                                text.get(R.string.feature_select_valid_first_and_second_level_parts_categories_46)
                            }
                            val id = row.editId ?: "part-${randomId()}"
                            val quantity = row.quantity.toIntOrNull() ?: error(text.get(R.string.feature_parts_quantity_must_be_a_non_negative_integer_47))
                            val minimum = row.minStock.toIntOrNull() ?: error(text.get(R.string.feature_minimum_stock_must_be_a_non_negative_integer_48))
                            check(quantity >= 0 && minimum >= 0) { text.get(R.string.feature_quantity_and_minimum_stock_must_not_be_negative_49) }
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
                }, onDone = { editorVisible = false; editingFilament = null; editingPart = null },
                    onError = { saveError = it },
                )
            },
        )
    }

    movementFilament?.let { item ->
        var movementError by remember(item.id) { mutableStateOf<String?>(null) }
        FilamentMovementDialog(
            item = item,
            initialMovementType = initialFilamentMovementType,
            error = movementError,
            onDismiss = { movementFilament = null },
            onMovement = { amount, movementType, reason, note ->
                movementError = null
                val entered = amount.toBigDecimalOrNull()
                val valid = when (movementType) {
                    "adjustment" -> entered != null && entered.compareTo(BigDecimal.ZERO) != 0
                    else -> entered != null && entered > BigDecimal.ZERO
                }
                if (!valid || entered == null) {
                    movementError = text.get(R.string.feature_enter_a_valid_weight_change_g_adjustments_may_be_positive_or_negat_52)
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
                        check(next >= BigDecimal.ZERO) { text.get(R.string.feature_remaining_filament_weight_must_not_be_negative_53) }
                        check(next <= current.second) { text.get(R.string.feature_remaining_weight_cannot_exceed_the_spool_s_initial_net_weight_100__54) }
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
                            put("reason", reason.ifBlank { text.get(R.string.feature_filament_stock_change_55) }); put("note", note.takeIf(String::isNotBlank))
                            put("source_group_id", current.third); put("destination_group_id", current.third)
                            put("happened_at", now); put("updated_at", now); put("deleted", 0)
                        })
                        enqueueEntity(db, "typed_inventory_movement", movementId, now)
                    }, onDone = { movementFilament = null }, onError = { movementError = it })
                }
            },
        )
    }

    movementPart?.let { item ->
        var movementError by remember(item.id) { mutableStateOf<String?>(null) }
        MiscMovementDialog(
            item = item,
            error = movementError,
            onDismiss = { movementPart = null },
            onMovement = { amount, movementType, reason, note ->
                movementError = null
                val entered = amount.toIntOrNull()
                val valid = when (movementType) {
                    "adjustment" -> entered != null && entered != 0
                    else -> entered != null && entered > 0
                }
                if (!valid || entered == null) {
                    movementError = text.get(R.string.feature_enter_a_valid_integer_change_adjustments_may_be_positive_or_negati_56)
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
                        check(next >= 0) { text.get(R.string.feature_insufficient_stock_the_resulting_quantity_must_not_be_negative_57) }
                        db.execSQL("UPDATE misc_inventory SET quantity=?,updated_at=? WHERE id=?", arrayOf(next, now, item.id))
                        enqueueEntity(db, "misc_item", item.id, now)
                        db.insertOrThrow("typed_inventory_movements", null, ContentValues().apply {
                            put("id", movementId); put("inventory_type", "misc"); put("item_id", item.id)
                            put("movement_type", movementType)
                            put("quantity", if (movementType == "adjustment") delta.toString() else kotlin.math.abs(entered).toString())
                            put("unit", text.displayUnit(item.unit))
                            put("reason", reason.ifBlank { text.get(R.string.feature_parts_stock_change_58) }); put("note", note.takeIf(String::isNotBlank))
                            put("source_group_id", current.second); put("destination_group_id", current.second)
                            put("happened_at", now); put("updated_at", now); put("deleted", 0)
                        })
                        enqueueEntity(db, "typed_inventory_movement", movementId, now)
                    }, onDone = { movementPart = null }, onError = { movementError = it })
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
    saveError: String?,
    onDismiss: () -> Unit,
    onSubmit: (List<TypedInventoryImportRow>) -> Unit,
) {
    val text = rememberFeatureText()
    val context = LocalContext.current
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

    suspend fun reloadOptions(selectGroupId: String? = null, selectParent: String? = null): List<WarehouseTreeRepository.GroupOption> {
        val loaded = withTypedInventoryDatabase(context) { db ->
            WarehouseTreeRepository.parentOptions(db, rootId) to WarehouseTreeRepository.options(db, rootId)
        }
        parentOptions = loaded.first
        groupOptions = loaded.second
        if (selectParent != null) selectedParentId = selectParent
        if (selectGroupId != null) selectedGroup = selectGroupId
        return loaded.second
    }

    LaunchedEffect(type, filament?.groupId, part?.groupId) {
        val loadedOptions = reloadOptions()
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
            error = if (isFilament) text.get(R.string.feature_select_a_brand_first_59) else text.get(R.string.feature_select_a_first_level_parts_category_first_60)
            return
        }
        scope.launch {
            try {
                val createdId = withTypedInventoryDatabase(context, writable = true) { db ->
                    db.beginTransaction()
                    try {
                        val id = WarehouseTreeRepository.createMiscGroup(db, rootId, parentId, label)
                        db.setTransactionSuccessful()
                        id
                    } finally { db.endTransaction() }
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
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (failure: Exception) {
                error = failure.message ?: text.get(R.string.feature_could_not_create_category_61)
            }
        }
    }

    val dismissEditor = { photoSession.finish(imageUrl, false); onDismiss() }
    val title = when {
        filament != null -> text.get(R.string.feature_filament_details_62)
        part != null -> text.get(R.string.feature_part_details_63)
        isFilament -> text.get(R.string.feature_import_filament_64)
        else -> text.get(R.string.feature_import_parts_65)
    }
    Dialog(
        onDismissRequest = dismissEditor,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        VaultRouteScaffold(title = title, onBack = dismissEditor) { padding ->
            Column(
                Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()
                    .verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(if (isFilament) text.get(R.string.feature_select_the_brand_and_material_separately_you_can_create_missing_en_66) else text.get(R.string.feature_select_first_and_second_level_parts_categories_you_can_create_miss_67), style = MaterialTheme.typography.bodySmall)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.weight(1f)) {
                        OutlinedButton(onClick = { parentMenu = true }, modifier = Modifier.fillMaxWidth(), enabled = parentOptions.isNotEmpty()) {
                            Text(selectedParentName.ifBlank { if (isFilament) text.get(R.string.feature_select_brand_68) else text.get(R.string.feature_select_first_level_category_69) })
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
                        Text(if (isFilament) text.get(R.string.feature_new_brand_70) else text.get(R.string.feature_new_first_level_71) )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.weight(1f)) {
                        OutlinedButton(
                            onClick = { groupMenu = true },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = selectedParentId.isNotBlank() && leafOptions.isNotEmpty(),
                        ) {
                            Text(chosen?.leafName ?: when {
                                isFilament -> text.get(R.string.feature_select_material_72)
                                selectedParentId == rootId -> text.get(R.string.warehouse_management_parts_tab)
                                else -> text.get(R.string.feature_select_second_level_category_73)
                            })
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
                    TextButton(onClick = { newGroupName = ""; creatingLevel = "child" },
                        enabled = selectedParentId.isNotBlank() && selectedParentId != rootId) {
                        Text(if (isFilament) text.get(R.string.feature_new_material_74) else text.get(R.string.feature_new_second_level_75))
                    }
                }
                when {
                    parentOptions.isEmpty() -> Text(
                        if (isFilament) text.get(R.string.feature_no_brands_yet_tap_new_brand_to_add_one_76) else text.get(R.string.feature_no_first_level_categories_yet_tap_new_first_level_to_add_one_77),
                        color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall,
                    )
                    selectedParentId.isBlank() -> Text(
                        if (isFilament) text.get(R.string.feature_select_a_brand_then_its_material_78) else text.get(R.string.feature_select_a_first_level_category_then_a_second_level_category_79),
                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
                    )
                    leafOptions.isEmpty() -> Text(
                        if (isFilament) text.get(R.string.feature_this_brand_has_no_materials_tap_new_material_to_add_one_80) else text.get(R.string.feature_this_category_has_no_children_tap_new_second_level_to_add_one_81),
                        color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall,
                    )
                }

                if (isFilament) {
                    VaultFormField(name, { name = it }, label = { Text(text.get(R.string.feature_color_name_82)) }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ColorSwatch(if (gradientEnabled) colorStops else listOf(colorHex), Modifier.size(54.dp))
                        Text(text.get(R.string.feature_enable_gradient_83))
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
                                    Text(text.get(R.string.feature_color_value_84, index + 1), modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                                    TextButton(onClick = { colorPickerIndex = index; showColorPicker = true }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) { Text(text.get(R.string.feature_select_85)) }
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            TextButton(onClick = { colorStops = colorStops + "#FFFFFF" }) { Text(text.get(R.string.feature_add_color_86)) }
                            TextButton(onClick = { if (colorStops.size > 2) colorStops = colorStops.dropLast(1) }, enabled = colorStops.size > 2) { Text(text.get(R.string.feature_remove_last_87)) }
                        }
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ColorSwatch(listOf(colorHex), Modifier.size(38.dp))
                            TextButton(onClick = { colorPickerIndex = 0; showColorPicker = true }) { Text(text.get(R.string.feature_choose_color_88)) }
                        }
                    }
                    VaultFormField(initialWeight, { initialWeight = it }, label = { Text(text.get(R.string.feature_initial_net_weight_g_89)) }, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
                    VaultFormField(remainingWeight, { remainingWeight = it }, label = { Text(text.get(R.string.feature_remaining_weight_g_90)) }, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
                    VaultFormField(diameter, { diameter = it }, label = { Text(text.get(R.string.feature_diameter_mm_91)) }, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
                    VaultFormField(sku, { sku = it }, label = { Text(text.get(R.string.feature_filament_id_optional_92)) }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    VaultFormField(extra, { extra = it }, label = { Text(text.get(R.string.feature_empty_spool_weight_g_optional_93)) }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    VaultFormField(minStock, { minStock = it }, label = { Text(text.get(R.string.feature_minimum_remaining_weight_g_94)) }, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
                    VaultFormField(description, { description = it }, label = { Text(text.get(R.string.feature_note_optional_95)) }, modifier = Modifier.fillMaxWidth())
                } else {
                    VaultFormField(name, { name = it }, label = { Text(text.get(R.string.feature_part_name_96)) }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    VaultFormField(sku, { sku = it }, label = { Text(text.get(R.string.feature_id_optional_97)) }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    VaultFormField(quantity, { quantity = it }, label = { Text(if (part == null) text.get(R.string.feature_initial_quantity_98) else text.get(R.string.feature_current_quantity_use_stock_movements_to_adjust_99)) }, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, readOnly = part != null)
                    VaultFormField(text.displayUnit(unit), { unit = if (it == text.displayUnit("件")) "件" else it }, label = { Text(text.get(R.string.feature_unit_100)) }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    ComponentPhotoEditor(description = imageUrl, onDescriptionChange = { imageUrl = it }, session = photoSession, title = text.get(R.string.feature_part_photo_101))
                    VaultFormField(description, { description = it }, label = { Text(text.get(R.string.feature_description_optional_102)) }, modifier = Modifier.fillMaxWidth())
                    VaultFormField(minStock, { minStock = it }, label = { Text(text.get(R.string.feature_low_stock_threshold_103)) }, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
                }
                if (filament == null && part == null) {
                    Text(text.get(R.string.feature_paste_multiple_records_one_per_line_all_use_the_selected_second_le_104), style = MaterialTheme.typography.bodySmall)
                    VaultFormField(
                        bulkText, { bulkText = it }, modifier = Modifier.fillMaxWidth(), minLines = 3, maxLines = 6,
                        label = { Text(if (isFilament) text.get(R.string.feature_color_thex_tinitial_weight_tremaining_tdiameter_tid_tempty_spool_w_105) else text.get(R.string.feature_name_tid_tquantity_tunit_tlegacy_image_column_ignored_tdescription_106)) },
                    )
                }
                (error ?: saveError)?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Button(
                    enabled = chosen != null && (bulkText.isNotBlank() || name.isNotBlank()) &&
                        (!isFilament || bulkText.isNotBlank() || colorHex.matches(Regex("^#[0-9A-Fa-f]{6}$"))),
                    onClick = {
                        error = null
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
                                    require(cells.size >= 4) { text.get(R.string.feature_each_filament_row_requires_color_hex_initial_weight_and_remaining__107) }
                                    TypedInventoryImportRow(
                                        groupId = selectedGroup, name = cells[0].trim(), colorHex = cells.getOrElse(1) { "#FFFFFF" }.trim().uppercase(Locale.ROOT),
                                        initialWeight = cells[2].trim(), remainingWeight = cells[3].trim(),
                                        diameter = cells.getOrElse(4) { "1.75" }.trim().ifBlank { "1.75" },
                                        sku = cells.getOrElse(5) { "" }.trim(), extra = cells.getOrElse(6) { "" }.trim(),
                                        description = cells.getOrElse(7) { "" }.trim(),
                                        minStock = cells.getOrElse(8) { "0" }.trim().ifBlank { "0" },
                                    )
                                } else {
                                    require(cells.size >= 3) { text.get(R.string.feature_each_parts_row_requires_name_id_and_quantity_108) }
                                    TypedInventoryImportRow(
                                        groupId = selectedGroup, name = cells[0].trim(), sku = cells.getOrElse(1) { "" }.trim(),
                                        quantity = cells[2].trim(), unit = cells.getOrElse(3) { "件" }.trim().ifBlank { "件" },
                                        imageUrl = "", description = cells.getOrElse(5) { "" }.trim(),
                                        minStock = cells.getOrElse(6) { "0" }.trim().ifBlank { "0" },
                                    )
                                }
                            }.toList()
                            require(rows.isNotEmpty()) { text.get(R.string.feature_no_inventory_records_to_import_109) }
                            if (isFilament) rows.forEach {
                                require(it.name.isNotBlank() && it.colorHex.matches(Regex("^#[0-9A-F]{6}$"))) { text.get(R.string.feature_invalid_filament_color_name_or_hex_value_110) }
                                val initial = it.initialWeight.toBigDecimalOrNull()
                                val remaining = it.remainingWeight.toBigDecimalOrNull()
                                require(
                                    initial != null && remaining != null && initial > BigDecimal.ZERO &&
                                        remaining >= BigDecimal.ZERO && remaining <= initial
                                ) {
                                    text.get(R.string.feature_initial_net_weight_must_be_positive_and_remaining_weight_must_be_b_111)
                                }
                                require(it.diameter.toBigDecimalOrNull()?.let { v -> v > BigDecimal.ZERO } == true) { text.get(R.string.feature_diameter_must_be_greater_than_zero_112) }
                                require(it.minStock.toBigDecimalOrNull()?.let { v -> v >= BigDecimal.ZERO } == true) { text.get(R.string.feature_minimum_filament_weight_must_not_be_negative_113) }
                            } else rows.forEach {
                                require(it.name.isNotBlank()) { text.get(R.string.feature_part_name_must_not_be_empty_114) }
                                require(it.quantity.toIntOrNull()?.let { v -> v >= 0 } == true && it.minStock.toIntOrNull()?.let { v -> v >= 0 } == true) {
                                    text.get(R.string.feature_parts_quantity_and_minimum_stock_must_be_non_negative_integers_115)
                                }
                            }
                            photoSession.finish(imageUrl, true)
                            onSubmit(rows)
                        } catch (failure: Exception) {
                            error = failure.message ?: text.get(R.string.feature_check_the_import_contents_116)
                        }
                    },
                ) { Text(if (filament != null || part != null) text.get(R.string.feature_save_117) else if (isFilament) text.get(R.string.feature_import_filament_64) else text.get(R.string.feature_confirm_stock_in_118)) }
                TextButton(onClick = dismissEditor) { Text(text.get(R.string.feature_cancel_119)) }
            }
        }
    }

    if (creatingLevel != null) {
        AlertDialog(
            onDismissRequest = { creatingLevel = null },
            title = { Text(when {
                creatingLevel == "parent" && isFilament -> text.get(R.string.feature_new_brand_70)
                creatingLevel == "child" && isFilament -> text.get(R.string.feature_new_material_120)
                creatingLevel == "parent" -> text.get(R.string.feature_new_first_level_parts_category_121)
                else -> text.get(R.string.feature_new_second_level_parts_category_122)
            }) },
            text = {
                VaultFormField(
                    newGroupName,
                    { newGroupName = it },
                    label = { Text(text.get(R.string.feature_category_name_123)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = { Button(enabled = newGroupName.isNotBlank(), onClick = ::createGroup) { Text(text.get(R.string.feature_create_124)) } },
            dismissButton = { TextButton(onClick = { creatingLevel = null }) { Text(text.get(R.string.feature_cancel_119)) } },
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
    val text = rememberFeatureText()
    var menu by remember(item.id) { mutableStateOf(false) }
    Box {
        val tileColors = remember(item.colorStops) {
            item.colorStops.ifEmpty { listOf("#FFFFFF") }.map { hex ->
                runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrDefault(Color.White)
            }
        }
        val safeColors = remember(tileColors) { filamentTileGradientColors(tileColors) }
        val infoBackground = MaterialTheme.colorScheme.surfaceVariant
        val infoText = MaterialTheme.colorScheme.onSurfaceVariant
        val remainingPercent = filamentRemainingPercentage(item.remaining, item.initial)
        val remainingFraction = filamentRemainingFraction(item.remaining, item.initial)
        val low = isFilamentLowStock(item)
        Card(
            modifier = Modifier.fillMaxWidth().combinedClickable(
                onClick = onOpenDetail,
                onLongClick = { menu = true },
            ),
            shape = RoundedCornerShape(11.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 76.dp).height(IntrinsicSize.Min)
                    .padding(3.dp).clip(RoundedCornerShape(8.dp)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Keep the filament's true color as a dedicated swatch instead of
                // placing text directly on top of a potentially dark gradient.
                Box(
                    Modifier.width(13.dp).fillMaxHeight()
                        .clip(RoundedCornerShape(5.dp))
                        .background(Brush.verticalGradient(safeColors)),
                )
                Column(
                    Modifier.weight(1f).fillMaxHeight()
                        .background(infoBackground)
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                    horizontalAlignment = Alignment.Start,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(item.material, color = infoText, style = MaterialTheme.typography.labelLarge,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(item.color, color = infoText, style = MaterialTheme.typography.labelSmall,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(remainingPercent, color = infoText, style = MaterialTheme.typography.labelLarge,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (low) Text(text.get(R.string.feature_low_stock_125), color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.labelSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                FilamentRemainingIndicator(
                    fraction = remainingFraction,
                    colors = safeColors,
                    modifier = Modifier.width(20.dp).fillMaxHeight().padding(start = 2.dp, end = 1.dp),
                )
            }
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(text = { Text(text.get(R.string.feature_stock_change_126)) }, onClick = { menu = false; onStockChange() })
        }
    }
}

/**
 * Vertical remaining-weight gauge. The neutral track contrasts with the spool
 * color, and a white marker with a dark outline identifies the exact fill edge.
 */
@Composable
private fun FilamentRemainingIndicator(
    fraction: Float?,
    colors: List<Color>,
    modifier: Modifier = Modifier,
) {
    val text = rememberFeatureText()
    val safeColors = filamentTileGradientColors(colors)
    // Keep a fixed neutral track so dark filament colors cannot turn it black.
    val trackColor = filamentProgressTrackColor()
    Canvas(modifier.background(trackColor).padding(horizontal = 3.dp, vertical = 5.dp)) {
        val radius = CornerRadius(3.dp.toPx(), 3.dp.toPx())
        drawRoundRect(color = trackColor, size = Size(size.width, size.height), cornerRadius = radius)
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
        if (fraction != null) {
            val markerY = (size.height - filledHeight).coerceIn(1.dp.toPx(), size.height - 1.dp.toPx())
            drawLine(
                color = Color(0xFF111318),
                start = Offset(-1.dp.toPx(), markerY),
                end = Offset(size.width + 1.dp.toPx(), markerY),
                strokeWidth = 4.dp.toPx(),
            )
            drawLine(
                color = Color.White,
                start = Offset(-1.dp.toPx(), markerY),
                end = Offset(size.width + 1.dp.toPx(), markerY),
                strokeWidth = 2.dp.toPx(),
            )
        }
        drawRoundRect(
            color = Color(0xFF111318),
            size = Size(size.width, size.height),
            cornerRadius = radius,
            style = Stroke(width = 1.dp.toPx()),
        )
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun FilamentMovementDialog(
    item: LocalFilament,
    initialMovementType: String,
    error: String?,
    onDismiss: () -> Unit,
    onMovement: (String, String, String, String) -> Unit,
) {
    val text = rememberFeatureText()
    var amount by remember(item.id) { mutableStateOf("100") }
    var movementType by remember(item.id, initialMovementType) { mutableStateOf(initialMovementType) }
    val consumeReason = text.get(R.string.feature_filament_use_127)
    val restockReason = text.get(R.string.feature_stock_in_150)
    val adjustmentReason = text.get(R.string.feature_filament_weight_adjustment_135)
    var reason by remember(item.id, initialMovementType) {
        mutableStateOf(if (initialMovementType == "inbound") restockReason else consumeReason)
    }
    var note by remember(item.id) { mutableStateOf("") }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier.fillMaxWidth().imePadding().navigationBarsPadding()
                .verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(text.get(R.string.feature_filament_stock_change_55), style = MaterialTheme.typography.titleLarge)
            Text(text.get(R.string.feature_brand_value_128, item.brand))
            Text(text.get(R.string.feature_material_value_129, item.material))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ColorSwatch(item.colorStops, Modifier.size(42.dp))
                Column {
                    Text(text.get(R.string.feature_color_value_130, item.color))
                    Text(text.get(R.string.feature_remaining_value_g_131, item.remaining), style = MaterialTheme.typography.bodySmall)
                    Text(text.get(R.string.feature_initial_net_weight_value_g_132, item.initial), style = MaterialTheme.typography.bodySmall)
                }
            }
            VaultFilterChipRow {
                listOf("outbound" to text.get(R.string.feature_stock_out_133), "inbound" to restockReason, "adjustment" to text.get(R.string.feature_adjust_134)).forEach { (type, label) ->
                    FilterChip(
                        selected = movementType == type,
                        onClick = {
                            movementType = type
                            reason = when (type) {
                                "outbound" -> consumeReason
                                "inbound" -> restockReason
                                else -> adjustmentReason
                            }
                            amount = if (type == "adjustment") "-1" else "1"
                        },
                        label = { Text(label) },
                    )
                }
            }
            VaultFormField(
                amount, { amount = it },
                label = { Text(when (movementType) {
                    "adjustment" -> text.get(R.string.feature_weight_adjustment_g_signed_up_to_initial_net_weight_136)
                    "inbound" -> text.get(R.string.typed_inventory_incoming_weight)
                    else -> text.get(R.string.feature_outgoing_weight_g_137)
                }) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true, modifier = Modifier.fillMaxWidth(),
            )
            VaultFormField(text.displayStockReason(reason), { reason = it }, label = { Text(text.get(R.string.feature_reason_138)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            VaultFormField(note, { note = it }, label = { Text(text.get(R.string.feature_note_optional_95)) }, minLines = 2, modifier = Modifier.fillMaxWidth())
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            Button(onClick = { onMovement(amount, movementType, reason, note) }, modifier = Modifier.fillMaxWidth()) { Text(text.get(R.string.feature_save_stock_change_139)) }
            TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) { Text(text.get(R.string.feature_cancel_119)) }
        }
    }
}

@Composable
private fun FilamentColorPickerDialog(
    value: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    val text = rememberFeatureText()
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
                Text(text.get(R.string.feature_choose_color_88), style = MaterialTheme.typography.headlineSmall)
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
                Text(text.get(R.string.feature_hue_140), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                VaultFormField(
                    value = hexText,
                    onValueChange = ::updateFromHex,
                    label = { Text("#RRGGBB") },
                    prefix = { Text("#") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) { Text(text.get(R.string.feature_cancel_119)) }
                    TextButton(onClick = {
                        if (hexText.length == 6) onConfirm("#${hexText.uppercase(Locale.ROOT)}")
                    }, enabled = hexText.length == 6) { Text(text.get(R.string.feature_ok_141)) }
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
    onOpen: () -> Unit,
    onActions: () -> Unit,
) {
    val text = rememberFeatureText()
    VaultCard(
        Modifier.fillMaxWidth().testTag("typed_inventory_part_${item.id}").combinedClickable(
            onClick = onOpen,
            onLongClick = onActions,
        ),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            PartImagePreview(item.imageMarker, Modifier.size(54.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(item.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(locationName?.let(text::displayGroupPath) ?: text.get(R.string.feature_unassigned_category_15),
                    style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                item.sku?.takeIf(String::isNotBlank)?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("${item.quantity} ${text.displayUnit(item.unit)}", style = MaterialTheme.typography.titleMedium)
                if (item.minStock > 0 && item.quantity <= item.minStock) {
                    Text(text.get(R.string.feature_low_stock_125), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall)
                }
            }
            IconButton(onClick = onActions, modifier = Modifier.testTag("typed_inventory_actions_${item.id}")) {
                Icon(painterResource(R.drawable.v2_ellipsis_vertical), contentDescription = text.get(R.string.typed_inventory_item_actions))
            }
        }
    }
}

@Composable
private fun PartTransferDialog(
    item: LocalMiscItem,
    groupOptions: List<WarehouseTreeRepository.GroupOption>,
    onDismiss: () -> Unit,
    onMove: (String) -> Unit,
) {
    val text = rememberFeatureText()
    var target by remember(item.id) { mutableStateOf(item.groupId.orEmpty()) }
    var targetMenu by remember(item.id) { mutableStateOf(false) }
    val currentTarget = groupOptions.firstOrNull { it.id == target }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text.get(R.string.feature_transfer_stock_142)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(text.get(R.string.feature_choose_a_new_storage_location_for_this_part_143))
                Box {
                    OutlinedButton(onClick = { targetMenu = true }, modifier = Modifier.fillMaxWidth()) {
                        Text(currentTarget?.path?.let(text::displayGroupPath) ?: text.get(R.string.feature_select_destination_category_144))
                    }
                    DropdownMenu(expanded = targetMenu, onDismissRequest = { targetMenu = false }) {
                        groupOptions.forEach { option ->
                            DropdownMenuItem(text = { Text(text.displayGroupPath(option.path)) }, onClick = { target = option.id; targetMenu = false })
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = target.isNotBlank() && target != item.groupId, onClick = {
                onDismiss()
                onMove(target)
            }) { Text(text.get(R.string.feature_confirm_transfer_145)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(text.get(R.string.feature_cancel_119)) } },
    )
}

@Composable
private fun PartImagePreview(marker: String?, modifier: Modifier = Modifier.size(54.dp)) {
    val text = rememberFeatureText()
    val context = LocalContext.current
    val imageStore = remember(context) { InventoryImageStore(context) }
    val bytes by produceState<ByteArray?>(initialValue = null, marker) {
        value = withContext(Dispatchers.IO) { runCatching { imageStore.resolve(marker.orEmpty()) }.getOrNull() }
    }
    val bitmap = remember(bytes) { bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) } }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
        if (bitmap != null) Image(bitmap.asImageBitmap(), contentDescription = text.get(R.string.feature_part_preview_146), modifier = Modifier.fillMaxSize())
        else Icon(painterResource(R.drawable.v2_boxes), contentDescription = text.get(R.string.feature_part_image_placeholder_147), modifier = Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun MiscMovementDialog(
    item: LocalMiscItem,
    error: String?,
    onDismiss: () -> Unit,
    onMovement: (String, String, String, String) -> Unit,
) {
    val text = rememberFeatureText()
    var amount by remember(item.id) { mutableStateOf("1") }
    var movementType by remember(item.id) { mutableStateOf("outbound") }
    var reason by remember(item.id) { mutableStateOf(text.get(R.string.feature_parts_stock_out_148)) }
    var note by remember(item.id) { mutableStateOf("") }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier.fillMaxWidth().imePadding().navigationBarsPadding()
                .verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(text.get(R.string.feature_parts_stock_change_58), style = MaterialTheme.typography.titleLarge)
            Text(item.name, style = MaterialTheme.typography.titleMedium)
            Text(text.get(R.string.feature_current_stock_value_value_149, item.quantity, text.displayUnit(item.unit)), style = MaterialTheme.typography.bodySmall)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("inbound" to text.get(R.string.feature_stock_in_150), "outbound" to text.get(R.string.feature_stock_out_133), "adjustment" to text.get(R.string.feature_adjust_134)).forEach { (type, label) ->
                    FilterChip(
                        selected = movementType == type,
                        onClick = {
                            movementType = type
                            reason = when (type) { "inbound" -> text.get(R.string.feature_parts_stock_in_151); "outbound" -> text.get(R.string.feature_parts_stock_out_148); else -> text.get(R.string.feature_parts_stock_adjustment_152) }
                            amount = if (type == "adjustment") "-1" else "1"
                        },
                        label = { Text(label) },
                    )
                }
            }
            VaultFormField(
                value = amount,
                onValueChange = { value ->
                    amount = value.filterIndexed { index, char -> char.isDigit() || (char == '-' && index == 0) }
                },
                label = { Text(if (movementType == "adjustment") text.get(R.string.feature_stock_adjustment_value_signed_153, text.displayUnit(item.unit)) else text.get(R.string.feature_quantity_change_value_154, text.displayUnit(item.unit))) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true, modifier = Modifier.fillMaxWidth(),
            )
            VaultFormField(text.displayStockReason(reason), { reason = it }, label = { Text(text.get(R.string.feature_reason_138)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            VaultFormField(note, { note = it }, label = { Text(text.get(R.string.feature_note_optional_95)) }, minLines = 2, modifier = Modifier.fillMaxWidth())
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            Button(onClick = { onMovement(amount, movementType, reason, note) }, modifier = Modifier.fillMaxWidth()) { Text(text.get(R.string.feature_save_stock_change_139)) }
            TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) { Text(text.get(R.string.feature_cancel_119)) }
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
    onRestock: (() -> Unit)? = null,
    onPrint: () -> Unit,
    onDelete: () -> Unit,
    onClearSecondTag: (() -> Unit)? = null,
) {
    val text = rememberFeatureText()
    val isFilament = filament != null
    val title = filament?.let { "${it.brand} ${it.material} ${it.color}" } ?: part?.name.orEmpty()
    var deleteConfirmation by remember(filament?.id ?: part?.id) { mutableStateOf(false) }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        VaultRouteScaffold(title = title, onBack = onDismiss) { padding ->
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).testTag("typed_inventory_detail_list"),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    if (onRestock == null) {
                        Button(onClick = onStockChange, modifier = Modifier.fillMaxWidth()) {
                            Text(text.get(R.string.feature_record_stock_change_176))
                        }
                    } else {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = onStockChange, modifier = Modifier.weight(1f)) {
                                Text(text.get(R.string.feature_stock_out_133))
                            }
                            OutlinedButton(onClick = onRestock, modifier = Modifier.weight(1f)) {
                                Text(text.get(R.string.feature_stock_in_150))
                            }
                        }
                    }
                }
                item {
                    VaultSectionCard(title = if (isFilament) text.get(R.string.feature_filament_information_156) else text.get(R.string.feature_part_information_157)) {
                        if (filament != null) {
                            ColorSwatch(filament.colorStops, Modifier.fillMaxWidth().height(96.dp))
                            ValueBlock(label = text.get(R.string.feature_brand_158), value = filament.brand)
                            ValueBlock(label = text.get(R.string.feature_material_159), value = filament.material)
                            ValueBlock(label = text.get(R.string.feature_color_160), value = filament.color)
                            ValueBlock(label = text.get(R.string.feature_diameter_161), value = "${filament.diameter} mm")
                            ValueBlock(label = text.get(R.string.feature_initial_net_weight_162), value = "${filament.initial} g")
                            ValueBlock(label = text.get(R.string.feature_remaining_weight_163), value = "${filament.remaining} g")
                            ValueBlock(label = text.get(R.string.feature_minimum_remaining_164), value = "${filament.minimum} g")
                            Text(
                                filamentRemainingPercentage(filament.remaining, filament.initial),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            FilamentIdentifierBlock(
                                id = filament.id,
                                brand = filament.brand,
                                sku = filament.sku,
                                tags = filament.tagUids.toList(),
                                onClearSecondTag = onClearSecondTag,
                            )
                            filament.note?.takeIf(String::isNotBlank)?.let { ValueBlock(label = text.get(R.string.feature_note_166), value = it) }
                        } else if (part != null) {
                            PartImagePreview(part.imageMarker, Modifier.fillMaxWidth().height(160.dp))
                            ValueBlock(label = text.get(R.string.feature_part_name_96), value = part.name)
                            part.sku?.takeIf(String::isNotBlank)?.let { ValueBlock(label = text.get(R.string.feature_id_167), value = it) }
                            ValueBlock(label = text.get(R.string.feature_current_stock_168), value = "${part.quantity} ${text.displayUnit(part.unit)}")
                            ValueBlock(label = text.get(R.string.feature_minimum_stock_169), value = "${part.minStock} ${text.displayUnit(part.unit)}")
                            part.description?.takeIf(String::isNotBlank)?.let { ValueBlock(label = text.get(R.string.feature_description_170), value = it) }
                        }
                        ValueBlock(label = text.get(R.string.feature_storage_location_171), value = locationName?.let(text::displayGroupPath)?.takeIf(String::isNotBlank) ?: text.get(R.string.feature_no_location_assigned_172))
                    }
                }
                item {
                    VaultSectionCard(title = text.get(R.string.feature_actions_173)) {
                        Button(onClick = onEdit, modifier = Modifier.fillMaxWidth()) { Text(if (isFilament) text.get(R.string.feature_edit_filament_174) else text.get(R.string.feature_edit_part_175)) }
                        OutlinedButton(onClick = onPrint, modifier = Modifier.fillMaxWidth()) { Text(text.get(R.string.feature_print_label_177)) }
                        TextButton(onClick = { deleteConfirmation = true }, modifier = Modifier.fillMaxWidth()) { Text(text.get(R.string.feature_delete_value_178, if (isFilament) text.get(R.string.feature_filament_21) else text.get(R.string.feature_parts_23)), color = MaterialTheme.colorScheme.error) }
                    }
                }
                item {
                    VaultSectionCard(title = text.get(R.string.feature_recent_stock_movements_179)) {
                        if (recentMovements.isEmpty()) {
                            Text(text.get(R.string.feature_no_stock_movements_yet_180), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else recentMovements.forEachIndexed { index, movement ->
                            if (index > 0) androidx.compose.material3.HorizontalDivider()
                            Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(when (movement.movementType) {
                                        "inbound" -> text.get(R.string.feature_stock_in_150)
                                        "outbound" -> text.get(R.string.feature_stock_out_133)
                                        "transfer" -> text.get(R.string.movement_type_transfer)
                                        else -> text.get(R.string.feature_stock_adjustment_181)
                                    }, style = MaterialTheme.typography.titleSmall)
                                    Text("${movement.quantity} ${text.displayUnit(movement.unit)}", style = MaterialTheme.typography.titleSmall)
                                }
                                Text(text.displayStockReason(movement.reason), style = MaterialTheme.typography.bodyMedium)
                                movement.note.takeIf(String::isNotBlank)?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                                val sourcePath = movement.sourceGroupId?.let(groupPaths::get)
                                val destinationPath = movement.destinationGroupId?.let(groupPaths::get)
                                when {
                                    sourcePath != null && destinationPath != null && sourcePath != destinationPath ->
                                        Text(text.get(R.string.feature_location_value_value_182, text.displayGroupPath(sourcePath), text.displayGroupPath(destinationPath)), style = MaterialTheme.typography.bodySmall)
                                    destinationPath != null ->
                                        Text(text.get(R.string.feature_location_value_183, text.displayGroupPath(destinationPath)), style = MaterialTheme.typography.bodySmall)
                                    sourcePath != null ->
                                        Text(text.get(R.string.feature_location_value_183, text.displayGroupPath(sourcePath)), style = MaterialTheme.typography.bodySmall)
                                }
                                Text(formatShortLocalTimestamp(movement.happenedAt), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
    if (deleteConfirmation) {
        TypedInventoryDeleteConfirmation(
            isFilament = isFilament,
            onDismiss = { deleteConfirmation = false },
            onDelete = { deleteConfirmation = false; onDelete() },
        )
    }
}

@Composable
private fun TypedInventoryDeleteConfirmation(
    isFilament: Boolean,
    onDismiss: () -> Unit,
    onDelete: () -> Unit,
) {
    val text = rememberFeatureText()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text.get(R.string.feature_confirm_deletion_184)) },
        text = { Text(text.get(R.string.feature_delete_value_the_record_will_be_marked_as_deleted_187, if (isFilament) text.get(R.string.feature_this_filament_spool_185) else text.get(R.string.feature_this_part_186))) },
        confirmButton = {
            TextButton(onClick = onDelete) {
                Text(text.get(R.string.feature_delete_188), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(text.get(R.string.feature_cancel_119)) } },
    )
}
